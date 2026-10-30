package app.getmirza.qalam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.WindowManager
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import app.getmirza.qalam.UiStyle.applyTone
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.UiStyle.styleOutlined
import app.getmirza.qalam.UiStyle.stylePrimary
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.Executors

/**
 * Mirza Qalam home: four tabs on the Mirza dashboard palette.
 *
 * Studio (voice pad + record), Meetings (long recording / shared audio → minutes,
 * notes or summary), History (`/dictation/history`), Settings
 * (sign-in, mic, overlay, accessibility, cleanup, keyboard).
 * Root insets (system bars + IME) are applied as padding so the pad and the
 * action buttons always sit above the software keyboard.
 */
class SetupActivity : Activity() {
    /** The look this screen was built with; a different choice rebuilds it in onResume. */
    private var appliedDark = true
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var offlineStatus: TextView
    private lateinit var offlineProgress: ProgressBar
    private lateinit var offlineDownloadButton: Button
    private lateinit var offlineSwitch: Switch
    private lateinit var offlineDeleteButton: Button
    @Volatile private var offlineDownloading = false

    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private var testController: DictationController? = null
    private var testMic: MicRecorder? = null

    private lateinit var tabBar: LinearLayout

    // The new pages (see QalamTabs); the old ones are still built below and opened from them.
    private lateinit var home: HomeScreen
    private lateinit var files: FilesScreen

    /** The bar with "back" that shows on top of the old pages that are no longer in the bottom menu. */
    private lateinit var backBar: TextView
    private var currentPage = QalamTabs.HOME

    /** One view per page, in the order of the numbers in [QalamTabs]. */
    private val tabViews = mutableListOf<View>()
    private val tabButtons = mutableListOf<TextView>()
    private val tabIcons = mutableListOf<ImageView>()

    // Settings
    private lateinit var loginStatusBadge: TextView
    private lateinit var walletInfo: TextView
    private lateinit var loginButton: Button
    private lateinit var socialHost: LinearLayout
    private lateinit var micStatusBadge: TextView
    private lateinit var micButton: Button
    private lateinit var overlayStatusBadge: TextView
    private lateinit var overlayButton: Button
    private lateinit var a11yStatusBadge: TextView
    private lateinit var a11yButton: Button
    private lateinit var bubbleSwitch: Switch
    private lateinit var imeEnableBadge: TextView
    private lateinit var imeSelectBadge: TextView
    private lateinit var a11yHelp: LinearLayout
    private lateinit var advancedHost: LinearLayout
    private lateinit var advancedToggle: Button

    // Guided onboarding
    private lateinit var onboardingView: View
    private lateinit var obProgress: TextView
    private lateinit var obVisual: TextView
    private lateinit var obTitle: TextView
    private lateinit var obSubtitle: TextView
    private lateinit var obNote: TextView
    private lateinit var obButton: Button
    private lateinit var obSkip: TextView
    private var obStep = OnboardingStep.SIGN_IN

    // Studio
    private lateinit var testMicButton: Button
    private lateinit var testStatusText: TextView
    private lateinit var testResultEdit: EditText
    private lateinit var statsText: TextView

    // Meetings
    private lateinit var meeting: MeetingTranscriber
    private lateinit var meetingStatus: TextView
    private lateinit var meetingTimer: TextView
    private lateinit var meetingWave: WaveView
    private lateinit var meetingRecordButton: Button
    private lateinit var meetingFinishButton: Button
    private lateinit var meetingPickButton: Button
    private lateinit var meetingTranscript: EditText
    private lateinit var meetingProcessButton: Button
    private lateinit var meetingResultHost: LinearLayout
    private val templateButtons = mutableMapOf<MeetingTemplate, Button>()
    private val systemAudioFlow = SystemAudioFlow()
    private var meetingPhase = MeetingPhase.IDLE
    private var meetingTemplate = MeetingTemplate.MINUTES
    private var meetingResult = ""
    private var meetingElapsedMs = 0L
    private var meetingSegmentStart = 0L
    /** The recording being made; its audio is on disk from the first frame. */
    private var currentRecording: Recording? = null
    private lateinit var recordingsList: LinearLayout
    private lateinit var lastRecordingHost: LinearLayout
    /** Recording and kind ("audio" / "text") waiting for the system save dialog's answer. */
    private var pendingSave: Pair<String, String>? = null
    /** Recording whose text is shown in the transcript box, so its batch result can land there. */
    private var shownRecordingId: String? = null
    private val recordingListener: (Recording) -> Unit = { rec -> main.post { onRecordingChanged(rec) } }
    private val meetingTick = object : Runnable {
        override fun run() {
            if (meetingPhase != MeetingPhase.RECORDING) return
            renderMeetingTimer()
            main.postDelayed(this, 500)
        }
    }

    // History
    private lateinit var historyList: LinearLayout
    private lateinit var historyStatus: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        prefs = Prefs(this)
        api = MirzaApi(prefs)

        // Check for updates asynchronously from backend
        io.execute {
            val config = api.fetchAppConfig() ?: return@execute
            val offer = UpdateCheck.offer(
                latest = config.optString("latest_version"),
                minVersion = config.optString("min_version"),
                url = config.optString("update_url").ifEmpty { null },
                changelog = config.optString("changelog"),
                current = BuildConfig.VERSION_NAME,
            ) ?: return@execute
            main.post { if (!isDestroyed && !isFinishing) showUpdateDialog(offer) }
        }

        initTestController()
        SystemAudioHub.listener = systemAudioListener
        meeting =MeetingTranscriber(this, api, main) { level -> main.post { meetingWave.push(level) } }
        meeting.onConnectionLost = { micLost ->
            if (meetingPhase == MeetingPhase.RECORDING) {
                meetingStatus.text = if (micLost) {
                    "میکروفون قطع شد؛ ضبط متوقف است. برای ارسال آنچه تا اینجا ضبط شده، پایان را بزنید"
                } else {
                    "اینترنت قطع شد؛ ضبط روی گوشی ادامه دارد و هیچ‌چیز گم نمی‌شود. متن کامل بعد از پایان آماده می‌شود"
                }
            }
        }
        RecordingsHub.addListener(recordingListener)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(BG)
        }

        backBar = buildBackBar()
        root.addView(backBar)
        val content = FrameLayout(this)
        root.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        home = buildHome()
        files = buildFiles()
        // Same order as the numbers in QalamTabs: HOME, FILES, ACCOUNT, then the old pages.
        tabViews += home.view
        tabViews += files.view
        tabViews += buildSettingsTab()
        tabViews += buildStudioTab()
        tabViews += buildMeetingsTab()
        tabViews += buildHistoryTab()
        tabViews.forEach { content.addView(it, FrameLayout.LayoutParams(MATCH, MATCH)) }
        onboardingView = buildOnboarding()
        content.addView(onboardingView, FrameLayout.LayoutParams(MATCH, MATCH))

        tabBar = buildTabBar()
        root.addView(tabBar)

        // Keyboard fix: pad the root by the larger of system bars and IME so the
        // pad and buttons stay above the keyboard; hide the tab bar while typing.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, windowInsets ->
            val bars = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val ime = windowInsets.getInsets(WindowInsetsCompat.Type.ime())
            val imeVisible = windowInsets.isVisible(WindowInsetsCompat.Type.ime())
            val pad = Insets.max(bars, Insets.of(0, 0, 0, ime.bottom))
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
            tabBar.visibility = if (imeVisible || !prefs.onboardingCompleted) View.GONE else View.VISIBLE
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        root.requestApplyInsets()

        selectTab(QalamTabs.HOME)
        handleOAuthIntent(intent)
        RecordingsHub.resumeAll(this)
        renderRecordings()
    }

    // ---- New pages: Home and Files ---------------------------------------------------------

    private fun buildHome() = HomeScreen(
        context = this,
        onRecord = { startOrReturnToRecording() },
        onRecordChoices = {
            RecordChoices.show(
                context = this,
                onInPerson = { startOrReturnToRecording() },
                onOnline = { startOnlineMeeting() },
                onCall = { startPhoneCall() },
            )
        },
        onShowAllFiles = { selectTab(QalamTabs.FILES) },
        onOpenFile = { openEntry(it) },
    )

    private fun buildFiles() = FilesScreen(
        context = this,
        onOpen = { openEntry(it) },
        onOpenAccountHistory = { selectTab(QalamTabs.DICTATION_HISTORY) },
    )

    /** The recorder starts at once; if a recording is already running, the recorder page just opens. */
    private fun startOrReturnToRecording() {
        val running = RecorderHub.state.phase != RecorderHub.Phase.IDLE
        startActivity(
            Intent(this, RecorderActivity::class.java).putExtra(RecorderActivity.EXTRA_START_NOW, !running),
        )
    }

    /** Until the new online-meeting pages exist, online meetings and calls use the old meeting recorder. */
    /** Set while the permission steps run for an online meeting that records on the new recording page. */
    private var onlineViaRecorder = false

    /** Online meeting: explain the steps once, then ask Android for the screen-share permission (sound only). */
    private fun startOnlineMeeting() {
        if (RecorderHub.state.phase != RecorderHub.Phase.IDLE) { startOrReturnToRecording(); return }
        if (meetingPhase != MeetingPhase.IDLE) { toast("ابتدا ضبط جاری را پایان دهید"); return }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            toast("در این نسخهٔ اندروید ضبط صدای گوشی ممکن نیست؛ ضبط با میکروفون شروع می‌شود")
            startOrReturnToRecording()
            return
        }
        val go = { beginOnlinePermission() }
        if (Prefs(this).onlineMeetingExplained) { go(); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("ضبط جلسهٔ آنلاین")
            .setMessage(
                "۱. اندروید یک پنجره نشان می‌دهد. «یک اپ» را بزنید و اپ جلسه (میت، بله، اسکای‌روم) را انتخاب کنید.\n\n" +
                    "۲. میرزا فقط صدا را برمی‌دارد، نه تصویر صفحه را.\n\n" +
                    "۳. صدای خودتان همیشه از میکروفون ضبط می‌شود.\n\n" +
                    "بعضی اپ‌ها صدای تماس را قفل می‌کنند. اگر صدا نیامد، میرزا خودش می‌گوید بلندگو را روشن کنید.",
            )
            .setPositiveButton("ادامه") { _, _ -> Prefs(this).onlineMeetingExplained = true; go() }
            .setNegativeButton("لغو", null)
            .show()
    }

    private fun beginOnlinePermission() {
        onlineViaRecorder = true
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        performSystemAudioAction(systemAudioFlow.begin(micOk))
    }

    /** A phone call: Android does not give call sound to apps, so the call is recorded through the microphone. */
    private fun startPhoneCall() {
        if (RecorderHub.state.phase != RecorderHub.Phase.IDLE) { startOrReturnToRecording(); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("ضبط تماس تلفنی")
            .setMessage("اندروید صدای تماس را به برنامه‌ها نمی‌دهد. بلندگوی گوشی را روشن کنید تا صدای طرف مقابل هم از میکروفون ضبط شود.")
            .setPositiveButton("شروع ضبط") { _, _ -> startOrReturnToRecording() }
            .setNegativeButton("لغو", null)
            .show()
    }

    /** The permission steps are done: the recording page starts the recording and takes over the share. */
    private fun openRecorderForOnline() {
        onlineViaRecorder = false
        systemAudioFlow.reset()
        startActivity(
            Intent(this, RecorderActivity::class.java)
                .putExtra(RecorderActivity.EXTRA_START_NOW, true)
                .putExtra(RecorderActivity.EXTRA_ONLINE, true),
        )
    }

    /** A recording opens its page; a dictation shows its text with a copy button. */
    private fun openEntry(entry: FileEntry) {
        entry.recording?.let { item ->
            startActivity(Intent(this, RecordingReviewActivity::class.java).putExtra(RecordingReviewActivity.EXTRA_ID, item.id))
            return
        }
        val text = entry.dictation?.text ?: return
        android.app.AlertDialog.Builder(this)
            .setTitle(entry.title)
            .setMessage(text)
            .setPositiveButton("کپی") { _, _ -> copyText(text) }
            .setNegativeButton("بستن", null)
            .show()
    }

    // What the lists currently hold. The recordings come first and fast; the dictations follow from the network.
    private var recordingEntries = emptyList<FileEntry>()
    private var dictationEntries = emptyList<FileEntry>()
    private val filesIo = Executors.newSingleThreadExecutor { Thread(it, "mirza-files") }
    private val filesLoader by lazy { FilesLoader(this, api) }

    /** Reloads both lists in the background; Home and Files redraw after each part arrives. */
    private fun refreshFiles() {
        filesIo.execute {
            val recordings = runCatching { filesLoader.recordings() }.getOrDefault(emptyList())
            main.post {
                if (isDestroyed) return@post
                recordingEntries = recordings
                showFileEntries()
            }
            val dictations = runCatching { filesLoader.dictations() }.getOrDefault(emptyList())
            main.post {
                if (isDestroyed) return@post
                dictationEntries = dictations
                showFileEntries()
            }
        }
    }

    private fun showFileEntries() {
        val all = FileEntries.newestFirst(recordingEntries + dictationEntries)
        home.showFiles(all)
        files.show(all)
        home.showRecordingState(RecorderHub.state.phase != RecorderHub.Phase.IDLE)
    }

    /** A card on the Account page that opens one of the old pages. */
    /** «ظاهر»: like the phone, light, or dark. Choosing rebuilds this screen with the new colours. */
    private fun appearanceCard() = cardView().apply {
        addView(TextView(this@SetupActivity).apply {
            text = "ظاهر"
            applyType(MirzaTokens.Type.subtitle2)
            setTextColor(TEXT)
        })
        val row = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(12), 0, 0) }
        val chosen = prefs.appearance
        listOf(AppearanceMode.SYSTEM to "مثل گوشی", AppearanceMode.LIGHT to "روشن", AppearanceMode.DARK to "تاریک").forEach { (mode, name) ->
            row.addView(
                TextView(this@SetupActivity).apply {
                    text = name
                    applyType(MirzaTokens.Type.subtitle2)
                    gravity = Gravity.CENTER
                    setPadding(dp(14), 0, dp(14), 0)
                    val selected = mode == chosen
                    setTextColor(if (selected) TEXT else MUTED)
                    background = UiStyle.rect(
                        color = if (selected) MirzaTokens.alpha(MirzaTokens.primary.main, MirzaTokens.SOFT_BG) else Color.TRANSPARENT,
                        radiusPx = dp(MirzaTokens.Radius.SHAPE),
                        strokeColor = if (selected) MirzaTokens.primary.main else MirzaTokens.buttonOutlined,
                        strokeWidthPx = dp(1),
                    )
                    setOnClickListener { if (mode != prefs.appearance) { prefs.appearance = mode; recreate() } }
                },
                LinearLayout.LayoutParams(WRAP, dp(36)).apply { marginEnd = dp(8) },
            )
        }
        addView(row)
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
    }

    private fun openPageCard(title: String, hint: String, page: Int) = cardView().apply {
        isClickable = true
        setOnClickListener { selectTab(page) }
        addView(TextView(this@SetupActivity).apply {
            text = title
            applyType(MirzaTokens.Type.subtitle2)
            setTextColor(TEXT)
        })
        addView(TextView(this@SetupActivity).apply {
            text = hint
            applyType(MirzaTokens.Type.caption)
            setTextColor(MUTED)
        })
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) }
    }

    private fun buildBackBar() = TextView(this).apply {
        text = "‹  بازگشت"
        applyType(MirzaTokens.Type.subtitle2)
        setTextColor(ACCENT_END)
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(dp(16), 0, dp(16), 0)
        visibility = View.GONE
        setOnClickListener { selectTab(QalamTabs.menuItemFor(currentPage)) }
    }

    private fun toneColor(t: Tone) = when (t) {
        Tone.MUTED -> MUTED
        Tone.ACTIVE -> ACCENT_END
        Tone.OK -> OK
        Tone.WARN -> WARN
        Tone.ERROR -> DANGER
    }

    /** Shows one page. An old page that is not in the menu lights the menu item it was opened from. */
    private fun selectTab(index: Int) {
        currentPage = index
        tabViews.forEachIndexed { i, v -> v.visibility = if (i == index) View.VISIBLE else View.GONE }
        backBar.visibility = if (QalamTabs.isSubPage(index)) View.VISIBLE else View.GONE
        // Web mini nav: active item = primary.light label and icon on a 8 % primary wash; the rest are quiet grey.
        val lit = QalamTabs.menuItemFor(index)
        tabButtons.forEachIndexed { i, b ->
            val tone = tabTone(i, lit)
            val active = tone == Tone.ACTIVE
            b.setTextColor(toneColor(tone))
            b.typeface = UiStyle.typeface(if (active) 700 else 500)
            tabIcons[i].setColorFilter(toneColor(tone))
            (b.parent as View).background =
                if (active) rounded(MirzaTokens.alpha(MirzaTokens.primary.main, 0.08f), dp(MirzaTokens.Radius.SHAPE)) else null
        }
        if (index != QalamTabs.STUDIO && index != QalamTabs.MEETINGS) hideKeyboard()
        if (index == QalamTabs.DICTATION_HISTORY) loadHistory()
        if (index == QalamTabs.HOME || index == QalamTabs.FILES) refreshFiles()
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    private fun buildTabBar() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setBackgroundColor(CARD)
        setPadding(dp(4), dp(4), dp(4), dp(4))
        elevation = dp(8).toFloat()
        QalamTabs.labels.forEachIndexed { i, label ->
            val tab = LinearLayout(this@SetupActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                contentDescription = label
                setOnClickListener { selectTab(i) }
            }
            val icon = ImageView(this@SetupActivity).apply {
                setImageResource(QalamTabs.icons[i])
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val b = TextView(this@SetupActivity).apply {
                text = label
                applyType(MirzaTokens.Type.caption)
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, 0)
            }
            tabIcons += icon
            tabButtons += b
            tab.addView(icon, LinearLayout.LayoutParams(dp(MirzaTokens.Size.NAV_ICON), dp(MirzaTokens.Size.NAV_ICON)))
            tab.addView(b, LinearLayout.LayoutParams(WRAP, WRAP))
            addView(tab, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.NAV_ITEM), 1f).apply { setMargins(dp(2), 0, dp(2), 0) })
        }
    }

    // ---- Guided onboarding ------------------------------------------------

    /** Full-screen wizard: progress, visual, title, subtitle and exactly one primary CTA. */
    private fun buildOnboarding() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setBackgroundColor(BG)
        isClickable = true
        setPadding(dp(24), dp(24), dp(24), dp(24))

        obProgress = TextView(this@SetupActivity).apply { textSize = 14f; setTextColor(ACCENT_END); gravity = Gravity.CENTER }
        addView(obProgress, LinearLayout.LayoutParams(MATCH, WRAP))

        val middle = LinearLayout(this@SetupActivity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        obVisual = TextView(this@SetupActivity).apply {
            textSize = 72f
            gravity = Gravity.CENTER
            background = rounded(CARD, dp(MirzaTokens.Radius.CARD))
        }
        middle.addView(obVisual, LinearLayout.LayoutParams(dp(128), dp(128)).apply { setMargins(0, 0, 0, dp(32)) })
        obTitle = TextView(this@SetupActivity).apply { applyType(MirzaTokens.TextStyle(24f, 700, 1.5f)); setTextColor(TEXT); gravity = Gravity.CENTER }
        middle.addView(obTitle, LinearLayout.LayoutParams(MATCH, WRAP))
        obSubtitle = TextView(this@SetupActivity).apply {
            applyType(MirzaTokens.Type.body1)
            setTextColor(MUTED)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        }
        middle.addView(obSubtitle, LinearLayout.LayoutParams(MATCH, WRAP))
        obNote = TextView(this@SetupActivity).apply {
            textSize = 13f
            setTextColor(WARN)
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, 0)
        }
        middle.addView(obNote, LinearLayout.LayoutParams(MATCH, WRAP))

        addView(
            ScrollView(this@SetupActivity).apply { isFillViewport = true; addView(middle) },
            LinearLayout.LayoutParams(MATCH, 0, 1f),
        )

        obButton = primaryButton("") { onOnboardingAction() }.apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, dp(MirzaTokens.Size.BUTTON_XLARGE))
        }
        addView(obButton)

        obSkip = TextView(this@SetupActivity).apply {
            text = "ورود به برنامه (تنظیم کیبورد بعداً در تنظیمات)"
            applyType(MirzaTokens.Type.button)
            setTextColor(TEXT)
            gravity = Gravity.CENTER
            minHeight = dp(MirzaTokens.Size.BUTTON_LARGE)
            background = UiStyle.outlinedBg(this@SetupActivity)
            setOnClickListener {
                completeOnboarding()
            }
        }
        addView(obSkip, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(0, dp(12), 0, 0) })
    }

    private fun completeOnboarding() {
        prefs.onboardingCompleted = true
        renderOnboarding()
        selectTab(QalamTabs.HOME)
    }

    private fun onOnboardingAction() {
        when (obStep) {
            OnboardingStep.SIGN_IN -> startOAuthLogin()
            OnboardingStep.MIC -> requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            OnboardingStep.ENABLE_KEYBOARD -> startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            OnboardingStep.SELECT_KEYBOARD ->
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
            OnboardingStep.READY -> completeOnboarding()
        }
    }

    /** Shows the first unmet step, or hides the wizard and reveals the tabs once completed. */
    private fun renderOnboarding() {
        val done = prefs.onboardingCompleted
        onboardingView.visibility = if (done) View.GONE else View.VISIBLE
        tabBar.visibility = if (done) View.VISIBLE else View.GONE
        if (done) return

        obStep = onboardingStep(
            signedIn = api.auth.isSignedIn,
            micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED,
            imeEnabled = isImeEnabled(),
            imeSelected = isImeSelected(),
        )
        obProgress.text = "گام ${obStep.number.toPersianDigits()} از ۳"
        obNote.text = ""
        obSkip.visibility = View.GONE
        when (obStep) {
            OnboardingStep.SIGN_IN -> {
                obVisual.text = "〰️"
                obTitle.text = "حرف بزن، میرزا می‌نویسد"
                obSubtitle.text = "برای شروع وارد شوید."
                obButton.text = "ورود به حساب میرزا"
            }
            OnboardingStep.MIC -> {
                obVisual.text = "🎙"
                obTitle.text = "اجازه‌ی میکروفون"
                obSubtitle.text = "فقط هنگام ضبط گوش می‌دهد."
                obButton.text = "اجازه‌ی میکروفون"
            }
            OnboardingStep.ENABLE_KEYBOARD, OnboardingStep.SELECT_KEYBOARD, OnboardingStep.READY -> {
                obVisual.text = "⌨️"
                obTitle.text = "کیبورد صوتی میرزا قلم (مثل کیبورد گوگل)"
                obSubtitle.text = "دقیقاً مثل کیبورد صوتی گوگل؛ بدون نیاز به دسترسی‌های پیچیده، در هر برنامه‌ای صحبت کنید تا تایپ شود."
                obButton.text = when (obStep) {
                    OnboardingStep.ENABLE_KEYBOARD -> "روشن کردن کیبورد میرزا در تنظیمات"
                    OnboardingStep.SELECT_KEYBOARD -> "انتخاب کیبورد میرزا برای تایپ"
                    else -> "شروع به کار با میرزا قلم"
                }
                obSkip.visibility = if (obStep == OnboardingStep.READY) View.GONE else View.VISIBLE
            }
        }
    }

    private fun isImeEnabled() =
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).enabledInputMethodList.any { it.packageName == packageName }

    private fun isImeSelected() =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty().startsWith("$packageName/")

    private fun Int.toPersianDigits() = toString().map { '۰' + (it - '0') }.joinToString("")

    // ---- Studio -----------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun buildStudioTab() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(12))

        addView(titleText("کیبرد و حباب"))
        addView(body("دکمه را نگه دارید و حرف بزنید."))

        testStatusText = TextView(this@SetupActivity).apply { applyTone(Tone.MUTED) }
        addView(testStatusText, LinearLayout.LayoutParams(WRAP, WRAP).apply { setMargins(0, dp(8), 0, dp(8)) })

        // Pad sits at the top and takes all remaining height, so it shrinks with the IME.
        testResultEdit = EditText(this@SetupActivity).apply {
            hint = "متن اینجا نوشته می‌شود…"
            styleOutlined()
            gravity = Gravity.TOP or Gravity.START
            minHeight = 0 // let the pad shrink under the IME instead of pushing the mic button off-screen
            minimumHeight = dp(40)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) = Unit
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: android.text.Editable?) = renderStats()
            })
        }
        addView(testResultEdit, LinearLayout.LayoutParams(MATCH, 0, 1f))

        statsText = TextView(this@SetupActivity).apply { applyType(MirzaTokens.Type.caption); setTextColor(MUTED) }
        addView(statsText, LinearLayout.LayoutParams(WRAP, WRAP).apply { setMargins(dp(4), dp(8), 0, dp(4)) })

        val actions = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.HORIZONTAL }
        actions.addView(
            secondaryButton("کپی") { copyText(testResultEdit.text.toString()) },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(4), 0, dp(4), 0) },
        )
        actions.addView(
            secondaryButton("پاک") { testResultEdit.setText("") },
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { setMargins(dp(4), 0, dp(4), 0) },
        )
        addView(actions)

        testMicButton = Button(this@SetupActivity).apply {
            applyType(MirzaTokens.TextStyle(16f, 700, 24f / 16f))
            isAllCaps = false
            stateListAnimator = null
            setTextColor(Color.WHITE)
            // Mode tracking:
            // - If the user taps (< HOLD_MS), it enters TOGGLE mode: stays recording after finger lifts.
            // - If the user holds (>= HOLD_MS), it is PUSH-TO-TALK: releases as soon as finger lifts.
            // - If already recording in toggle mode and tapped again, it stops.
            var isToggleActive = false
            var downTime = 0L
            var wasRecordingOnDown = false

            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        downTime = System.currentTimeMillis()
                        val state = testController?.state
                        wasRecordingOnDown = state is DictationState.Recording || state is DictationState.Connecting || state is DictationState.AsyncRecording

                        if (state is DictationState.Connecting) {
                            isToggleActive = false
                            testController?.cancel()
                        } else if (!wasRecordingOnDown) {
                            // Start dictation right away so audio capture begins immediately
                            startTestDictation()
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        val pressDuration = System.currentTimeMillis() - downTime
                        if (wasRecordingOnDown) {
                            // User tapped while already recording -> Stop recording
                            isToggleActive = false
                            testController?.release()
                        } else {
                            if (pressDuration < HOLD_MS) {
                                // TAP -> User wants continuous recording without holding
                                isToggleActive = true
                            } else {
                                // HOLD -> User held the button and just let go -> Stop recording
                                isToggleActive = false
                                testController?.release()
                            }
                        }
                        v.performClick()
                        true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (!isToggleActive) {
                            testController?.release()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        addView(testMicButton, LinearLayout.LayoutParams(MATCH, dp(MirzaTokens.Size.BUTTON_XLARGE)).apply { setMargins(0, dp(12), 0, 0) })
        renderTestState(DictationState.Idle)
        renderStats()
    }

    private fun renderStats() {
        val (words, minutes) = dictationStats(testResultEdit.text.toString())
        statsText.text = if (words == 0) "" else "$words کلمه · حدود $minutes دقیقه صرفه‌جویی در تایپ"
    }

    private fun copyText(text: String) {
        if (text.isBlank()) return toast("متنی برای کپی وجود ندارد")
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Mirza Qalam", text))
        toast("کپی شد")
    }

    // ---- Meetings ---------------------------------------------------------

    private enum class MeetingPhase { IDLE, RECORDING, PAUSED, BUSY }

    private fun buildMeetingsTab() = ScrollView(this).apply {
        isFillViewport = true
        clipToPadding = false
        val col = LinearLayout(this@SetupActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        col.addView(titleText("ضبط جلسه"))
        meetingStatus = TextView(this@SetupActivity).apply {
            applyType(MirzaTokens.Type.body2)
            setTextColor(MUTED)
            setPadding(0, dp(8), 0, 0)
            text = "ضبط کنید یا فایل صوتی انتخاب کنید."
        }
        col.addView(meetingStatus)

        val recorder = cardView()
        meetingTimer = TextView(this@SetupActivity).apply {
            textSize = 40f
            typeface = Typeface.MONOSPACE
            setTextColor(TEXT)
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            text = formatElapsed(0)
        }
        recorder.addView(meetingTimer, LinearLayout.LayoutParams(MATCH, WRAP))
        meetingWave = WaveView(this@SetupActivity, ACCENT_END)
        recorder.addView(meetingWave, LinearLayout.LayoutParams(MATCH, dp(56)).apply { setMargins(0, dp(8), 0, dp(12)) })
        val controls = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.HORIZONTAL }
        meetingRecordButton = primaryButton("🎙️ ضبط جلسه") { onMeetingRecordTapped() }
        controls.addView(meetingRecordButton, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        val callRecordButton = secondaryButton("📞 تماس و میتینگ") { startOnlineCallRecording() }
        controls.addView(callRecordButton, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        meetingFinishButton = primaryButton("■ پایان") { finishMeetingRecording() }.apply { background = UiStyle.filledBg(this@SetupActivity, MirzaTokens.primary.dark, MirzaTokens.primary.darker) }
        controls.addView(meetingFinishButton, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        recorder.addView(controls)
        if (OpusEncoder.isSupported) {
            // The Meetings page is a voice recorder: recording lives on its own screen and saves into a visible folder.
            recorder.visibility = View.GONE
            col.addView(cardView().apply {
                addView(stepTitle("🎙️ ضبط‌کننده"))
                addView(body("ضبط فشرده (Opus)، مستقیم در پوشهٔ «${RecordingLibrary.APP_FOLDER}»؛ پخش، تغییر نام، انتقال به پوشهٔ دیگر و اشتراک."))
                addView(primaryButton("باز کردن ضبط‌کننده") { startActivity(Intent(this@SetupActivity, RecorderActivity::class.java)) })
            })
        }
        col.addView(recorder)
        col.addView(cardView().apply {
            addView(stepTitle("📝 متن و Markdown"))
            addView(body("باز کردن، خواندن و ویرایش فایل‌های md، txt، json، srt و html؛ ذخیره و اشتراک."))
            addView(secondaryButton("باز کردن فایل متنی") { startActivity(Intent(this@SetupActivity, MarkdownActivity::class.java)) })
        })
        // The just-finished recording, right where the user pressed stop, with Save first.
        lastRecordingHost = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(lastRecordingHost)

        meetingPickButton = secondaryButton("📁 انتخاب فایل صوتی") { pickAudioFile() }
        col.addView(meetingPickButton)

        meetingTranscript = EditText(this@SetupActivity).apply {
            hint = "متن جلسه اینجا می‌آید…"
            styleOutlined()
            gravity = Gravity.TOP or Gravity.START
            // No maxLines: inside the page ScrollView an inner scroll never gets the gesture, so
            // the box grows with the text and the page scrolls instead.
            minLines = 6
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        col.addView(meetingTranscript, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(0, dp(12), 0, 0) })

        col.addView(stepTitle("قالب خروجی").apply { setPadding(0, dp(16), 0, dp(4)) })
        val templates = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.HORIZONTAL }
        MeetingTemplate.entries.forEach { t ->
            val b = secondaryButton(templateChip(t)) { meetingTemplate = t; renderTemplateButtons() }
            templateButtons[t] = b
            templates.addView(b, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(3), dp(8), dp(3), 0) })
        }
        col.addView(templates)

        meetingProcessButton = primaryButton("✨ پردازش") { processMeetingText() }.apply {
            layoutParams = LinearLayout.LayoutParams(MATCH, dp(MirzaTokens.Size.BUTTON_LARGE)).apply { setMargins(0, dp(16), 0, 0) }
        }
        col.addView(meetingProcessButton)

        meetingResultHost = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(meetingResultHost)

        col.addView(stepTitle("ضبط‌های من").apply { setPadding(0, dp(24), 0, dp(4)) })
        col.addView(TextView(this@SetupActivity).apply {
            applyType(MirzaTokens.Type.body2)
            setTextColor(MUTED)
            text = "همه‌ی ضبط‌ها روی همین گوشی می‌مانند تا خودتان پاکشان کنید."
        })
        recordingsList = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(recordingsList)
        addView(col)

        renderTemplateButtons()
        renderMeetingControls()
    }

    private fun renderTemplateButtons() {
        templateButtons.forEach { (t, b) ->
            val selected = t == meetingTemplate
            // Web chip, soft when selected: primary.light text on a 16 % primary tint; outlined otherwise.
            b.background = if (selected) rounded(MirzaTokens.soft(Tone.ACTIVE).background, dp(MirzaTokens.Radius.CHIP))
                else UiStyle.outlinedBg(this)
            b.setTextColor(if (selected) MirzaTokens.Accent.primary else TEXT)
        }
    }

    private fun renderMeetingControls() {
        val phase = meetingPhase
        meetingRecordButton.text = when (phase) {
            MeetingPhase.RECORDING -> "⏸ مکث"
            MeetingPhase.PAUSED -> "▶ ادامه"
            else -> "🎙️ ضبط جلسه"
        }
        meetingRecordButton.isEnabled = phase != MeetingPhase.BUSY
        meetingFinishButton.visibility = if (phase == MeetingPhase.RECORDING || phase == MeetingPhase.PAUSED) View.VISIBLE else View.GONE
        meetingPickButton.isEnabled = phase == MeetingPhase.IDLE
        meetingProcessButton.isEnabled = phase == MeetingPhase.IDLE
    }

    private fun renderMeetingTimer() {
        val running = if (meetingPhase == MeetingPhase.RECORDING) System.currentTimeMillis() - meetingSegmentStart else 0L
        meetingTimer.text = formatElapsed(meetingElapsedMs + running)
    }

    private fun setMeetingPhase(phase: MeetingPhase, status: String? = null) {
        meetingPhase = phase
        if (status != null) meetingStatus.text = status
        // Foreground service + wake lock outlive screen-off and app switches while recording.
        // A paused call recording keeps the service so the same projection can be reused on resume
        // (Android 14+ grants one MediaProjection per consent).
        if (phase == MeetingPhase.RECORDING) MeetingRecordingService.start(this)
        else if (phase == MeetingPhase.PAUSED && SystemAudioHub.projection != null) Unit
        else if (phase != MeetingPhase.BUSY) {
            // Clear synchronously: the service stop is async and a new segment must not see a stale projection.
            SystemAudioHub.clear()
            MeetingRecordingService.stop(this)
            if (systemAudioFlow.phase == SystemAudioFlow.Phase.READY) systemAudioFlow.reset()
        }
        if (phase == MeetingPhase.RECORDING) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            main.post(meetingTick)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            meetingWave.clear()
        }
        renderMeetingControls()
    }

    private fun appendMeetingText(text: String) {
        meetingTranscript.setText(joinTranscript(listOf(meetingTranscript.text.toString(), text)))
        meetingTranscript.setSelection(meetingTranscript.text.length)
    }

    private fun onMeetingRecordTapped() {
        when (meetingPhase) {
            MeetingPhase.IDLE, MeetingPhase.PAUSED -> startMeetingSegment()
            MeetingPhase.RECORDING -> pauseMeetingRecording()
            MeetingPhase.BUSY -> Unit
        }
    }

    /** Returns true when a segment is recording. */
    private fun startMeetingSegment(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return false
        }
        val studio = testController?.state
        if (studio != null && studio !is DictationState.Idle && studio !is DictationState.Failed) {
            toast("ابتدا ضبط استودیو را تمام کنید")
            return false
        }
        if (meetingPhase == MeetingPhase.IDLE) {
            meetingElapsedMs = 0L
            meetingTranscript.setText("")
        }
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            // Fire-and-forget: recording works without it, but the notification stays hidden.
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
        val store = RecordingsHub.store(this)
        val rec = currentRecording ?: store.create().also {
            currentRecording = it
            RecordingsHub.activeId = it.id
            shownRecordingId = it.id
        }
        val live = api.auth.isSignedIn
        val projection = SystemAudioHub.projection
        if (!meeting.startSegment(rec.newSegmentFile(), live, projection)) {
            toast("میکروفون در دسترس نیست")
            if (rec.pcmBytes() == 0L && meetingPhase == MeetingPhase.IDLE) {
                rec.delete()
                currentRecording = null
                RecordingsHub.activeId = null
            }
            return false
        }
        meetingSegmentStart = System.currentTimeMillis()
        val saved = "صدا مستقیم روی گوشی ذخیره می‌شود"
        val status = when {
            meeting.systemAudioActive -> "در حال ضبط میکروفون و صدای پخش‌شده… $saved. برنامه را نبندید"
            else -> {
                if (projection != null) toast("ضبط صدای پخش‌شده راه‌اندازی نشد؛ فقط میکروفون ضبط می‌شود")
                if (live) "در حال ضبط… $saved. برنامه را نبندید"
                else "در حال ضبط بدون اینترنت… $saved. بعد از ورود به حساب، متن آماده می‌شود"
            }
        }
        setMeetingPhase(MeetingPhase.RECORDING, status)
        renderRecordings()
        return true
    }

    /** Ends the current segment, then lands in [next] with its live text appended. */
    private fun stopMeetingSegment(next: MeetingPhase, status: String) {
        meetingElapsedMs += System.currentTimeMillis() - meetingSegmentStart
        setMeetingPhase(MeetingPhase.BUSY, "در حال پایان بخش ضبط…")
        meeting.stopSegment { result ->
            appendMeetingText(result.text)
            currentRecording?.update {
                it.copy(
                    transcript = meetingTranscript.text.toString(),
                    durationMs = meetingElapsedMs,
                    liveComplete = it.liveComplete && result.complete,
                )
            }
            if (next == MeetingPhase.IDLE) {
                setMeetingPhase(next)
                currentRecording?.let { finalizeRecording(it, liveDone = true) }
            } else {
                val note = if (result.complete) status else "$status — متن این بخش بعداً کامل می‌شود"
                setMeetingPhase(next, note)
            }
            renderMeetingTimer()
        }
    }

    private fun pauseMeetingRecording() =
        stopMeetingSegment(MeetingPhase.PAUSED, "ضبط متوقف شد؛ برای ادامه دکمه‌ی ادامه را بزنید")

    private fun finishMeetingRecording() {
        if (meetingPhase == MeetingPhase.RECORDING) {
            stopMeetingSegment(MeetingPhase.IDLE, "")
        } else if (meetingPhase == MeetingPhase.PAUSED) {
            setMeetingPhase(MeetingPhase.IDLE)
            currentRecording?.let { finalizeRecording(it, liveDone = true) }
        }
    }

    /**
     * The recording is finished (or the screen is closing). When live text covered every segment
     * it is done; otherwise the whole audio goes to background transcription. Never loses audio.
     */
    private fun finalizeRecording(rec: Recording, liveDone: Boolean) {
        val text = meetingTranscript.text.toString()
        val m = rec.update {
            val complete = liveDone && it.liveComplete && text.isNotBlank()
            it.copy(
                state = if (complete) RecordingState.DONE else RecordingState.SAVED,
                transcript = text,
                durationMs = maxOf(meetingElapsedMs, rec.pcmDurationMs()),
            )
        }
        currentRecording = null
        RecordingsHub.activeId = null
        RecordingsHub.processor(this).enqueue(rec)
        if (!isDestroyed) {
            val save = "برای نگه‌داشتن فایل در پوشه‌ی دلخواه، «ذخیره فایل صوتی» را در کارت زیر بزنید."
            meetingStatus.text = when {
                m.state == RecordingState.DONE -> "✓ ضبط و متن ذخیره شد. $save"
                !api.auth.isSignedIn -> "✓ صدا ذخیره شد. $save برای متن، وارد حساب میرزا شوید."
                else -> "✓ صدا ذخیره شد؛ متن کامل در پس‌زمینه آماده می‌شود. $save"
            }
            renderRecordings()
        }
    }

    private fun onRecordingChanged(rec: Recording) {
        if (isDestroyed) return
        val m = rec.meta
        if (rec.id == shownRecordingId && meetingPhase == MeetingPhase.IDLE && m.state == RecordingState.DONE &&
            m.transcript.isNotBlank() && m.transcript != meetingTranscript.text.toString()
        ) {
            meetingTranscript.setText(m.transcript)
            meetingStatus.text = "متن کامل جلسه آماده شد؛ قالب را انتخاب و پردازش کنید"
        }
        renderRecordings()
    }

    private val persianDate by lazy {
        android.icu.text.SimpleDateFormat("yyyy/MM/dd HH:mm", android.icu.util.ULocale("fa_IR@calendar=persian"))
    }

    private fun recordingStatusText(rec: Recording, m: RecordingMeta): String = when (m.state) {
        RecordingState.RECORDING -> if (rec.id == currentRecording?.id) "در حال ضبط" else "ضبط ناتمام (ذخیره شده)"
        RecordingState.SAVED -> m.error ?: "در صف رونویسی"
        RecordingState.UPLOADING -> m.error ?: "در حال ارسال صدا…"
        RecordingState.TRANSCRIBING -> m.error ?: "در حال رونویسی روی سرور…"
        RecordingState.DONE -> "✓ متن آماده است"
        RecordingState.FAILED -> m.error ?: "ناموفق؛ صدا ذخیره است"
    }

    private fun renderRecordings() {
        if (!::recordingsList.isInitialized) return
        recordingsList.removeAllViews()
        val all = RecordingsHub.store(this).list()
        if (all.isEmpty()) {
            recordingsList.addView(TextView(this).apply {
                applyType(MirzaTokens.Type.body2)
                setTextColor(MUTED)
                setPadding(0, dp(8), 0, 0)
                text = "هنوز ضبطی ندارید."
            })
            return
        }
        // The newest finished recording sits under the recorder; the list holds the rest.
        val latest = all.firstOrNull { it.id != currentRecording?.id }
        renderLastRecording(latest)
        val rest = all.filter { it.id != latest?.id }
        if (rest.isEmpty()) {
            recordingsList.addView(TextView(this).apply {
                applyType(MirzaTokens.Type.body2)
                setTextColor(MUTED)
                setPadding(0, dp(8), 0, 0)
                text = "ضبط دیگری ندارید."
            })
        }
        rest.take(MAX_LISTED_RECORDINGS).forEach { recordingsList.addView(recordingRow(it)) }
    }

    private fun renderLastRecording(rec: Recording?) {
        if (!::lastRecordingHost.isInitialized) return
        lastRecordingHost.removeAllViews()
        if (rec != null) lastRecordingHost.addView(recordingRow(rec, prominent = true))
    }

    private fun recordingRow(rec: Recording, prominent: Boolean = false): View {
        val m = rec.meta
        val card = cardView()
        val durationMs = maxOf(m.durationMs, rec.pcmDurationMs())
        val minutes = (durationMs / 60_000).toInt()
        val size = formatFileSize(rec.audioFile.length().takeIf { it > 0 } ?: rec.pcmBytes())
        card.addView(TextView(this).apply {
            applyType(MirzaTokens.Type.subtitle1)
            setTextColor(TEXT)
            val prefix = if (prominent) "✓ آخرین ضبط، ذخیره شد · " else ""
            text = "$prefix${persianDate.format(java.util.Date(m.createdAt))} · ${formatElapsed(durationMs)}"
            contentDescription = "ضبط $minutes دقیقه"
        })
        card.addView(TextView(this).apply {
            applyType(MirzaTokens.Type.body2)
            setTextColor(if (m.state == RecordingState.FAILED) MirzaTokens.Accent.error else MUTED)
            text = "${recordingStatusText(rec, m)} · $size"
        })
        val active = rec.id == currentRecording?.id
        if (active) return card

        // Row 1: save to the phone (the user picks where: Downloads, Drive, …).
        val save = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        save.addView(
            primaryButton("💾 ذخیره فایل صوتی") { startSave(rec, "audio") },
            LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(2), dp(10), dp(2), 0) },
        )
        if (m.transcript.isNotBlank()) save.addView(
            secondaryButton("ذخیره متن") { startSave(rec, "text") },
            LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(2), dp(10), dp(2), 0) },
        )
        card.addView(save)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun action(label: String, onClick: () -> Unit) = actions.addView(
            secondaryButton(label, onClick),
            LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_MEDIUM), 1f).apply { setMargins(dp(2), dp(6), dp(2), 0) },
        )
        if (m.transcript.isNotBlank()) action("نمایش متن") {
            shownRecordingId = rec.id
            meetingTranscript.setText(m.transcript)
            meetingStatus.text = if (m.state == RecordingState.DONE) "متن این ضبط نمایش داده شد" else "متن زنده‌ی این ضبط (ممکن است ناقص باشد)"
        }
        val retryable = m.state == RecordingState.FAILED ||
            (m.state == RecordingState.SAVED && !RecordingsHub.processor(this).isBusy(rec))
        if (retryable) action("دوباره") {
            if (!api.auth.isSignedIn) { toast("ابتدا در تب تنظیمات وارد حساب میرزا شوید"); return@action }
            shownRecordingId = rec.id
            RecordingsHub.processor(this).enqueue(rec, force = true)
            toast("رونویسی دوباره شروع شد")
        }
        action("اشتراک") { shareRecording(rec) }
        action("حذف") { confirmDeleteRecording(rec) }
        card.addView(actions)
        return card
    }

    /** Opens the system "save as" screen; [kind] is "audio" (.m4a) or "text" (.txt). */
    private fun startSave(rec: Recording, kind: String) {
        val stamp = persianDate.format(java.util.Date(rec.meta.createdAt)).replace('/', '-').replace(':', '-')
        val (mime, name) = if (kind == "audio") "audio/mp4" to "میرزا قلم $stamp.m4a" else "text/plain" to "میرزا قلم $stamp.txt"
        pendingSave = rec.id to kind
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, name)
        }
        try {
            startActivityForResult(intent, REQ_SAVE_FILE)
        } catch (e: Exception) {
            pendingSave = null
            toast("صفحه‌ی ذخیره باز نشد؛ از «اشتراک» استفاده کنید")
        }
    }

    private fun finishSave(target: Uri) {
        val (id, kind) = pendingSave ?: return
        pendingSave = null
        val rec = RecordingsHub.store(this).get(id) ?: return toast("این ضبط دیگر وجود ندارد")
        fun write(from: (java.io.OutputStream) -> Unit) {
            io.execute {
                val ok = runCatching {
                    contentResolver.openOutputStream(target, "w")!!.use(from)
                }
                main.post {
                    if (isDestroyed) return@post
                    ok.onSuccess { toast(if (kind == "audio") "فایل صوتی ذخیره شد" else "متن ذخیره شد") }
                    ok.onFailure { toast("ذخیره نشد: ${it.message ?: ""}") }
                }
            }
        }
        if (kind == "text") {
            write { it.write(rec.meta.transcript.toByteArray(Charsets.UTF_8)) }
            return
        }
        toast("در حال آماده‌سازی فایل صوتی…")
        RecordingsHub.processor(this).withCompressedAudio(rec) { result ->
            result.onSuccess { file -> write { out -> file.inputStream().use { it.copyTo(out) } } }
            result.onFailure { main.post { toast("آماده‌سازی فایل ناموفق بود: ${it.message ?: ""}") } }
        }
    }

    private fun shareRecording(rec: Recording) {
        toast("در حال آماده‌سازی فایل صوتی…")
        RecordingsHub.processor(this).withCompressedAudio(rec) { result ->
            main.post {
                if (isDestroyed) return@post
                result.onFailure { toast("آماده‌سازی فایل ناموفق بود: ${it.message ?: ""}") }
                result.onSuccess { file ->
                    val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.recordings", file)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "audio/mp4"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "ضبط میرزا قلم ${persianDate.format(java.util.Date(rec.meta.createdAt))}")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(send, "اشتراک یا ذخیره‌ی فایل صوتی"))
                    renderRecordings()
                }
            }
        }
    }

    private fun confirmDeleteRecording(rec: Recording) {
        android.app.AlertDialog.Builder(this)
            .setTitle("حذف ضبط")
            .setMessage("صدا و متن این ضبط برای همیشه از گوشی پاک می‌شود. مطمئنید؟")
            .setPositiveButton("حذف") { _, _ ->
                if (RecordingsHub.processor(this).isBusy(rec)) {
                    toast("این ضبط در حال ارسال است؛ کمی بعد دوباره امتحان کنید")
                } else {
                    rec.delete()
                    if (shownRecordingId == rec.id) shownRecordingId = null
                    renderRecordings()
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun pickAudioFile() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "audio/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        try {
            startActivityForResult(Intent.createChooser(intent, "انتخاب فایل صوتی"), REQ_PICK_AUDIO)
        } catch (_: Exception) {
            toast("برنامه‌ای برای انتخاب فایل پیدا نشد")
        }
    }

    private fun startOnlineCallRecording() {
        if (!api.auth.isSignedIn) {
            toast("برای ضبط تماس ابتدا وارد حساب کاربری شوید")
            return
        }
        if (meetingPhase != MeetingPhase.IDLE) {
            toast("ابتدا ضبط جاری را پایان دهید")
            return
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
            toast("در این نسخهٔ اندروید ضبط صدای سیستم پشتیبانی نمی‌شود؛ ضبط با میکروفون شروع می‌شود")
            startMeetingSegment()
            return
        }
        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        performSystemAudioAction(systemAudioFlow.begin(micOk))
    }

    /** Carries out the step [SystemAudioFlow] asked for; every denial or failure ends with cleanup. */
    private fun performSystemAudioAction(action: SystemAudioFlow.Action) {
        when (action) {
            SystemAudioFlow.Action.NONE, SystemAudioFlow.Action.START_SERVICE -> Unit
            SystemAudioFlow.Action.REQUEST_MIC ->
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_CALL_MIC)
            SystemAudioFlow.Action.REQUEST_CONSENT -> {
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                try {
                    startActivityForResult(manager!!.createScreenCaptureIntent(), REQ_MEDIA_PROJECTION)
                } catch (_: Exception) {
                    performSystemAudioAction(systemAudioFlow.onConsentResult(granted = false))
                }
            }
            SystemAudioFlow.Action.START_RECORDING ->
                if (onlineViaRecorder) openRecorderForOnline() else if (!startMeetingSegment()) releaseSystemAudio()
            SystemAudioFlow.Action.ABORT_MIC_DENIED -> {
                onlineViaRecorder = false
                toast("برای ضبط تماس، اجازهٔ میکروفون لازم است")
            }
            SystemAudioFlow.Action.ABORT_CONSENT_DENIED -> {
                releaseSystemAudio()
                toast("مجوز ضبط صدای سیستم داده نشد؛ برای ضبط فقط با میکروفون، دکمهٔ ضبط با میکروفون را بزنید")
            }
            SystemAudioFlow.Action.ABORT_SERVICE_FAILED -> {
                releaseSystemAudio()
                toast("راه‌اندازی ضبط صدای سیستم ناموفق بود")
            }
            SystemAudioFlow.Action.NOTIFY_STOPPED ->
                toast("ضبط صدای سیستم متوقف شد؛ ضبط میکروفون ادامه دارد")
        }
    }

    /** Drops the projection, its foreground service and the flow state when no recording uses them. */
    private fun releaseSystemAudio() {
        onlineViaRecorder = false
        SystemAudioHub.clear()
        systemAudioFlow.reset()
        if (meetingPhase == MeetingPhase.IDLE) MeetingRecordingService.stop(this)
    }

    private val systemAudioListener = object : SystemAudioHub.Listener {
        override fun onServiceReady(ok: Boolean) =
            performSystemAudioAction(systemAudioFlow.onServiceReady(ok))

        override fun onProjectionStopped() =
            performSystemAudioAction(systemAudioFlow.onProjectionStopped())
    }

    @Deprecated("Activity-based result API; this screen is a plain Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_MEDIA_PROJECTION) {
            val grant = data?.takeIf { resultCode == RESULT_OK }
            val action = systemAudioFlow.onConsentResult(granted = grant != null)
            if (action == SystemAudioFlow.Action.START_SERVICE && grant != null) {
                try {
                    MeetingRecordingService.startWithProjection(this, resultCode, grant)
                } catch (_: Exception) {
                    performSystemAudioAction(systemAudioFlow.onServiceReady(ok = false))
                }
            } else {
                performSystemAudioAction(action)
            }
            return
        }
        if (requestCode == REQ_SAVE_FILE) {
            val target = data?.data
            if (resultCode == RESULT_OK && target != null) finishSave(target) else pendingSave = null
            return
        }
        if (requestCode != REQ_PICK_AUDIO || resultCode != RESULT_OK || data == null) return
        val uris = buildList {
            data.data?.let { add(it) }
            data.clipData?.let { clip -> for (i in 0 until clip.itemCount) add(clip.getItemAt(i).uri) }
        }.distinct()
        transcribeAudioFiles(uris)
    }

    /** ACTION_SEND / ACTION_SEND_MULTIPLE audio or video → Meetings tab. Returns true when consumed. */
    private fun handleSharedAudio(intent: Intent?): Boolean {
        val action = intent?.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return false
        val uris = sharedStreamUris(intent)
        // Consume it so a rotation / recreate does not transcribe the same file again.
        intent.action = null
        if (uris.isEmpty()) return false
        selectTab(QalamTabs.MEETINGS)
        meetingStatus.text = "فایل صوتی دریافت شد"
        transcribeAudioFiles(uris)
        return true
    }

    @Suppress("DEPRECATION")
    private fun sharedStreamUris(intent: Intent): List<Uri> {
        val tiramisu = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
        return if (intent.action == Intent.ACTION_SEND) {
            val one = if (tiramisu) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
            listOfNotNull(one)
        } else {
            val many = if (tiramisu) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
            many.orEmpty()
        }
    }

    private fun displayName(uri: Uri): String = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: "فایل صوتی"

    private fun transcribeAudioFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (meetingPhase != MeetingPhase.IDLE) return toast("ابتدا ضبط جاری را پایان دهید")
        if (!api.auth.isSignedIn) {
            meetingStatus.text = "فایل دریافت شد؛ برای رونویسی ابتدا در تنظیمات وارد شوید و دوباره بفرستید"
            return
        }
        setMeetingPhase(MeetingPhase.BUSY, "در حال رونویسی فایل…")
        io.execute {
            uris.forEachIndexed { i, uri ->
                val label = "${displayName(uri)} (${(i + 1).toPersianDigits()}/${uris.size.toPersianDigits()})"
                val result = runCatching {
                    meeting.transcribeFile(uri) { p ->
                        runOnUiThread { meetingStatus.text = "رونویسی $label · ${(p * 100).toInt().toPersianDigits()}٪" }
                    }
                }
                runOnUiThread {
                    result.fold(
                        onSuccess = { t ->
                            if (t.text.isNotEmpty()) appendMeetingText(t.text)
                            if (!t.complete) toast("رونویسی کامل نشد؛ متنِ دریافت‌شده درج شد")
                        },
                        onFailure = { toast(it.message ?: "خواندن فایل ناموفق بود") },
                    )
                }
            }
            runOnUiThread {
                val has = meetingTranscript.text.isNotBlank()
                setMeetingPhase(MeetingPhase.IDLE, if (has) "رونویسی آماده است؛ قالب را انتخاب و پردازش کنید" else "متنی از فایل استخراج نشد")
            }
        }
    }

    private fun processMeetingText() {
        val text = meetingTranscript.text.toString().trim()
        if (text.isEmpty()) return toast("ابتدا جلسه را ضبط یا فایل صوتی را انتخاب کنید")
        if (!api.auth.isSignedIn) return toast("ابتدا در تب تنظیمات وارد حساب میرزا شوید")
        setMeetingPhase(MeetingPhase.BUSY, "در حال پردازش هوشمند جلسه…")
        val template = meetingTemplate
        io.execute {
            val result = runCatching { api.processMeeting(text, template.key).first }
            runOnUiThread {
                result.fold(
                    onSuccess = {
                        meetingResult = it
                        renderMeetingResult(it)
                        setMeetingPhase(MeetingPhase.IDLE, "نتیجه آماده است")
                    },
                    onFailure = { setMeetingPhase(MeetingPhase.IDLE, it.message ?: "پردازش جلسه ناموفق بود") },
                )
            }
        }
    }

    private fun renderMeetingResult(markdown: String) {
        meetingResultHost.removeAllViews()
        val card = cardView()
        parseMarkdownBlocks(markdown).forEach { b ->
            val tv = TextView(this).apply {
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                setTextColor(TEXT)
                setLineSpacing(0f, 1.25f)
                when (b.kind) {
                    MdKind.HEADING1 -> { text = b.text; textSize = 20f; typeface = Typeface.DEFAULT_BOLD; setTextColor(ACCENT_END); setPadding(0, dp(10), 0, dp(6)) }
                    MdKind.HEADING2 -> { text = b.text; textSize = 17f; typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(10), 0, dp(4)) }
                    MdKind.HEADING3 -> { text = b.text; textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setPadding(0, dp(8), 0, dp(2)) }
                    MdKind.BULLET -> { text = "• ${b.text}"; textSize = 15f; setPadding(dp(8), dp(2), 0, dp(2)) }
                    MdKind.TABLE_HEADER -> { text = b.text; textSize = 14f; typeface = Typeface.DEFAULT_BOLD; background = rounded(BORDER, dp(8)); setPadding(dp(8), dp(6), dp(8), dp(6)) }
                    MdKind.TABLE_ROW -> { text = b.text; textSize = 14f; setPadding(dp(8), dp(6), dp(8), dp(6)) }
                    MdKind.PARAGRAPH -> { text = b.text; textSize = 15f; setPadding(0, dp(4), 0, dp(4)) }
                }
            }
            card.addView(tv, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(secondaryButton("کپی") { copyText(meetingResult) }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(4), dp(10), dp(4), 0) })
        row.addView(secondaryButton("اشتراک‌گذاری") { shareText(meetingResult) }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { setMargins(dp(4), dp(10), dp(4), 0) })
        card.addView(row)
        meetingResultHost.addView(card)
    }

    private fun shareText(text: String) {
        if (text.isBlank()) return
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(send, "اشتراک‌گذاری"))
    }

    // ---- History ----------------------------------------------------------

    private var currentSearchQuery = ""
    private var currentSearchScope = "all"
    private var searchDebounceRunnable: Runnable? = null
    private val searchHandler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun buildHistoryTab() = ScrollView(this).apply {
        isFillViewport = true
        clipToPadding = false
        val col = LinearLayout(this@SetupActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        col.addView(titleText("تاریخچهٔ دیکته"))

        // Search Input Card
        val searchCard = cardView()
        searchCard.background = null
        searchCard.elevation = 0f
        searchCard.setPadding(0, 0, 0, 0)
        val searchInput = EditText(this@SetupActivity).apply {
            hint = "🔍 جستجو…"
            styleOutlined()
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchDebounceRunnable?.let { searchHandler.removeCallbacks(it) }
                    val r = Runnable {
                        currentSearchQuery = s?.toString()?.trim().orEmpty()
                        loadHistory()
                    }
                    searchDebounceRunnable = r
                    searchHandler.postDelayed(r, 400)
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        searchCard.addView(searchInput)
        col.addView(searchCard)

        historyStatus = TextView(this@SetupActivity).apply { applyType(MirzaTokens.Type.body2); setTextColor(MUTED); setPadding(0, dp(12), 0, 0) }
        col.addView(historyStatus)
        historyList = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.VERTICAL }
        col.addView(historyList)
        addView(col)
    }

    private var historyLoading = false

    private fun loadHistory() {
        if (!api.auth.isSignedIn) {
            historyList.removeAllViews()
            historyStatus.text = "برای دیدن تاریخچه وارد شوید."
            return
        }
        if (historyLoading) return
        historyLoading = true
        historyStatus.text = if (currentSearchQuery.isEmpty()) "در حال بارگذاری…" else "در حال جستجو…"
        io.execute {
            val q = currentSearchQuery
            val sc = currentSearchScope
            val result = runCatching { api.fetchHistory(query = q, scope = sc) }
            runOnUiThread {
                historyLoading = false
                if (isDestroyed) return@runOnUiThread
                result.fold(
                    onSuccess = { renderHistory(it) },
                    onFailure = { historyStatus.text = it.message ?: "خطا در دریافت نتایج" },
                )
            }
        }
    }

    private fun renderHistory(items: List<DictationItem>) {
        historyList.removeAllViews()
        historyStatus.text = if (items.isEmpty()) {
            if (currentSearchQuery.isNotEmpty()) "موردی مطابق «$currentSearchQuery» یافت نشد" else "هنوز چیزی نیست."
        } else ""
        items.forEach { item ->
            val card = cardView()
            val headerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(6))
            }
            val typeBadge = TextView(this).apply {
                text = when (item.type) {
                    "ocr" -> "📄 سند"
                    "transcribe" -> "🎙️ صوت"
                    else -> "✍️ دیکته"
                }
                applyTone(Tone.ACTIVE)
            }
            val timeView = TextView(this).apply {
                text = formatTimestamp(item.createdAt)
                applyType(MirzaTokens.Type.caption)
                setTextColor(MUTED)
                setPadding(dp(8), 0, 0, 0)
            }
            headerRow.gravity = Gravity.CENTER_VERTICAL
            headerRow.addView(typeBadge)
            headerRow.addView(timeView)
            card.addView(headerRow)
            card.addView(TextView(this).apply {
                text = item.text
                applyType(MirzaTokens.Type.body1)
                setTextColor(TEXT)
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                setPadding(0, 0, 0, dp(8))
            })
            val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            btnRow.addView(secondaryButton("کپی") { copyText(item.text) }, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(4), 0, 0, 0) })
            if (!item.audioUrl.isNullOrEmpty()) {
                val durText = if (item.durationSeconds != null && item.durationSeconds > 0) " (${item.durationSeconds.toInt()}s)" else ""
                btnRow.addView(secondaryButton("پخش صوت$durText") {
                    try {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(item.audioUrl))
                        startActivity(intent)
                    } catch (e: Exception) {
                        Toast.makeText(this, "امکان پخش فایل وجود ندارد", Toast.LENGTH_SHORT).show()
                    }
                }, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(0, 0, dp(4), 0) })
            }
            card.addView(btnRow)
            historyList.addView(card)
        }
    }

    // ---- Settings ---------------------------------------------------------

    private fun buildSettingsTab() = ScrollView(this).apply {
        isFillViewport = true
        clipToPadding = false
        val col = LinearLayout(this@SetupActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
        }
        col.addView(titleText("حساب"))
        col.addView(openPageCard("کیبرد و حباب", "راه‌اندازی کیبرد و حباب، و آزمون دیکته", QalamTabs.STUDIO))
        col.addView(appearanceCard())

        // Account and credit (loaded in refresh()).
        val account = cardView()
        loginStatusBadge = statusBadge("در حال بررسی…", MUTED)
        account.addView(loginStatusBadge)
        walletInfo = TextView(this@SetupActivity).apply {
            textSize = 14f
            setTextColor(TEXT)
            setPadding(0, 0, 0, dp(8))
        }
        account.addView(walletInfo)
        loginButton = primaryButton("ورود به حساب میرزا") {
            if (api.auth.isSignedIn) {
                api.auth.signOut()
                refresh()
            } else {
                startOAuthLogin()
            }
        }
        account.addView(loginButton)
        // Same providers as the web sign-in page, shown only while signed out.
        socialHost = LinearLayout(this@SetupActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(body("یا").apply { gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0) })
            addView(socialButton("ورود با گوگل", R.drawable.ic_google) { startOAuthLogin("google") })
            addView(socialButton("ورود با تلگرام", R.drawable.ic_telegram) { startOAuthLogin("telegram") })
        }
        account.addView(socialHost)
        account.addView(secondaryButton("افزایش اعتبار") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://getmirza.ir/dashboard/billing")))
        })
        col.addView(account)

        // Readiness: one line per permission; the fix button shows only while it is missing.
        val ready = cardView()
        ready.addView(stepTitle("آماده‌سازی"))
        micStatusBadge = statusBadge("بررسی…", MUTED)
        ready.addView(micStatusBadge)
        micButton = secondaryButton("اجازه‌ی میکروفون") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
        ready.addView(micButton)
        overlayStatusBadge = statusBadge("بررسی…", MUTED)
        ready.addView(overlayStatusBadge)
        overlayButton = secondaryButton("اجازه‌ی نمایش روی برنامه‌ها") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        ready.addView(overlayButton)
        a11yStatusBadge = statusBadge("بررسی…", MUTED)
        ready.addView(a11yStatusBadge)
        // Shown before the user enables the service: what it does, and the restricted-settings way out.
        a11yHelp = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.VERTICAL }
        a11yHelp.addView(body(getString(R.string.accessibility_description)))
        a11yHelp.addView(body(
            "اگر گزینه غیرفعال بود: «اطلاعات برنامه» ← ⋮ ← «اجازه به تنظیمات محدودشده».",
        ))
        a11yHelp.addView(secondaryButton("اطلاعات برنامه") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        ready.addView(a11yHelp)
        a11yButton = secondaryButton("روشن کردن دسترس‌پذیری") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        ready.addView(a11yButton)
        col.addView(ready)

        val options = cardView()
        bubbleSwitch = Switch(this@SetupActivity).apply {
            text = "دکمه‌ی شناور"
            stylePrimary()
            isChecked = prefs.bubbleEnabled
            setOnCheckedChangeListener { _, checked ->
                prefs.bubbleEnabled = checked
                FlowBubbleService.sync(this@SetupActivity)
            }
        }
        options.addView(bubbleSwitch)
        options.addView(
            Switch(this@SetupActivity).apply {
                text = "متن زنده حین ضبط"
                stylePrimary()
                isChecked = prefs.liveTextWhileRecording
                setOnCheckedChangeListener { _, checked -> prefs.liveTextWhileRecording = checked }
            },
        )
        options.addView(body("برای نشان دادن متن زنده، صدای ضبط هم‌زمان به سرور میرزا فرستاده می‌شود. ضبط همیشه روی گوشی ذخیره می‌شود."))
        col.addView(options)

        col.addView(buildSupportCard())

        // Everything else stays one tap away.
        advancedHost = LinearLayout(this@SetupActivity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        advancedToggle = secondaryButton("پیشرفته ◂") {
            val open = advancedHost.visibility != View.VISIBLE
            advancedHost.visibility = if (open) View.VISIBLE else View.GONE
            advancedToggle.text = if (open) "پیشرفته ▾" else "پیشرفته ◂"
        }
        col.addView(advancedToggle, LinearLayout.LayoutParams(MATCH, dp(46)).apply { setMargins(0, dp(12), 0, 0) })

        val modes = cardView()
        modes.addView(stepTitle("حالت پاک‌نویس"))
        val modeGroup = RadioGroup(this@SetupActivity).apply {
            orientation = RadioGroup.VERTICAL
            fun radio(label: String, checked: Boolean) = RadioButton(this@SetupActivity).apply {
                id = View.generateViewId()
                text = label
                setTextColor(TEXT)
                buttonTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.primary.main)
                isChecked = checked
            }
            // One control: off inserts the raw transcript, the other two pick the cleanup mode.
            val rbOff = radio("خاموش (متن خام، بدون پاک‌نویس)", !prefs.cleanupEnabled)
            val rbSpeed = radio("سریع", prefs.cleanupEnabled && prefs.cleanupMode == "speed")
            val rbAccuracy = radio("دقیق (گرامر و نیم‌فاصله)", prefs.cleanupEnabled && prefs.cleanupMode != "speed")
            addView(rbOff)
            addView(rbSpeed)
            addView(rbAccuracy)
            setOnCheckedChangeListener { _, checkedId ->
                prefs.cleanupEnabled = checkedId != rbOff.id
                when (checkedId) {
                    rbSpeed.id -> prefs.cleanupMode = "speed"
                    rbAccuracy.id -> prefs.cleanupMode = "accuracy"
                }
            }
        }
        modes.addView(modeGroup)
        advancedHost.addView(modes)

        val ime = cardView()
        ime.addView(stepTitle("کیبورد میرزا (اختیاری)"))
        imeEnableBadge = statusBadge("بررسی…", MUTED)
        ime.addView(imeEnableBadge)
        ime.addView(secondaryButton("تنظیمات کیبورد") {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        })
        imeSelectBadge = statusBadge("", MUTED)
        ime.addView(imeSelectBadge)
        ime.addView(secondaryButton("انتخاب کیبورد میرزا") {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).showInputMethodPicker()
        })
        advancedHost.addView(ime)

        val offline = cardView()
        offline.addView(stepTitle("تبدیل آفلاین"))
        offlineStatus = body("")
        offline.addView(offlineStatus)
        offlineProgress = ProgressBar(this@SetupActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.primary.main)
            visibility = View.GONE
        }
        offline.addView(offlineProgress)
        offlineDownloadButton = primaryButton("📥 دانلود موتور و مدل آفلاین (حدود ۴۲ مگابایت)") { startOfflineDownload() }
        offline.addView(offlineDownloadButton)
        offlineSwitch = Switch(this@SetupActivity).apply {
            text = "حالت آفلاین"
            stylePrimary()
            setPadding(0, dp(10), 0, dp(6))
            setOnCheckedChangeListener { _, checked -> prefs.useOfflineModel = checked }
        }
        offline.addView(offlineSwitch)
        offlineDeleteButton = secondaryButton("حذف موتور و مدل") {
            OfflineSetup.delete(this@SetupActivity)
            prefs.useOfflineModel = false
            renderOfflineCard()
        }
        offline.addView(offlineDeleteButton)
        renderOfflineCard()
        advancedHost.addView(offline)

        // Diagnostic log: for finding out why something did not work on this phone.
        val logCard = cardView()
        logCard.addView(stepTitle("گزارش عیب‌یابی"))
        logCard.addView(body("وقتی روشن باشد، اپ مراحل کارش (انتخاب موتور، دانلود، خطاها) را در یک فایل روی همین گوشی می‌نویسد؛ بدون متن دیکته و بدون صدا. اگر مشکلی دیدید، روشنش کنید، کار را تکرار کنید و فایل را برای ما بفرستید."))
        logCard.addView(Switch(this@SetupActivity).apply {
            text = "ثبت گزارش عیب‌یابی"
            stylePrimary()
            setPadding(0, dp(10), 0, dp(6))
            isChecked = prefs.debugLog
            setOnCheckedChangeListener { _, checked ->
                prefs.debugLog = checked
                AppLog.fileEnabled = checked
                if (checked) AppLog.d("log", "diagnostic log turned on, app ${BuildConfig.VERSION_NAME}")
            }
        })
        logCard.addView(secondaryButton("ارسال فایل گزارش") { shareLog() })
        logCard.addView(secondaryButton("پاک کردن گزارش") { AppLog.clear(); toast("گزارش پاک شد.") })
        advancedHost.addView(logCard)

        advancedHost.addView(TextView(this@SetupActivity).apply {
            text = "میرزا قلم نسخه‌ی ${BuildConfig.VERSION_NAME}"
            applyType(MirzaTokens.Type.caption)
            setTextColor(MUTED)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })
        col.addView(advancedHost)
        addView(col)
    }

    /** Support: a message straight to the team (admin chat on Bale), or Bale / email directly. */
    private fun buildSupportCard() = cardView().apply {
        addView(stepTitle("پشتیبانی"))
        addView(TextView(this@SetupActivity).apply {
            applyType(MirzaTokens.Type.body2)
            setTextColor(MUTED)
            text = "مشکل یا پیشنهادی دارید؟ همین‌جا بنویسید؛ پیام مستقیم به تیم میرزا می‌رسد."
        })
        val message = EditText(this@SetupActivity).apply {
            hint = "پیام شما…"
            styleOutlined()
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            maxLines = 8
            filters = arrayOf(android.text.InputFilter.LengthFilter(2000))
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        addView(message, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(0, dp(8), 0, 0) })
        val contact = EditText(this@SetupActivity).apply {
            hint = "راه تماس با شما (اختیاری: شماره یا آیدی بله)"
            styleOutlined()
            isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(120))
        }
        addView(contact, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(0, dp(8), 0, 0) })
        lateinit var send: Button
        send = primaryButton("ارسال پیام") {
            val text = message.text.toString().trim()
            if (text.isEmpty()) { toast("ابتدا پیام را بنویسید"); return@primaryButton }
            if (!api.auth.isSignedIn) { toast("برای ارسال از اپ وارد حساب شوید، یا از بله پیام دهید"); return@primaryButton }
            send.isEnabled = false
            send.text = "در حال ارسال…"
            val device = "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}"
            io.execute {
                val result = runCatching { api.sendSupport(text, contact.text.toString(), device) }
                main.post {
                    if (isDestroyed) return@post
                    send.isEnabled = true
                    send.text = "ارسال پیام"
                    result.onSuccess {
                        message.setText("")
                        toast("پیام شما رسید؛ به‌زودی پاسخ می‌دهیم")
                    }
                    result.onFailure { toast("ارسال نشد: ${it.message ?: "اتصال برقرار نشد"}. می‌توانید از بله پیام دهید") }
                }
            }
        }
        addView(send, LinearLayout.LayoutParams(MATCH, dp(MirzaTokens.Size.BUTTON_LARGE)).apply { setMargins(0, dp(8), 0, 0) })
        val links = LinearLayout(this@SetupActivity).apply { orientation = LinearLayout.HORIZONTAL }
        links.addView(secondaryButton("پیام در بله") { openLink(SUPPORT_BALE_URL) },
            LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(0, dp(8), dp(4), 0) })
        links.addView(secondaryButton("ایمیل") {
            val body = "\n\n—\nمیرزا قلم ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"
            openLink("mailto:$SUPPORT_EMAIL?subject=${Uri.encode("پشتیبانی میرزا قلم")}&body=${Uri.encode(body)}")
        }, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { setMargins(dp(4), dp(8), 0, 0) })
        addView(links)
    }

    private fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast("برنامه‌ای برای باز کردن این پیوند پیدا نشد")
        }
    }

    private fun renderOfflineCard() {
        val ready = prefs.isOfflineModelDownloaded()
        offlineDownloadButton.visibility = if (ready) View.GONE else View.VISIBLE
        offlineDownloadButton.isEnabled = !offlineDownloading
        offlineSwitch.visibility = if (ready) View.VISIBLE else View.GONE
        offlineDeleteButton.visibility = if (ready) View.VISIBLE else View.GONE
        if (ready) {
            offlineSwitch.setOnCheckedChangeListener(null)
            offlineSwitch.isChecked = prefs.useOfflineModel
            offlineSwitch.setOnCheckedChangeListener { _, checked -> prefs.useOfflineModel = checked }
            offlineStatus.text = "✓ مدل روی گوشی است. با روشن بودن کلید، دیکته بدون اینترنت و روی خود گوشی انجام می‌شود؛ اگر خاموش باشد و اینترنت یا حساب نباشد، خودکار از همین مدل استفاده می‌شود. دقتش از موتور آنلاین کمتر است و متن «پاک‌نویس» نمی‌شود."
            offlineStatus.setTextColor(OK)
        } else if (!offlineDownloading) {
            offlineStatus.text = if (OfflineSetup.isSupported()) "برای تایپ بدون اینترنت، موتور و مدل سبک (حدود ۴۲ مگابایت) فقط وقتی بخواهید دانلود می‌شوند و جزو خود اپ نیستند. سریع است ولی دقتش از موتور آنلاین کمتر است." else "این گوشی از موتور آفلاین پشتیبانی نمی‌کند."
            offlineStatus.setTextColor(MUTED)
        }
    }

    /** Shares the diagnostic log through the system share sheet (Bale, Telegram, email…). */
    private fun shareLog() {
        val file = AppLog.file()
        if (file == null) {
            toast("هنوز گزارشی ثبت نشده. اول کلید را روشن کنید و کار را تکرار کنید.")
            return
        }
        val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.recordings", file)
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, "گزارش میرزا قلم ${BuildConfig.VERSION_NAME}")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "ارسال گزارش"))
    }

    private fun startOfflineDownload() {
        if (offlineDownloading) return
        offlineDownloading = true
        offlineProgress.isIndeterminate = true
        offlineProgress.visibility = View.VISIBLE
        offlineStatus.setTextColor(MUTED)
        offlineStatus.text = "در حال دانلود موتور و مدل آفلاین…"
        renderOfflineCard()
        Thread({
            val error = try {
                // Engine pack first (~9 MB), then the speech model (~33 MB); each is checked against its pinned hash.
                OfflineSetup.download(this, isCancelled = { !offlineDownloading }) { p ->
                    main.post {
                        if (p >= 0f) {
                            offlineProgress.isIndeterminate = false
                            offlineProgress.progress = (p * 100).toInt()
                            offlineStatus.text = "در حال دریافت بسته آفلاین… ${(p * 100).toInt().toPersianDigits()}٪"
                        }
                    }
                }
                null
            } catch (e: Exception) {
                Report.problem("offline_download_failed", e.message ?: e::class.java.simpleName, e)
                e.message ?: "دانلود ناموفق بود"
            }
            main.post {
                if (isDestroyed) return@post
                offlineDownloading = false
                offlineProgress.visibility = View.GONE
                renderOfflineCard()
                if (error != null) {
                    offlineStatus.text = "خطا: $error"
                    offlineStatus.setTextColor(DANGER)
                } else {
                    toast("موتور و مدل آفلاین ذخیره شد.")
                }
            }
        }, "offline-model-download").start()
    }

    override fun onResume() {
        super.onResume()
        if (Appearance.changed(this, appliedDark)) { recreate(); return }
        refresh()
        // Back from the recorder or a file: the lists may have changed.
        if (currentPage == QalamTabs.HOME || currentPage == QalamTabs.FILES) refreshFiles()
    }

    override fun onDestroy() {
        testController?.cancel()
        meeting.cancel()
        // The screen is going away mid-recording: keep what was recorded and transcribe it.
        currentRecording?.let { rec ->
            meetingElapsedMs += if (meetingPhase == MeetingPhase.RECORDING) System.currentTimeMillis() - meetingSegmentStart else 0L
            finalizeRecording(rec, liveDone = false)
        }
        RecordingsHub.removeListener(recordingListener)
        if (SystemAudioHub.listener === systemAudioListener) SystemAudioHub.listener = null
        // A recording on the recorder page may be using the share; only the recorder lets go of it.
        if (RecorderHub.state.phase == RecorderHub.Phase.IDLE) {
            SystemAudioHub.clear()
            MeetingRecordingService.stop(this)
        }
        systemAudioFlow.reset()
        offlineDownloading = false
        io.shutdownNow()
        super.onDestroy()
    }

    /** Offers the new APK; the download opens in the browser and Android installs it over this one. */
    private fun showUpdateDialog(offer: UpdateCheck.Offer) {
        val message = buildString {
            val version = offer.version.map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")
            append("نسخه‌ی $version میرزا قلم آماده است.")
            if (offer.changelog.isNotEmpty()) append("\n\n").append(offer.changelog)
            if (offer.required) append("\n\nاین نسخه برای ادامه‌ی کار لازم است.")
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("به‌روزرسانی میرزا قلم")
            .setMessage(message)
            .setCancelable(!offer.required)
            .setPositiveButton("دریافت") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(offer.url)))
                } catch (e: Exception) {
                    Toast.makeText(this, "مرورگری برای دریافت پیدا نشد", Toast.LENGTH_LONG).show()
                }
                if (offer.required) finish()
            }
            .apply { if (!offer.required) setNegativeButton("بعداً", null) }
            .show()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthIntent(intent)
    }

    private fun handleOAuthIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_START_ONLINE, false) == true) {
            intent.removeExtra(EXTRA_START_ONLINE) // so a rebuild of this screen does not start it again
            main.post { startOnlineMeeting() }
            return
        }
        if (handleSharedAudio(intent)) return
        val data = intent?.data ?: return
        if (data.scheme == "app.getmirza.qalam") {
            handleOAuthCallback(data)
        }
    }

    private fun startOAuthLogin(provider: String? = null) {
        val uri = api.auth.createAuthorizationUri(provider)
        val customTabs = CustomTabsIntent.Builder()
            .setShowTitle(true)
            .build()

        // Prioritize Chrome so users who are already logged in to Mirza in Chrome stay signed in
        val chromePackages = listOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary"
        )
        for (pkg in chromePackages) {
            try {
                packageManager.getPackageInfo(pkg, 0)
                customTabs.intent.setPackage(pkg)
                customTabs.launchUrl(this, uri)
                return
            } catch (_: PackageManager.NameNotFoundException) {
                // Chrome not installed under this package, try next
            } catch (_: Exception) {
                // If package binding fails, fall through
            }
        }

        // Fallback: system default Custom Tabs or regular browser
        try {
            customTabs.launchUrl(this, uri)
        } catch (_: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    private fun handleOAuthCallback(uri: Uri) {
        val returnedState = uri.getQueryParameter("state")
        val code = uri.getQueryParameter("code")
        val error = uri.getQueryParameter("error")
        val errorDesc = uri.getQueryParameter("error_description")

        if (error != null) {
            toast(errorDesc ?: "ورود با خطا مواجه شد: $error")
            refresh()
            return
        }

        val expectedState = prefs.oauthState
        val verifier = prefs.oauthCodeVerifier
        // One-shot: clear pending PKCE state so a callback cannot be replayed.
        prefs.oauthState = ""
        prefs.oauthCodeVerifier = ""

        if (expectedState.isEmpty() || returnedState != expectedState) {
            toast("خطای اعتبارسنجی نشست ورود (state mismatch)")
            refresh()
            return
        }

        if (code.isNullOrEmpty()) {
            toast("کد ورود دریافت نشد")
            refresh()
            return
        }

        loginStatusBadge.text = "در حال تبادل کد و تأیید نشست…"
        loginStatusBadge.applyTone(Tone.WARN)

        io.execute {
            val result = runCatching {
                api.auth.exchangeCode(code, verifier)
                api.ping()
            }
            runOnUiThread {
                result.fold(
                    onSuccess = {
                        toast("ورود با موفقیت انجام شد")
                        refresh()
                    },
                    onFailure = {
                        toast(it.message ?: "خطا در تبادل کد ورود")
                        refresh()
                    },
                )
            }
        }
    }

    private fun initTestController() {
        testController = DictationController(
            ports = object : DictationPorts {
                override fun openSession(listener: RealtimeListener) =
                    DictationEngines.open(this@SetupActivity, prefs, api, listener, MicRecorder.SAMPLE_RATE, detectDeviceLanguageHints(this@SetupActivity))

                override fun startMic(onFrame: (ByteArray, Int) -> Unit, onError: (Throwable) -> Unit): Boolean {
                    val recorder = MicRecorder(onError = onError, onFrame = onFrame)
                    testMic = recorder
                    return recorder.start()
                }

                override fun stopMic() {
                    testMic?.stop()
                    testMic = null
                }

                override fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit) {
                    io.execute { done(runCatching { api.cleanup(raw, taskUid, prefs.cleanupMode).first }) }
                }

                override fun commit(text: String) {
                    val existing = testResultEdit.text.toString()
                    val next = if (existing.isEmpty() || existing.endsWith(" ") || existing.endsWith("\n")) {
                        existing + text
                    } else {
                        "$existing $text"
                    }
                    testResultEdit.setText(next)
                    testResultEdit.setSelection(testResultEdit.text.length)
                }

                override fun post(block: () -> Unit) {
                    main.post(block)
                }

                override fun postDelayed(delayMs: Long, block: () -> Unit) {
                    main.postDelayed(block, delayMs)
                }

                override fun transcribeAsync(audio: ByteArray, done: (Result<String>) -> Unit) {
                    io.execute { done(runCatching { api.transcribeBatch(audio) }) }
                }
            },
            cleanupEnabled = { prefs.cleanupEnabled && !DictationEngines.lastWasOffline },
            onState = ::renderTestState,
        )
    }

    private fun startTestDictation() {
        if (!api.auth.isSignedIn) {
            toast("ابتدا در تب تنظیمات وارد حساب میرزا شوید")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        testController?.press()
    }

    private fun renderTestState(state: DictationState) {
        val status = studioStatus(state)
        testStatusText.text = status.label
        testStatusText.applyTone(status.tone)
        testMicButton.background = UiStyle.filledBg(
            this,
            if (status.recording) MirzaTokens.primary.dark else MirzaTokens.primary.main,
            if (status.recording) MirzaTokens.primary.darker else MirzaTokens.primary.dark,
        )
        testMicButton.text = studioButtonLabel(status.recording)
    }

    private fun refresh() {
        val signedIn = api.auth.isSignedIn
        val userName = prefs.userDisplayName

        // Refresh wallet
        io.execute {
            if (signedIn) {
                try {
                    val w = api.getWallet()
                    val coins = w.optInt("coins", 0)
                    val leftover = w.optDouble("leftover_coins", 0.0)
                    val headroom = w.optDouble("headroom_coins", 0.0)
                    val debt = w.optDouble("debt_coins", 0.0)
                    val mins = w.optInt("minutes_remaining", 0)
                    runOnUiThread {
                        if (!isDestroyed && ::walletInfo.isInitialized) {
                            val hours = mins / 60
                            val hrText = if (hours > 0) "$hours ساعت و ${mins % 60} دقیقه" else "$mins دقیقه"
                            val debtText = if (debt > 0) "\nمصرف پرداخت‌نشده: $debt سکه" else ""
                            walletInfo.text = "🪙 $coins سکه (حدود $hrText)$debtText"
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread {
                        if (!isDestroyed && ::walletInfo.isInitialized) {
                            walletInfo.text = "اعتبار دریافت نشد."
                        }
                    }
                }
            } else {
                runOnUiThread {
                    if (!isDestroyed && ::walletInfo.isInitialized) {
                        walletInfo.text = ""
                    }
                }
            }
        }
        if (signedIn) {
            val label = if (userName.isNotEmpty()) "✓ وارد شده · $userName" else "✓ وارد شده"
            loginStatusBadge.text = label
            loginStatusBadge.applyTone(Tone.OK)
            loginButton.text = "خروج"
            loginButton.background = UiStyle.outlinedBg(this)
            socialHost.visibility = View.GONE
        } else {
            socialHost.visibility = View.VISIBLE
            loginStatusBadge.text = "وارد نشده‌اید"
            loginStatusBadge.applyTone(Tone.WARN)
            loginButton.text = "ورود به حساب میرزا"
            loginButton.background = UiStyle.filledBg(this)
        }

        val micOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (micOk) {
            micStatusBadge.text = "✓ میکروفون"
            micStatusBadge.applyTone(Tone.OK)
            micButton.visibility = View.GONE
        } else {
            micStatusBadge.text = "میکروفون: اجازه داده نشده"
            micStatusBadge.applyTone(Tone.WARN)
            micButton.visibility = View.VISIBLE
        }

        val overlayOk = Settings.canDrawOverlays(this)
        if (overlayOk) {
            overlayStatusBadge.text = "✓ نمایش روی برنامه‌ها"
            overlayStatusBadge.applyTone(Tone.OK)
            overlayButton.visibility = View.GONE
        } else {
            overlayStatusBadge.text = "نمایش روی برنامه‌ها: خاموش"
            overlayStatusBadge.applyTone(Tone.WARN)
            overlayButton.visibility = View.VISIBLE
        }

        val a11yRunning = FlowAccessibilityService.instance != null
        when {
            a11yRunning -> {
                a11yStatusBadge.text = "✓ دسترس‌پذیری"
                a11yStatusBadge.applyTone(Tone.OK)
            }
            FlowAccessibilityService.isEnabled(this) -> {
                a11yStatusBadge.text = "دسترس‌پذیری: چند لحظه صبر کنید"
                a11yStatusBadge.applyTone(Tone.WARN)
            }
            else -> {
                a11yStatusBadge.text = "دسترس‌پذیری: خاموش"
                a11yStatusBadge.applyTone(Tone.WARN)
            }
        }
        a11yButton.visibility = if (a11yRunning) View.GONE else View.VISIBLE
        a11yHelp.visibility = a11yButton.visibility
        bubbleSwitch.isChecked = prefs.bubbleEnabled
        FlowBubbleService.sync(this)

        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        val imeEnabled = imm.enabledInputMethodList.any { it.packageName == packageName }
        val currentIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            .orEmpty().startsWith("$packageName/")

        if (imeEnabled) {
            imeEnableBadge.text = "✓ کیبورد روشن است"
            imeEnableBadge.applyTone(Tone.OK)
        } else {
            imeEnableBadge.text = "کیبورد هنوز روشن نشده"
            imeEnableBadge.applyTone(Tone.MUTED)
        }

        if (currentIme) {
            imeSelectBadge.text = "✓ کیبورد انتخاب شده"
            imeSelectBadge.applyTone(Tone.OK)
        } else if (imeEnabled) {
            imeSelectBadge.text = "برای تایپ، آن را انتخاب کنید"
            imeSelectBadge.applyTone(Tone.WARN)
        } else {
            imeSelectBadge.text = ""
            imeSelectBadge.applyTone(Tone.MUTED)
        }
        renderOnboarding()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Any microphone result (call-recording button, settings, onboarding) continues a pending
        // call-recording flow: on grant it asks for MediaProjection consent without another tap.
        val micIndex = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
        if (micIndex >= 0) {
            val granted = grantResults.getOrNull(micIndex) == PackageManager.PERMISSION_GRANTED
            performSystemAudioAction(systemAudioFlow.onMicResult(granted))
        }
        refresh()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
    private fun titleText(text: String) = TextView(this).apply {
        this.text = text
        applyType(MirzaTokens.Type.h4)
        setTextColor(TEXT)
    }

    private fun stepTitle(text: String) = TextView(this).apply {
        this.text = text
        applyType(MirzaTokens.Type.h6)
        setTextColor(TEXT)
        setPadding(0, 0, 0, dp(8))
    }

    private fun body(text: String) = TextView(this).apply {
        this.text = text
        applyType(MirzaTokens.Type.body2)
        setTextColor(MUTED)
        setPadding(0, 0, 0, dp(8))
    }

    /** Web `Label` (soft). Tone is applied later through [applyTone]; the [color] parameter is kept for callers. */
    @Suppress("UNUSED_PARAMETER")
    private fun statusBadge(text: String, color: Int) = TextView(this).apply {
        this.text = text
        applyTone(Tone.MUTED)
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { setMargins(0, 0, 0, dp(8)) }
    }

    /** Web Card: paper surface, radius 16, no border; a small elevation stands in for the card shadow. */
    private fun cardView() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, dp(MirzaTokens.Radius.CARD))
        elevation = dp(MirzaTokens.CARD_ELEVATION_DP).toFloat()
        val pad = dp(MirzaTokens.Size.CARD_PADDING)
        setPadding(pad, pad, pad, pad)
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(0, dp(16), 0, 0) }
    }

    /** Web `contained primary`, size large (48 dp). */
    private fun primaryButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        applyType(MirzaTokens.Type.button)
        setTextColor(android.content.res.ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(MirzaTokens.alpha(MirzaTokens.grey500, MirzaTokens.DISABLED_TEXT), Color.WHITE),
        ))
        background = UiStyle.filledBg(this@SetupActivity)
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(MirzaTokens.Size.BUTTON_LARGE))
        setOnClickListener { onClick() }
    }

    /** Web `outlined inherit`, size large (48 dp). */
    private fun secondaryButton(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        applyType(MirzaTokens.Type.button)
        setTextColor(TEXT)
        background = UiStyle.outlinedBg(this@SetupActivity)
        stateListAnimator = null
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(MirzaTokens.Size.BUTTON_LARGE)).apply { setMargins(0, dp(8), 0, 0) }
        setOnClickListener { onClick() }
    }

    /** Web `FormSocials`: outlined inherit button, brand icon (22 dp) at the start, then the label. */
    private fun socialButton(text: String, iconRes: Int, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        contentDescription = text
        isClickable = true
        isFocusable = true
        background = UiStyle.outlinedBg(this@SetupActivity)
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(MirzaTokens.Size.BUTTON_LARGE)).apply { setMargins(0, dp(8), 0, 0) }
        addView(ImageView(this@SetupActivity).apply {
            setImageResource(iconRes)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(12) })
        addView(TextView(this@SetupActivity).apply {
            this.text = text
            applyType(MirzaTokens.Type.button)
            setTextColor(TEXT)
        })
        setOnClickListener { onClick() }
    }

    private fun rounded(color: Int, radiusPx: Int, strokeColor: Int = 0, strokeWidthPx: Int = 0) =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusPx.toFloat()
            if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
        }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        /** Set by the bubble's "ضبط جلسه" button: open straight at the online-meeting steps. */
        const val EXTRA_START_ONLINE = "start_online_meeting"
        private const val REQ_MIC = 1
        private const val REQ_CALL_MIC = 102
        private const val REQ_MEDIA_PROJECTION = 101
        private const val REQ_PICK_AUDIO = 2
        private const val REQ_NOTIF = 3
        private const val REQ_SAVE_FILE = 4
        private const val MAX_LISTED_RECORDINGS = 30
        private const val SUPPORT_BALE_URL = "https://ble.ir/mirzabenevis_bot"
        private const val SUPPORT_EMAIL = "support@getmirza.ir"
        private const val HOLD_MS = 400L
        private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

        // Mirza web dashboard tokens (dark mode); text-level status colours use the *.light shades.
        private val BG get() = MirzaTokens.background
        private val CARD get() = MirzaTokens.paper
        private val BORDER get() = MirzaTokens.inputOutlined
        private val TEXT get() = MirzaTokens.textPrimary
        private val MUTED get() = MirzaTokens.textSecondary
        private val ACCENT_START get() = MirzaTokens.primary.main
        private val ACCENT_END get() = MirzaTokens.Accent.primary
        private val OK get() = MirzaTokens.Accent.success
        private val WARN get() = MirzaTokens.Accent.warning
        private val DANGER get() = MirzaTokens.Accent.error
    }
}
