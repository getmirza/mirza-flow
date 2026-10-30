package app.getmirza.qalam

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.view.Window
import android.view.WindowManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.UiStyle.styleOutlined
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.sqrt

/**
 * The recorder page, in three states of one screen: ready (the recordings and one big button), recording
 * (the timer, a live draft of the words, and four buttons: pause, mark, end, note) and just saved (a sheet with what to do next).
 * The recording itself lives in [RecorderService], so closing or leaving this screen never stops it.
 */
class RecorderActivity : Activity() {
    private var appliedDark = true
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val thumbs = Executors.newSingleThreadExecutor()
    private lateinit var library: RecordingLibrary
    private lateinit var reviewStore: ReviewStore
    private val texts by lazy { LibraryTranscriber.get(this) }
    private val prefs by lazy { getSharedPreferences("recorder_ui", MODE_PRIVATE) }
    private val landscape get() = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private var insetTop = 0
    private var insetBottom = 0

    // ready state
    private lateinit var listPage: LinearLayout
    private lateinit var storageChip: TextView
    private lateinit var listBanner: TextView
    private lateinit var listHost: LinearLayout
    private lateinit var undoBar: LinearLayout
    private lateinit var undoText: TextView
    private lateinit var listDock: LinearLayout
    private lateinit var idleRow: FrameLayout
    private lateinit var idleCaption: TextView
    private lateinit var miniBar: LinearLayout
    private lateinit var miniText: TextView

    // recording state
    private lateinit var recordPage: LinearLayout
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var clock: TextView
    private lateinit var clockSub: TextView
    private lateinit var recordBanner: TextView
    private lateinit var sourcesCard: LinearLayout
    private lateinit var systemMeter: MeterBar
    private lateinit var micMeter: MeterBar
    private lateinit var sourceNote: TextView
    /** Set by the Home screen for an online meeting; used once, when the recording starts. */
    private var onlineRequested = false
    private lateinit var overview: OverviewView
    private lateinit var liveScroll: ScrollView
    private lateinit var liveText: TextView
    private lateinit var liveNote: TextView
    private var shownLiveText = ""
    private lateinit var marksScroll: ScrollView
    private lateinit var marksHost: LinearLayout
    private lateinit var controlsDock: LinearLayout
    private lateinit var flagCtl: Ctl
    private lateinit var pauseCtl: Ctl
    private lateinit var noteCtl: Ctl

    // saved sheet
    private lateinit var sheetLayer: FrameLayout
    private lateinit var sheetHost: LinearLayout

    private var items: List<LibraryItem> = emptyList()
    private var markCounts: Map<Long, Int> = emptyMap()
    /** Keyed by id and size, so an edited recording is measured again. */
    private val durations = ConcurrentHashMap<String, Long>()
    private fun LibraryItem.durationKey() = "$id:$sizeBytes"
    private val thumbViews = HashMap<Long, MiniWaveView>()
    private var lastPhase = RecorderHub.Phase.IDLE
    private var minimized = false

    // the recording in progress
    private var liveItemId = 0L
    private var liveReview = Review()
    private val overviewViewport = Viewport(0)
    private var peaksSnapshot: Peaks? = null
    private var lastSnapshotAt = 0L
    private var noteFile: File? = null
    private var noteActive = false
    /** Where the recording was when the note button went down; a written note belongs to that moment. */
    private var noteTapAtMs = 0L
    /** Fires when the note button is held long enough: from then on it records a voice note. */
    private val holdForVoiceNote = Runnable { beginNote(noteCtl.circle) }

    private val listener: (RecorderHub.State) -> Unit = { s -> main.post { render(s) } }
    private val textListener: () -> Unit = { main.post { refreshList() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        library = RecordingLibrary(this)
        reviewStore = ReviewStore(File(filesDir, "review"))
        io.execute { runCatching { RecordingEditor(this, library).recover() } }
        if (Build.VERSION.SDK_INT >= 33) backCallback?.let { onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, it) }
        window.statusBarColor = BG
        window.navigationBarColor = DOCK
        setContentView(buildUi())
        RecorderHub.addListener(listener)
        texts.addListener(textListener)
        io.execute { runCatching { texts.resumePending() } }
        onlineRequested = savedInstanceState == null && intent.getBooleanExtra(EXTRA_ONLINE, false)
        lastPhase = RecorderHub.state.phase
        render(RecorderHub.state)
        refreshList()
        // Opened from the red button on Home: start at once. Only on a fresh open (not after a
        // rotation, which would otherwise press "pause" on the recording that is now running).
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_START_NOW, false) &&
            RecorderHub.state.phase == RecorderHub.Phase.IDLE
        ) {
            onRecordTapped()
        }
    }

    override fun onResume() {
        super.onResume()
        if (Appearance.changed(this, appliedDark)) { recreate(); return }
        render(RecorderHub.state)
        refreshList()
        updateStorage()
    }

    /** An online meeting was asked for but the recording never started: let go of the screen share. */
    private fun releaseOnlineShare() {
        if (!onlineRequested) return
        onlineRequested = false
        SystemAudioHub.clear()
        MeetingRecordingService.stop(this)
    }

    override fun onDestroy() {
        if (isFinishing && RecorderHub.state.phase == RecorderHub.Phase.IDLE) releaseOnlineShare()
        if (noteActive) runCatching { RecorderHub.session?.stopNote() }
        RecorderHub.removeListener(listener)
        texts.removeListener(textListener)
        main.removeCallbacksAndMessages(null)
        io.shutdown()
        thumbs.shutdownNow()
        super.onDestroy()
    }

    /** Back closes the sheet, then hides a running recording (it keeps recording), then leaves the screen. */
    private fun handleBack(): Boolean = when {
        sheetLayer.visibility == View.VISIBLE -> { sheetLayer.visibility = View.GONE; true }
        RecorderHub.state.phase != RecorderHub.Phase.IDLE && !minimized -> { minimized = true; render(RecorderHub.state); true }
        else -> false
    }

    // Android 13+ delivers back through a callback; older versions still call onBackPressed.
    private val backCallback by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT >= 33) android.window.OnBackInvokedCallback { if (!handleBack()) finish() } else null
    }

    @Suppress("GestureBackNavigation", "DEPRECATION")
    override fun onBackPressed() {
        if (!handleBack()) super.onBackPressed()
    }

    // ---- Building the screen ---------------------------------------------------------------

    private fun buildUi(): View {
        val root = FrameLayout(this).apply {
            setBackgroundColor(BG)
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    insetTop = bars.top; insetBottom = bars.bottom
                } else {
                    @Suppress("DEPRECATION") run { insetTop = insets.systemWindowInsetTop; insetBottom = insets.systemWindowInsetBottom }
                }
                applyInsets()
                insets
            }
        }
        buildListPage()
        buildRecordPage()
        buildSheet()
        root.addView(listPage, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(recordPage, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(sheetLayer, FrameLayout.LayoutParams(MATCH, MATCH))
        applyInsets()
        return root
    }

    private fun applyInsets() {
        listPage.setPadding(0, insetTop, 0, 0)
        recordPage.setPadding(0, insetTop, 0, 0)
        listDock.setPadding(dp(16), dp(12), dp(16), dp(14) + insetBottom)
        controlsDock.setPadding(dp(16), dp(12), dp(16), dp(14) + insetBottom)
        sheetHost.setPadding(dp(16), dp(16), dp(16), dp(18) + insetBottom)
    }

    private fun buildListPage() {
        listPage = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(4))
        }
        bar.addView(label("ضبط", MirzaTokens.Type.h4, TEXT), LinearLayout.LayoutParams(0, WRAP, 1f))
        storageChip = chip("", CARD, MUTED)
        bar.addView(storageChip)
        listPage.addView(bar)

        listBanner = label("", MirzaTokens.Type.body2, MirzaTokens.Accent.warning).apply {
            visibility = View.GONE
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.warning.main, 0.16f), dp(12))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        listPage.addView(listBanner, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(12), dp(8), dp(12), 0) })

        listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(12)) }
        listPage.addView(ScrollView(this).apply { addView(listHost) }, LinearLayout.LayoutParams(MATCH, 0, 1f))

        undoText = label("", MirzaTokens.Type.body2, TEXT)
        undoBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = UiStyle.rect(if (MirzaTokens.dark) MirzaTokens.grey700 else MirzaTokens.grey200, dp(14))
            setPadding(dp(14), dp(10), dp(8), dp(10))
        }
        undoBar.addView(undoText, LinearLayout.LayoutParams(0, WRAP, 1f))
        listPage.addView(undoBar, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(12), 0, dp(12), dp(8)) })

        listDock = dockBox()
        idleRow = FrameLayout(this)
        idleRow.addView(chip("میکروفون گوشی", CARD, MUTED), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        val rec = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(RED); setStroke(dp(4), RED_DARK) }
            isClickable = true
            contentDescription = "شروع ضبط"
            setOnClickListener { onRecordTapped() }
            addView(IconView(this@RecorderActivity, Icon.MIC, Color.WHITE).apply { isClickable = false }, FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER))
        }
        idleRow.addView(rec, FrameLayout.LayoutParams(dp(76), dp(76), Gravity.CENTER))
        listDock.addView(idleRow, LinearLayout.LayoutParams(MATCH, WRAP))
        idleCaption = label("برای شروع ضبط لمس کنید", MirzaTokens.Type.caption, MUTED).apply { gravity = Gravity.CENTER }
        listDock.addView(idleCaption, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })

        miniText = label("", MirzaTokens.Type.subtitle2, TEXT)
        miniBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = UiStyle.rect(MirzaTokens.alpha(RED, 0.18f), dp(16), RED_DARK, dp(1))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { minimized = false; render(RecorderHub.state) }
        }
        miniBar.addView(dot(RED), LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(10) })
        miniBar.addView(miniText, LinearLayout.LayoutParams(0, WRAP, 1f))
        miniBar.addView(label("بازگشت به ضبط", MirzaTokens.Type.caption, MirzaTokens.Accent.error))
        listDock.addView(miniBar, LinearLayout.LayoutParams(MATCH, WRAP))
        listPage.addView(listDock, LinearLayout.LayoutParams(MATCH, WRAP))
    }

    private fun buildRecordPage() {
        recordPage = LinearLayout(this).apply {
            orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            visibility = View.GONE
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), 0)
        }
        top.addView(IconView(this, Icon.CHEVRON_DOWN, MUTED).apply {
            contentDescription = "کوچک کردن؛ ضبط ادامه دارد"
            setOnClickListener { minimized = true; render(RecorderHub.state) }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        val status = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        statusDot = dot(RED)
        status.addView(statusDot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(6) })
        statusText = label("در حال ضبط", MirzaTokens.Type.body2, MirzaTokens.Accent.error)
        status.addView(statusText)
        top.addView(status, LinearLayout.LayoutParams(0, WRAP, 1f))
        top.addView(chip("روی گوشی ذخیره می‌شود", MirzaTokens.alpha(MirzaTokens.success.main, 0.2f), MirzaTokens.Accent.success))

        clock = TextView(this).apply {
            textSize = if (landscape) 40f else 48f
            typeface = Typeface.MONOSPACE
            setTextColor(TEXT)
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            text = formatClock(0)
        }
        clockSub = label("", MirzaTokens.Type.caption, MUTED).apply { gravity = Gravity.CENTER }
        recordBanner = label("", MirzaTokens.Type.body2, MirzaTokens.Accent.warning).apply {
            visibility = View.GONE
            gravity = Gravity.CENTER
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.warning.main, 0.16f), dp(12))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }

        // Online meeting: one meter per source, so it is clear that both voices are being heard.
        systemMeter = MeterBar(this)
        micMeter = MeterBar(this).apply { tint = MirzaTokens.Accent.success }
        sourceNote = label("", MirzaTokens.Type.body2, MirzaTokens.Accent.warning).apply {
            visibility = View.GONE
            background = UiStyle.rect(MirzaTokens.alpha(MirzaTokens.warning.main, 0.16f), dp(12))
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        sourcesCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = UiStyle.rect(CARD, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(12), dp(12), dp(12), dp(12))
            fun row(name: String, meter: MeterBar) = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(label(name, MirzaTokens.Type.caption, MUTED), LinearLayout.LayoutParams(dp(84), WRAP))
                addView(meter, LinearLayout.LayoutParams(0, dp(6), 1f))
            }
            addView(row("صدای جلسه", systemMeter))
            addView(row("میکروفون", micMeter), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            addView(sourceNote, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
        }

        // The small whole-session wave under the timer, with a tick where each mark was set.
        overview = OverviewView(this).apply { viewport = overviewViewport }

        // The draft of what is being said. Only the end of it, scrolled to the newest words.
        liveText = label("", MirzaTokens.Type.body1, TEXT).apply {
            setLineSpacing(0f, 1.3f)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
        }
        liveNote = label("", MirzaTokens.Type.caption, MUTED).apply { visibility = View.GONE }
        liveScroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(liveText, LinearLayout.LayoutParams(MATCH, WRAP))
                    addView(liveNote, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
                },
            )
        }
        val liveCard = FrameLayout(this).apply {
            background = UiStyle.rect(CARD, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(liveScroll, FrameLayout.LayoutParams(MATCH, MATCH))
        }

        // Marks and notes of this recording, newest first. Hidden until there is one.
        marksHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        marksScroll = ScrollView(this).apply { addView(marksHost); visibility = View.GONE }

        // Right to left: pause, mark, end, note.
        pauseCtl = control(Icon.PAUSE, "مکث", 56, CARD, TEXT) { onRecordTapped() }
        flagCtl = control(Icon.FLAG, "نشانه", 56, CARD, MirzaTokens.Accent.warning) { addMark() }
        val end = endControl()
        noteCtl = control(Icon.PLUS, "یادداشت", 56, CARD, TEXT) {}
        // A tap opens the text note; holding the button records a voice note for as long as it is held.
        noteCtl.circle.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.parent.requestDisallowInterceptTouchEvent(true)
                    noteTapAtMs = RecorderHub.state.elapsedMs
                    main.postDelayed(holdForVoiceNote, HOLD_FOR_VOICE_MS)
                    true
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(holdForVoiceNote)
                    if (noteActive) endNote() else openNoteSheet(noteTapAtMs)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(holdForVoiceNote)
                    endNote()
                    true
                }
                else -> true
            }
        }
        val ctlRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        listOf(pauseCtl.root, flagCtl.root, end, noteCtl.root).forEach { ctlRow.addView(it, LinearLayout.LayoutParams(0, WRAP, 1f)) }
        controlsDock = dockBox()
        controlsDock.setPadding(dp(8), dp(16), dp(8), dp(20))
        controlsDock.addView(ctlRow, LinearLayout.LayoutParams(MATCH, WRAP))

        if (landscape) {
            val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            left.addView(top)
            left.addView(clock, LinearLayout.LayoutParams(MATCH, WRAP))
            left.addView(clockSub, LinearLayout.LayoutParams(MATCH, WRAP))
            left.addView(recordBanner, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(12), dp(6), dp(12), 0) })
            left.addView(sourcesCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(12), dp(8), dp(12), 0) })
            left.addView(overview, LinearLayout.LayoutParams(MATCH, dp(24)).apply { setMargins(dp(12), dp(8), dp(12), 0) })
            left.addView(liveCard, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { setMargins(dp(12), dp(8), dp(12), dp(12)) })
            val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            right.addView(marksScroll, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { setMargins(dp(12), dp(12), dp(12), 0) })
            right.addView(controlsDock, LinearLayout.LayoutParams(MATCH, WRAP))
            recordPage.addView(left, LinearLayout.LayoutParams(0, MATCH, 3f))
            recordPage.addView(right, LinearLayout.LayoutParams(0, MATCH, 2f))
        } else {
            recordPage.addView(top)
            recordPage.addView(clock, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            recordPage.addView(clockSub, LinearLayout.LayoutParams(MATCH, WRAP))
            recordPage.addView(recordBanner, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(12), dp(6), dp(12), 0) })
            recordPage.addView(sourcesCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(12), dp(8), dp(12), 0) })
            recordPage.addView(overview, LinearLayout.LayoutParams(MATCH, dp(24)).apply { setMargins(dp(12), dp(8), dp(12), 0) })
            recordPage.addView(liveCard, LinearLayout.LayoutParams(MATCH, 0, 1f).apply { setMargins(dp(12), dp(8), dp(12), 0) })
            recordPage.addView(marksScroll, LinearLayout.LayoutParams(MATCH, dp(MARKS_HEIGHT_DP)).apply { setMargins(dp(12), dp(8), dp(12), 0) })
            recordPage.addView(controlsDock, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    /** The big red "end" button: a white rounded square on a red circle, with its caption. */
    private fun endControl(): View {
        val circle = FrameLayout(this).apply {
            background = ovalBg(MirzaTokens.error.main)
            isClickable = true
            contentDescription = "پایان و ذخیره"
            setOnClickListener { RecorderService.stop(this@RecorderActivity) }
            addView(
                View(context).apply { background = UiStyle.rect(Color.WHITE, dp(4)) },
                FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER),
            )
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(circle, LinearLayout.LayoutParams(dp(72), dp(72)))
            addView(label("پایان", MirzaTokens.Type.caption, MUTED).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        }
    }

    /** What the page shows of the draft; called on every state change, redraws only what changed. */
    private fun renderLive(s: RecorderHub.State) {
        val draft = s.liveText
        val shown = when {
            draft.isNotEmpty() -> draft
            s.liveNote == null -> "متن زنده با اولین کلمه‌ها اینجا می‌آید…"
            else -> ""
        }
        if (shown != shownLiveText) {
            shownLiveText = shown
            liveText.text = shown
            liveText.setTextColor(if (draft.isEmpty()) MUTED else TEXT)
            liveScroll.post { liveScroll.fullScroll(View.FOCUS_DOWN) }
        }
        val note = s.liveNote ?: if (draft.isNotEmpty()) "پیش‌نویس زنده · متن نهایی با گوینده‌ها بعد از پایان می‌آید" else ""
        if (note != liveNote.text.toString()) {
            liveNote.text = note
            liveNote.visibility = if (note.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    private fun buildSheet() {
        sheetLayer = FrameLayout(this).apply { visibility = View.GONE }
        sheetLayer.addView(View(this).apply {
            setBackgroundColor(Color.argb(150, 2, 6, 23))
            setOnClickListener { sheetLayer.visibility = View.GONE }
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        sheetHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = topRounded(MirzaTokens.paper)
            isClickable = true
        }
        sheetLayer.addView(sheetHost, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
    }

    // ---- Rendering --------------------------------------------------------------------------

    private fun render(s: RecorderHub.State) {
        val active = s.phase != RecorderHub.Phase.IDLE
        val recording = s.phase == RecorderHub.Phase.RECORDING
        if (!active) minimized = false
        val showRecord = active && !minimized
        recordPage.visibility = if (showRecord) View.VISIBLE else View.GONE
        listPage.visibility = if (showRecord) View.GONE else View.VISIBLE
        window.navigationBarColor = DOCK

        val id = s.item?.id ?: 0L
        if (active && id != liveItemId) {
            liveItemId = id
            liveReview = reviewStore.load(id)
            peaksSnapshot = null
            renderMarks()
        }

        // ready page
        idleRow.visibility = if (active) View.GONE else View.VISIBLE
        idleCaption.visibility = if (active) View.GONE else View.VISIBLE
        miniBar.visibility = if (active) View.VISIBLE else View.GONE
        miniText.text = (if (recording) "در حال ضبط · " else "مکث · ") + formatClock(s.elapsedMs)
        setBanner(listBanner, if (active) null else s.notice)

        // recording page
        clock.text = formatClock(s.elapsedMs)
        clockSub.text = isolateDigits("حدود ${formatFileSize(s.elapsedMs / 1000 * BYTES_PER_SECOND)} · ${hoursLeftText()}")
        statusText.text = if (recording) "در حال ضبط" else "مکث"
        statusText.setTextColor(if (recording) MirzaTokens.Accent.error else MirzaTokens.Accent.warning)
        statusDot.background = ovalBg(if (recording) RED else MirzaTokens.Accent.warning)
        pauseCtl.icon.set(if (recording) Icon.PAUSE else Icon.PLAY)
        pauseCtl.caption.text = if (recording) "مکث" else "ادامه"
        val canMark = s.edit == null
        flagCtl.root.visibility = if (canMark) View.VISIBLE else View.INVISIBLE
        noteCtl.root.visibility = if (canMark) View.VISIBLE else View.INVISIBLE
        // A written note is possible while paused too; only the voice note needs the microphone running.
        if (!recording && noteActive) endNote()
        setBanner(recordBanner, if (active) s.notice ?: s.edit?.let { "این ضبط به ضبط قبلی اضافه می‌شود" } else null)
        sourcesCard.visibility = if (s.online && active) View.VISIBLE else View.GONE
        systemMeter.level = s.systemMeter
        systemMeter.dimmed = s.systemNote != null
        micMeter.level = s.micMeter
        sourceNote.text = s.systemNote.orEmpty()
        sourceNote.visibility = if (s.systemNote == null) View.GONE else View.VISIBLE
        if (showRecord) updateLive(s)

        if (lastPhase != RecorderHub.Phase.IDLE && !active) {
            refreshList()
            val saved = s.lastSaved
            if (liveItemId != 0L && saved?.id != liveItemId) {
                val gone = liveItemId
                io.execute { if (library.get(gone) == null) reviewStore.forget(gone) }
            }
            liveItemId = 0L
        }
        lastPhase = s.phase
        if (!active) maybeShowSaved(s)
    }

    private fun setBanner(view: TextView, text: String?) {
        view.visibility = if (text.isNullOrBlank()) View.GONE else View.VISIBLE
        if (!text.isNullOrBlank()) view.text = text
    }

    /** The strip under the timer holds the whole session; the last 40 seconds are lit. Then the draft of the words. */
    private fun updateLive(s: RecorderHub.State) {
        val now = SystemClock.uptimeMillis()
        if (peaksSnapshot == null || now - lastSnapshotAt >= 250) {
            peaksSnapshot = RecorderHub.live.snapshot()
            lastSnapshotAt = now
            overview.peaks = peaksSnapshot
        }
        renderLive(s)
        val span = LIVE_SPAN_MS
        val whole = maxOf(1L, s.elapsedMs)
        overviewViewport.setDuration(whole)
        overviewViewport.restore(maxOf(0L, s.elapsedMs - span), span)
        overview.playheadMs = s.elapsedMs
        overview.markTimes = liveReview.marks.map { it.atMs }
    }

    private fun renderMarks() {
        marksHost.removeAllViews()
        val rows = liveReview.marks.map { it.atMs to markRow(it) } + liveReview.notes.map { it.atMs to noteRow(it) }
        marksScroll.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        rows.sortedByDescending { it.first }.forEach { marksHost.addView(it.second) }
    }

    private fun markRow(m: Mark): View = infoRow(formatClock(m.atMs), MirzaTokens.Accent.warning, m.note.ifBlank { "نشانه" }) { editMark(m) }
    private fun noteRow(n: VoiceNote): View = infoRow(formatClock(n.atMs), MirzaTokens.Accent.info, "یادداشت صوتی · ${formatClock(n.durationMs)}") {}

    private fun infoRow(time: String, color: Int, text: String, onClick: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = UiStyle.rect(CARD, dp(10))
        setPadding(dp(10), dp(8), dp(10), dp(8))
        setOnClickListener { onClick() }
        addView(TextView(context).apply {
            this.text = time; textSize = 12f; typeface = Typeface.MONOSPACE; setTextColor(color)
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(10) })
        addView(label(isolateDigits(text), MirzaTokens.Type.body2, TEXT), LinearLayout.LayoutParams(0, WRAP, 1f))
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(6) }
    }

    // ---- Recording actions -----------------------------------------------------------------

    private fun onRecordTapped() {
        when (RecorderHub.state.phase) {
            RecorderHub.Phase.RECORDING -> RecorderService.pause(this)
            RecorderHub.Phase.PAUSED -> RecorderService.resume(this)
            RecorderHub.Phase.IDLE -> {
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
                    return
                }
                minimized = false
                RecorderService.start(this, online = onlineRequested)
                // Back to the meeting app that was just chosen to share; the recording goes on from the notification.
                if (onlineRequested) main.postDelayed({ moveTaskToBack(true) }, 800)
                onlineRequested = false
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) onRecordTapped()
        else {
            toast("برای ضبط، دسترسی به میکروفون لازم است")
            releaseOnlineShare()
        }
    }

    private fun addMark() {
        val s = RecorderHub.state
        if (s.phase == RecorderHub.Phase.IDLE || s.edit != null || liveItemId == 0L) return
        addMarkAt(s.elapsedMs, "")
        flagCtl.root.performHapticFeedback(HapticFeedbackConstants.CONFIRM.takeIf { Build.VERSION.SDK_INT >= 30 } ?: HapticFeedbackConstants.VIRTUAL_KEY)
    }

    private fun editMark(m: Mark) {
        val input = EditText(this).apply { styleOutlined(); setText(m.note); hint = "یادداشت (اختیاری)"; setSingleLine(false); minLines = 2 }
        AlertDialog.Builder(this)
            .setTitle("نشانه در " + isolateDigits(formatClock(m.atMs)))
            .setView(LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input, ViewGroup.LayoutParams(MATCH, WRAP)) })
            .setPositiveButton("ذخیره") { _, _ -> liveReview = liveReview.editMark(m.id, input.text.toString().trim()); afterMarksChanged() }
            .setNeutralButton("حذف") { _, _ -> liveReview = liveReview.removeMark(m.id); afterMarksChanged() }
            .setNegativeButton("بستن", null)
            .show()
    }

    /** Puts a mark (with a note, or without) on the moment [atMs] of the running recording. */
    private fun addMarkAt(atMs: Long, note: String) {
        if (liveItemId == 0L) return
        liveReview = liveReview.addMark(atMs, note)
        afterMarksChanged()
    }

    private fun afterMarksChanged() {
        persistReview()
        renderMarks()
        overview.markTimes = liveReview.marks.map { it.atMs }
    }

    /**
     * The sheet for a written note. The note belongs to the moment the button was pressed ([atMs]),
     * not to the moment the typing ends; the recording and the draft go on while it is open.
     */
    private fun openNoteSheet(atMs: Long) {
        if (RecorderHub.state.phase == RecorderHub.Phase.IDLE || RecorderHub.state.edit != null || liveItemId == 0L) return
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val input = EditText(this).apply {
            styleOutlined()
            hint = "یادداشت برای این لحظه…"
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = topRounded(CARD)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(label("یادداشت", MirzaTokens.Type.h6, TEXT), LinearLayout.LayoutParams(0, WRAP, 1f))
                    addView(chip(isolateDigits(formatClock(atMs)), MirzaTokens.alpha(MirzaTokens.warning.main, 0.2f), MirzaTokens.Accent.warning))
                },
            )
            addView(input, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            addView(
                label("برای یادداشت صوتی، دکمهٔ «یادداشت» را نگه دارید.", MirzaTokens.Type.caption, MUTED),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) },
            )
            addView(
                filled("ذخیره") {
                    val text = input.text.toString().trim()
                    if (text.isEmpty()) {
                        toast("چیزی بنویسید")
                    } else {
                        addMarkAt(atMs, text)
                        dialog.dismiss()
                    }
                },
                LinearLayout.LayoutParams(MATCH, dp(MirzaTokens.Size.BUTTON_LARGE)).apply { topMargin = dp(12) },
            )
        }
        dialog.setContentView(sheet)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        dialog.show()
    }

    private fun persistReview() {
        val id = liveItemId
        val r = liveReview
        if (id != 0L) io.execute { runCatching { reviewStore.save(id, r) } }
    }

    private fun beginNote(v: View) {
        val s = RecorderHub.state
        val session = RecorderHub.session
        if (s.phase != RecorderHub.Phase.RECORDING || session == null || liveItemId == 0L || noteActive) return
        val file = reviewStore.noteFile(liveItemId, "n-${System.currentTimeMillis()}.ogg")
        if (!session.startNote(file)) return
        noteFile = file
        noteActive = true
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        noteCtl.circle.background = ovalBg(RED)
        noteCtl.caption.text = "در حال یادداشت… رها کنید"
    }

    private fun endNote() {
        if (!noteActive) return
        noteActive = false
        noteCtl.circle.background = ovalBg(CARD)
        noteCtl.caption.text = "یادداشت"
        val file = noteFile
        noteFile = null
        val result = RecorderHub.session?.stopNote()
        if (result == null || file == null) { file?.delete(); return }
        val (startMs, durationMs) = result
        if (durationMs < MIN_NOTE_MS) {
            file.delete()
            toast("برای یادداشت، دکمه را نگه دارید")
            return
        }
        liveReview = liveReview.addNote(startMs, durationMs, file.name)
        afterMarksChanged()
    }

    // ---- Saved sheet -----------------------------------------------------------------------

    private fun maybeShowSaved(s: RecorderHub.State) {
        val saved = s.lastSaved ?: return
        if (saved.id == shownSavedId) return
        shownSavedId = saved.id
        io.execute {
            val fresh = library.get(saved.id) ?: return@execute
            if (System.currentTimeMillis() / 1000 - fresh.modifiedSec > SHEET_FRESH_SEC) return@execute
            val duration = library.durationMs(fresh)
            main.post { if (!isDestroyed) showSheet(fresh, duration) }
        }
    }

    private fun showSheet(item: LibraryItem, durationMs: Long) {
        sheetHost.removeAllViews()
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(IconView(this, Icon.CHECK, MirzaTokens.Accent.success).apply { isClickable = false }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
        head.addView(label("ذخیره شد", MirzaTokens.Type.h6, TEXT))
        sheetHost.addView(head)
        val meta = listOfNotNull(durationMs.takeIf { it > 0 }?.let { formatClock(it) }, formatFileSize(item.sizeBytes), "پوشهٔ ${RecordingLibrary.APP_FOLDER}").joinToString(" · ")
        sheetHost.addView(label(isolateDigits(meta), MirzaTokens.Type.caption, MUTED).apply { setPadding(0, dp(4), 0, dp(14)) })
        sheetHost.addView(filled("گرفتن متن و عنوان") {
            sheetLayer.visibility = View.GONE
            texts.start(item)
            toast("در حال گرفتن متن؛ پیشرفتش را در فهرست می‌بینید")
        }, LinearLayout.LayoutParams(MATCH, dp(MirzaTokens.Size.BUTTON_LARGE)))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(outlined("باز کردن") { sheetLayer.visibility = View.GONE; openReview(item) }, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { marginEnd = dp(4) })
        row.addView(outlined("اشتراک") { sheetLayer.visibility = View.GONE; share(item) }, LinearLayout.LayoutParams(0, dp(MirzaTokens.Size.BUTTON_LARGE), 1f).apply { marginStart = dp(4) })
        sheetHost.addView(row, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        sheetLayer.visibility = View.VISIBLE
    }

    private fun share(item: LibraryItem) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = RecordingLibrary.MIME
            putExtra(Intent.EXTRA_STREAM, item.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "اشتراک ضبط"))
    }

    private fun openReview(item: LibraryItem) {
        startActivity(Intent(this, RecordingReviewActivity::class.java).putExtra(RecordingReviewActivity.EXTRA_ID, item.id))
    }

    // ---- The list --------------------------------------------------------------------------

    private fun refreshList() {
        if (io.isShutdown) return
        io.execute {
            val found = runCatching { library.list() }.getOrDefault(emptyList())
            found.forEach { if (!durations.containsKey(it.durationKey())) durations[it.durationKey()] = library.durationMs(it) }
            val marks = found.associate { it.id to reviewStore.load(it.id).marks.size }
            val seen = prefs.getStringSet(KEY_TITLES_SEEN, emptySet()).orEmpty()
            val titled = found.firstOrNull { texts.job(it).renamedFrom != null && it.id.toString() !in seen }
            main.post {
                if (isDestroyed) return@post
                items = found
                markCounts = marks
                renderList()
                loadThumbs()
                titled?.let { showTitleUndo(it) }
            }
        }
    }

    private fun renderList() {
        listHost.removeAllViews()
        thumbViews.clear()
        val activeId = RecorderHub.state.item?.id?.takeIf { RecorderHub.state.phase != RecorderHub.Phase.IDLE }
        val shown = items.filter { it.id != activeId }
        if (shown.isEmpty()) {
            listHost.addView(emptyState())
            return
        }
        var lastDay = ""
        shown.forEach { item ->
            val day = dayLabel(item.modifiedSec)
            if (day != lastDay) {
                lastDay = day
                listHost.addView(label(isolateDigits(day), MirzaTokens.Type.caption, MUTED).apply { setPadding(dp(20), dp(14), dp(20), dp(6)) })
            }
            listHost.addView(row(item))
        }
    }

    private fun emptyState(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(32), dp(72), dp(32), dp(32))
        addView(label("اولین ضبطتان را شروع کنید", MirzaTokens.Type.h6, TEXT).apply { gravity = Gravity.CENTER })
        addView(label("هر ضبط در پوشهٔ «${RecordingLibrary.APP_FOLDER}» ذخیره می‌شود و در برنامهٔ Files هم دیده می‌شود. بستن این صفحه ضبط را قطع نمی‌کند.", MirzaTokens.Type.body2, MUTED).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(8), 0, 0)
        })
    }

    private fun row(item: LibraryItem): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiStyle.rect(CARD, dp(MirzaTokens.Radius.CARD))
            setPadding(dp(12), dp(10), dp(14), dp(10))
            isClickable = true
            setOnClickListener { openReview(item) }
        }
        val thumb = MiniWaveView(this)
        thumbViews[item.id] = thumb
        card.addView(thumb, LinearLayout.LayoutParams(dp(46), dp(28)).apply { marginEnd = dp(12) })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(label(isolateDigits(item.name.removeSuffix(".ogg")), MirzaTokens.Type.subtitle2, TEXT))
        val duration = durations[item.durationKey()]?.takeIf { it > 0 }
        val start = item.modifiedSec * 1000 - (duration ?: 0)
        val marks = markCounts[item.id]?.takeIf { it > 0 }
        val meta = listOfNotNull(
            SimpleDateFormat("HH:mm", Locale.US).format(Date(start)),
            duration?.let { formatClock(it) },
            marks?.let { "$it نشانه" },
        ).joinToString(" · ")
        col.addView(label(isolateDigits(meta), MirzaTokens.Type.caption, MUTED))
        val job = texts.job(item)
        val busy = texts.isRunning(item)
        val status = when {
            job.done -> "متن آماده است" to MirzaTokens.Accent.success
            busy -> "در حال گرفتن متن…" to MirzaTokens.Accent.primary
            job.error != null -> job.error to MirzaTokens.Accent.error
            else -> null
        }
        if (status != null) col.addView(label(status.first, MirzaTokens.Type.caption, status.second).apply { setPadding(0, dp(2), 0, 0) })
        card.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
        return card.apply { layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(dp(12), 0, dp(12), dp(8)) } }
    }

    /** Fills the little waveforms: from the cache when there is one, otherwise by decoding a few recordings in the background. */
    private fun loadThumbs() {
        val wanted = items.take(THUMB_LIMIT)
        if (thumbs.isShutdown) return
        thumbs.execute {
            var decoded = 0
            wanted.forEach { item ->
                if (Thread.currentThread().isInterrupted) return@execute
                val peaks = PeakExtractor.cached(this, item) ?: if (decoded < DECODE_PER_VISIT) { decoded++; PeakExtractor.load(this, item) } else null
                if (peaks != null) main.post { thumbViews[item.id]?.peaks = peaks }
            }
        }
    }

    // ---- Automatic title -------------------------------------------------------------------

    private fun showTitleUndo(item: LibraryItem) {
        val seen = prefs.getStringSet(KEY_TITLES_SEEN, emptySet()).orEmpty().toMutableSet()
        seen.add(item.id.toString())
        prefs.edit().putStringSet(KEY_TITLES_SEEN, seen).apply()
        undoBar.removeAllViews()
        undoText = label(isolateDigits("عنوان گذاشته شد: «${item.name.removeSuffix(".ogg")}»"), MirzaTokens.Type.body2, TEXT)
        undoBar.addView(undoText, LinearLayout.LayoutParams(0, WRAP, 1f))
        undoBar.addView(Button(this).apply {
            text = "بازگردانی"
            isAllCaps = false
            applyType(MirzaTokens.Type.button)
            setTextColor(MirzaTokens.Accent.primary)
            background = null
            setOnClickListener {
                undoBar.visibility = View.GONE
                io.execute { texts.undoTitle(item) }
            }
        })
        undoBar.visibility = View.VISIBLE
        main.postDelayed({ undoBar.visibility = View.GONE }, UNDO_MS)
    }

    // ---- Storage -----------------------------------------------------------------------------

    private var hoursCache = 0L
    private var hoursCheckedAt = -STORAGE_CHECK_MS

    /** Free space in hours of recording; the file system is asked at most twice a minute. */
    private fun hoursLeft(): Long {
        val now = SystemClock.uptimeMillis()
        if (now - hoursCheckedAt >= STORAGE_CHECK_MS) {
            hoursCheckedAt = now
            hoursCache = runCatching { StatFs(Environment.getExternalStorageDirectory().path).availableBytes / (BYTES_PER_SECOND * 3600) }.getOrDefault(0L)
        }
        return hoursCache
    }

    private fun hoursLeftText(): String = hoursLeft().let { if (it >= 1) "جا برای ${minOf(it, 999)} ساعت" else "جای ضبط کم است" }

    private fun updateStorage() {
        val hours = hoursLeft()
        storageChip.text = isolateDigits(if (hours >= 1) "جا برای ${minOf(hours, 999)} ساعت" else "جای ضبط کم است")
        storageChip.setTextColor(if (hours >= 1) MUTED else MirzaTokens.Accent.error)
    }

    // ---- Small helpers -----------------------------------------------------------------------

    private fun dayLabel(sec: Long): String {
        val then = Calendar.getInstance().apply { timeInMillis = sec * 1000 }
        val now = Calendar.getInstance()
        fun sameDay(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
        val yesterday = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        return when {
            sameDay(then, now) -> "امروز"
            sameDay(then, yesterday) -> "دیروز"
            else -> SimpleDateFormat("yyyy-MM-dd", Locale.US).format(then.time)
        }
    }

    private class Ctl(val root: LinearLayout, val circle: FrameLayout, val icon: IconView, val caption: TextView)

    private fun control(icon: Icon, caption: String, sizeDp: Int, bg: Int, tint: Int, onClick: () -> Unit): Ctl {
        val iconView = IconView(this, icon, tint).apply { isClickable = false }
        val circle = FrameLayout(this).apply {
            background = ovalBg(bg)
            isClickable = true
            contentDescription = caption
            setOnClickListener { onClick() }
            addView(iconView, FrameLayout.LayoutParams(dp(sizeDp * 5 / 10), dp(sizeDp * 5 / 10), Gravity.CENTER))
        }
        val text = label(caption, MirzaTokens.Type.caption, MUTED).apply { gravity = Gravity.CENTER }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(circle, LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)))
            addView(text, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(4) })
        }
        return Ctl(root, circle, iconView, text)
    }

    private fun dockBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = topRounded(DOCK)
    }

    private fun topRounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        val r = dp(22).toFloat()
        cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
    }

    private fun ovalBg(color: Int) = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

    private fun dot(color: Int) = View(this).apply { background = ovalBg(color) }

    private fun chip(text: String, bg: Int, fg: Int) = TextView(this).apply {
        this.text = text
        applyType(MirzaTokens.Type.caption)
        setTextColor(fg)
        background = UiStyle.rect(bg, dp(999))
        setPadding(dp(10), dp(4), dp(10), dp(4))
    }

    private fun label(text: String, style: MirzaTokens.TextStyle, color: Int) = TextView(this).apply {
        this.text = text
        applyType(style)
        setTextColor(color)
    }

    private fun filled(text: String, onClick: () -> Unit) = button(text, onClick).apply {
        setTextColor(Color.WHITE)
        background = UiStyle.filledBg(this@RecorderActivity)
    }

    private fun outlined(text: String, onClick: () -> Unit) = button(text, onClick).apply {
        setTextColor(TEXT)
        background = UiStyle.outlinedBg(this@RecorderActivity)
    }

    private fun button(text: String, onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        applyType(MirzaTokens.Type.button)
        stateListAnimator = null
        setOnClickListener { onClick() }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    /** A recording's loudness drawn as a few small bars. */
    private class MiniWaveView(context: android.content.Context) : View(context) {
        var peaks: Peaks? = null
            set(value) { field = value; invalidate() }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MirzaTokens.grey500; strokeCap = Paint.Cap.ROUND }

        init { layoutDirection = LAYOUT_DIRECTION_LTR }

        override fun onDraw(c: Canvas) {
            val bars = 18
            val slot = width.toFloat() / bars
            paint.strokeWidth = slot * 0.5f
            val p = peaks
            for (i in 0 until bars) {
                val v = if (p == null) 0.12f else sqrt(p.maxBetween(i * p.durationMs / bars, (i + 1) * p.durationMs / bars))
                val h = maxOf(paint.strokeWidth, v * height)
                val x = slot * (i + 0.5f)
                c.drawLine(x, (height - h) / 2, x, (height + h) / 2, paint)
            }
        }
    }

    companion object {
        /** Boolean extra: start recording as soon as the page opens (the red button on Home). */
        const val EXTRA_START_NOW = "start_now"
        const val EXTRA_ONLINE = "online_meeting"

        private const val REQ_MIC = 11
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val LIVE_SPAN_MS = 40_000L
        private const val MIN_NOTE_MS = 600L
        private const val HOLD_FOR_VOICE_MS = 450L
        private const val MARKS_HEIGHT_DP = 112
        private const val BYTES_PER_SECOND = 3_000L // Opus at 24 kbit/s
        private const val THUMB_LIMIT = 30
        private const val DECODE_PER_VISIT = 6
        private const val UNDO_MS = 8_000L
        private const val SHEET_FRESH_SEC = 180L
        private const val STORAGE_CHECK_MS = 30_000L
        private const val KEY_TITLES_SEEN = "titles_seen"
        private val BG get() = MirzaTokens.background
        private val CARD get() = MirzaTokens.paper
        private val TEXT get() = MirzaTokens.textPrimary
        private val MUTED get() = MirzaTokens.textSecondary
        private val DOCK get() = if (MirzaTokens.dark) Color.parseColor("#0B1224") else MirzaTokens.paper
        private val RED = Color.parseColor("#EF4444")
        private val RED_DARK = Color.parseColor("#7F1D1D")

        /** The recording whose "saved" sheet was last shown, so it appears once per recording. */
        @Volatile private var shownSavedId = 0L

        private val LRI = String(Character.toChars(0x2066)) // left-to-right isolate
        private val PDI = String(Character.toChars(0x2069)) // pop directional isolate

        /** Keeps runs of digits, dots and dashes (dates, times, "(1)") in reading order inside Persian text. */
        fun isolateDigits(text: String): String =
            Regex("[0-9][0-9 .:()\\-]*[0-9)]|[0-9]").replace(text) { LRI + it.value + PDI }

        fun formatClock(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }
    }
}
