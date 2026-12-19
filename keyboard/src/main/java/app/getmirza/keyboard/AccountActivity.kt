package app.getmirza.keyboard

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.AppUpdater
import app.getmirza.qalam.DiagnosticLogRows
import app.getmirza.qalam.FloatingButton
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.Icon
import app.getmirza.qalam.IconView
import app.getmirza.qalam.KeyboardSettingsCard
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.SettingsSection
import app.getmirza.qalam.pressable
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.OfflineCard
import app.getmirza.qalam.OfflineFallbackCard
import app.getmirza.qalam.OfflineFallbackDownloads
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.OfflineDictations
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.ProfilePhotoRow
import app.getmirza.qalam.SignInPanel
import app.getmirza.qalam.SupportForm
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.QualityHub
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.rowDivider
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.styleMirza
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import app.getmirza.qalam.versionBlock
import java.util.concurrent.Executors

/**
 * «تنظیمات» (owner, 15 Nov: every setting on the page the account icon opens), in the order of Mirza Qalam's
 * settings page: who is signed in (or the sign-in button), the dictation settings ([KeyboardSettingsCard] with the
 * processing mode), support (a message to the team, Bale, email), the privacy text, and last the version with
 * «بررسی به‌روزرسانی».
 */
class AccountActivity : android.app.Activity() {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-account") }
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private val account by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private lateinit var settings: KeyboardSettingsCard
    private val photo by lazy { ProfilePhotoRow(this, api, io) }
    private lateinit var offline: OfflineCard
    private lateinit var fallbackCard: OfflineFallbackCard
    private lateinit var subscription: SubscriptionCard
    /** The subscription card at the top of the main screen (owner, 3 Dec), and the same card on the account page. */
    private lateinit var status: StatusCard
    private lateinit var accountStatus: StatusCard
    /** The status the account page last showed, for its minutes. */
    private var accountSub: app.getmirza.qalam.DictationSubscription? = null
    private val accountCard by lazy { card { addView(account) } }
    /** A short card on top from the full keyboard (the words question after a few days, flow screen 11). */
    private val topCards by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    /** Test builds look for a new version here too («بررسی به‌روزرسانی»); the stores update their own apps. */
    private var updater: AppUpdater? = null
    /** The three sign-in choices, while signed out. */
    private var signInPanel: SignInPanel? = null
    private lateinit var root: FrameLayout
    private lateinit var mainPage: View
    private val backToList by lazy { android.window.OnBackInvokedCallback { closeSection() } }
    /** The settings page open in place of the list, if any. */
    private var openSection: android.widget.ScrollView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        prefs = Prefs(this)
        api = MirzaApi(prefs)

        offline = OfflineCard(this, prefs, compact = true)
        fallbackCard = OfflineFallbackCard(this, prefs, api, surface = "settings")
        settings = KeyboardSettingsCard(this, prefs, moreSettings = offline.view)
        subscription = SubscriptionCard(this, api, io)
        status = StatusCard(this, prefs, api, io, onSignIn = { showSignIn() }, onSignedOut = { drawAccount() })
        accountStatus = StatusCard(this, prefs, api, io, onSignIn = { showSignIn() }, onSignedOut = { drawAccount() },
            onStatus = { accountSub = it; drawMinutes() }, onAccountPage = true)
        if (BuildConfig.IN_APP_UPDATE && KeyboardUpdates.manualCheck == null) updater = AppUpdater(this, io, api)
        supportForm = SupportForm(this, api, io)
        val support = card {
            addView(cardTitle(tr("پشتیبانی", "Support")))
            addView(supportForm.view)
            addView(rowDivider(this@AccountActivity), LinearLayout.LayoutParams(MATCH, dp(1)).apply { topMargin = dp(12) })
            DiagnosticLogRows.addTo(this, this@AccountActivity, prefs, "$packageName.logs", tr("کیبورد صوتی فارسی میرزا ${BuildConfig.VERSION_NAME}", "Mirza Persian Voice Keyboard ${BuildConfig.VERSION_NAME}"))
        }
        val extras = KeyboardSettingsExtras.sections?.invoke(this)
        // The full keyboard has many settings: a list of pages first, each opening on its own (owner, 24 Nov, like
        // Samsung's and SwiftKey's). The voice keyboard keeps everything on one page.
        // Owner, 3 Dec (replaces the 1 Dec «اشتراک‌ها» row with the status as its caption): the subscription card is on
        // top of the page; the list is in short headed groups, every row with an icon and a one-line caption.
        val sections = extras?.let {
            it + SettingsSection(tr("تنظیمات دیکته", "Dictation settings"), dictationSettingsCaption(FloatingButton.isAvailable(this)), settings.view,
                icon = Icon.MIC, group = SettingsSection.Group.DICTATION) +
                SettingsSection(tr("سابقه‌ی دیکته", "Dictation history"), tr("متن‌هایی که با صدا نوشته‌اید", "What you wrote by voice"), null,
                    open = { startActivity(Intent(this, WritingsActivity::class.java)) }, icon = Icon.NOTE, group = SettingsSection.Group.DICTATION) +
                SettingsSection(tr("حساب میرزا", "Mirza account"), tr("نام، روش ورود، دقیقه‌ها و خروج", "Name, sign-in, minutes and sign-out"), null,
                    open = { openAccount() }, icon = Icon.USER, group = SettingsSection.Group.ACCOUNT) +
                SettingsSection(tr("اشتراک‌ها", "Subscriptions"), tr("خرید و تمدید دیکته‌ی آنلاین", "Buy or renew online dictation"), null,
                    open = { startActivity(Intent(this, SubscriptionsActivity::class.java)) }, icon = Icon.CREDIT, group = SettingsSection.Group.ACCOUNT) +
                SettingsSection(tr("پشتیبانی", "Support"), tr("پیام به تیم میرزا و فرستادن گزارش", "Message the Mirza team, send a report"), support,
                    icon = Icon.CHAT, group = SettingsSection.Group.HELP).also { supportSection = it }
        }
        hasHero = sections != null
        mainPage = scrollPage {
            // The keyboard apps (owner, 1 Dec; hero + Settings split: owner + Hamidi, 5 Dec): full keyboard opens on its
            // own home (hero status card, subscription, then «تنظیمات»); account icon sits at the top.
            addView(pageHeader(
                if (sections != null) tr("کیبورد صوتی میرزا", "کیبورد صوتی میرزا") else tr("تنظیمات", "Settings"),
                if (sections != null) accountSlot else textButton(tr("بستن", "Close")) { finish() },
            ))
            // The full keyboard's app opens here: one clear primary hero card on top (setup CTA when anything is off,
            // ready message when everything is set).
            if (sections != null) addView(setupRow)
            if (sections == null) {
                addView(accountCard)
                addView(subscription.view)
                addView(fallbackCard.view)
                addView(settings.view)
                addView(support)
            } else {
                // The full keyboard: hero card, any contextual top card, subscription card (compact when setup needs
                // action so there is only one primary CTA), then «تنظیمات» above the headed settings groups.
                addView(topCards)
                addView(status.view)
                addView(fallbackCard.view)
                var settingsExpanded = false
                val summaryText = sections.take(4).joinToString(tr("، ", ", ")) { it.title }
                lateinit var settingsBody: LinearLayout
                lateinit var settingsSummary: android.widget.TextView
                lateinit var settingsChevron: IconView
                lateinit var syncAccordion: (Boolean) -> Unit
                val settingsHeader = LinearLayout(this@AccountActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(MirzaTokens.Size.LIST_ROW)
                    setPadding(dp(8), dp(10), dp(8), dp(10))
                    isClickable = true
                    isFocusable = true
                    background = pressable(this@AccountActivity)
                    androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
                    settingsSummary = text(summaryText, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                    addView(LinearLayout(this@AccountActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                        addView(text(tr("تنظیمات", "Settings"), MirzaTokens.Type.subtitle1))
                        addView(settingsSummary)
                    }, LinearLayout.LayoutParams(0, WRAP, 1f))
                    settingsChevron = IconView(this@AccountActivity, Icon.CHEVRON_DOWN, MirzaTokens.textSecondary).apply {
                        isClickable = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    addView(settingsChevron, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(12) })
                    syncAccordion = { animate ->
                        settingsBody.visibility = if (settingsExpanded) View.VISIBLE else View.GONE
                        settingsSummary.visibility = if (settingsExpanded) View.GONE else View.VISIBLE
                        val targetRot = if (settingsExpanded) 180f else 0f
                        if (animate) settingsChevron.animate().rotation(targetRot).setDuration(160).start()
                        else settingsChevron.rotation = targetRot
                        contentDescription = if (settingsExpanded) {
                            tr("تنظیمات، باز", "Settings, expanded")
                        } else {
                            tr("تنظیمات، بسته", "Settings, collapsed") +
                                if (summaryText.isNotEmpty()) tr("، ", ", ") + summaryText else ""
                        }
                    }
                    setOnClickListener {
                        settingsExpanded = !settingsExpanded
                        syncAccordion(true)
                    }
                }
                addView(settingsHeader, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(6) })
                settingsBody = LinearLayout(this@AccountActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    for (group in SettingsSection.Group.entries) {
                        val rows = sections.filter { it.group == group }
                        if (rows.isEmpty()) continue
                        addView(groupHeading(group.title()))
                        addView(card(padV = 4) {
                            rows.forEachIndexed { i, section ->
                                if (i > 0) addView(rowDivider(this@AccountActivity), LinearLayout.LayoutParams(MATCH, dp(1)).apply { marginStart = dp(52) })
                                addView(sectionRow(section))
                            }
                        })
                    }
                }
                addView(settingsBody, LinearLayout.LayoutParams(MATCH, WRAP))
                syncAccordion(false)
            }
            // The full keyboard has «حریم خصوصی» in its list, and the policy text is linked from that page (owner, 3 Dec:
            // a second «حریم خصوصی» here was a duplicate). The voice keyboard has no such row: the link stays here.
            if (sections == null) addView(privacyButton())
            // Keyboard quality counters (keyboard/QUALITY_TELEMETRY.md): shown only in a build with the flag on.
            if (sections == null && BuildConfig.QUALITY_TELEMETRY) addView(qualityCard())
            val ownCheck = KeyboardUpdates.manualCheck?.let { c -> { done: () -> Unit -> c(this@AccountActivity, done) } }
            addView(versionBlock(BuildConfig.VERSION_NAME, ownCheck ?: updater?.let { u -> { done: () -> Unit -> u.check(manual = true, onDone = done) } }))
            if (KeyboardUpdates.progress != null) addView(updateFooter, LinearLayout.LayoutParams(MATCH, WRAP))
        }
        val page = mainPage
        root = FrameLayout(this).apply { setBackgroundColor(MirzaTokens.background) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val pad = Insets.max(bars, Insets.of(0, 0, 0, ime.bottom))
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
            WindowInsetsCompat.CONSUMED
        }
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        drawAccount()
        if (intent?.getBooleanExtra(EXTRA_SIGN_IN, false) == true) showSignIn()
        handleShortcuts(intent)
        Monitoring.screen("keyboard_app_settings")
    }

    /** The report form and the microphone question, opened straight from the keyboard (alpha62: no "go to Settings"). */
    private lateinit var supportForm: SupportForm
    /** Android's rationale flag just before «اجازه» asked (review of alpha63: the standard check, no timing). */
    private var micRationaleBefore = false
    private var supportSection: SettingsSection? = null

    private fun handleShortcuts(intent: Intent?) {
        intent ?: return
        intent.getStringExtra(app.getmirza.qalam.VoicePanel.EXTRA_REPORT)?.let { code ->
            closeSection()
            supportSection?.let { openSection(it) } ?: mainPage.post { (mainPage as? android.widget.ScrollView)?.fullScroll(View.FOCUS_DOWN) }
            supportForm.prefillCode(code)
        }
        if (intent.getBooleanExtra(app.getmirza.qalam.VoicePanel.EXTRA_ASK_MIC, false) &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // «اجازه» always visibly does something (review of alpha62): refused before and Android will not ask again,
            // so its settings page opens now; otherwise Android asks once, and a «denied» with no dialog opens it too.
            val mic = app.getmirza.qalam.MicPermission
            if (mic.straightToSettings(mic.refusedBefore(this), shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO))) {
                mic.openAppSettings(this)
            } else {
                micRationaleBefore = shouldShowRequestPermissionRationale(android.Manifest.permission.RECORD_AUDIO)
                requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SIGN_IN, false)) showSignIn()
        handleShortcuts(intent)
    }

    /** «ورود و گرفتن هدیه»: the account with its sign-in, in view (the keyboard apps: its own page). */
    private fun showSignIn() {
        closeSection()
        if (KeyboardSettingsExtras.sections != null) return openAccount()
        mainPage.post { (mainPage as? android.widget.ScrollView)?.smoothScrollTo(0, accountCard.top) }
    }

    /** The account icon at the top of the keyboard apps' Settings, drawn again with the account. */
    private val accountSlot by lazy { FrameLayout(this) }

    private fun drawAccountButton() {
        accountSlot.removeAllViews()
        val badge = AccountBadge.create(this, api.auth.isSignedIn, app.getmirza.qalam.shownAccountName(prefs.userDisplayName).orEmpty(), app.getmirza.qalam.ProfilePhotoRow.kept(this)) { openAccount() }
        // The badge is 36 dp; the touch target is 48 dp around it, and the whole of it is the button.
        badge.isClickable = false
        badge.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        accountSlot.apply {
            isClickable = true
            contentDescription = tr("حساب", "Account")
            minimumWidth = dp(48)
            minimumHeight = dp(48)
            foreground = pressable(this@AccountActivity)
            setOnClickListener { openAccount() }
        }
        accountSlot.addView(badge, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.CENTER))
    }

    /** The account (name, photo, sign-out, or the sign-in) on its own page; Back returns to the list. */
    private fun openAccount() {
        if (openSection != null) closeSection()
        openSection(SettingsSection(tr("حساب میرزا", "Mirza account"), "", accountCard))
        accountOpen = true
        if (api.auth.isSignedIn && KeyboardSettingsExtras.sections != null) accountStatus.refresh()
    }

    /** The account page is open (its status card reads only then). */
    private var accountOpen = false

    /**
     * Primary hero card at the top of the full keyboard's home (owner + Hamidi, 5 Dec 2026):
     * - When setup is incomplete: prominent warning card with one clear primary CTA button, and [status] shrinks to
     *   a compact row so there are no competing CTAs.
     * - When everything is ready: calm confirmation card telling the user Mirza is ready in every app.
     */
    /** True on the full keyboard's home (where the hero card is mounted); false on the voice-only settings page. */
    private var hasHero = false
    private val setupText by lazy { text("", MirzaTokens.Type.body2).apply { maxLines = 4 } }
    private val heroBody by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private val setupRow by lazy { card { addView(heroBody) } }

    private fun fixSetup() = settings.fixMissing(
        askMicrophone = { requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC) },
        redraw = { if (!isDestroyed) refreshSetup() },
    )

    private fun refreshSetup() {
        if (!hasHero) return
        val missing = settings.missing()
        status.compact = missing != null
        heroBody.removeAllViews()
        (setupText.parent as? ViewGroup)?.removeView(setupText)
        setupRow.visibility = View.VISIBLE

        if (missing != null) {
            val keyboardOn = app.getmirza.qalam.MirzaKeyboard.isOn(this)
            val keyboardSelected = app.getmirza.qalam.MirzaKeyboard.isInUse(this)
            val (title, cta) = when {
                !keyboardSelected && keyboardOn -> tr("کیبورد میرزا انتخاب نشده", "Mirza keyboard is not selected") to tr("انتخاب کیبورد میرزا", "Select Mirza keyboard")
                !keyboardSelected -> tr("کیبورد میرزا روشن نیست", "Mirza keyboard is off") to tr("روشن کردن کیبورد میرزا", "Turn on Mirza keyboard")
                settings.micMissing() -> tr("اجازه‌ی میکروفون داده نشده", "Microphone permission needed") to tr("دادن اجازه‌ی میکروفون", "Allow microphone")
                settings.voiceIsNext() -> tr("صدای شما هنوز ثبت نشده", "Your voice is not recorded yet") to
                    if (app.getmirza.qalam.OwnVoiceStore.hasPending(this)) tr("تمام کردن ثبت صدا", "Finish saving my voice") else tr("ضبط صدای من", "Record my voice")
                else -> tr("تنظیمات حباب کامل نیست", "Bubble setup incomplete") to tr("تنظیم حباب", "Set up bubble")
            }
            val accent = MirzaTokens.Accent.warning
            setupRow.background = app.getmirza.qalam.UiStyle.rect(
                MirzaTokens.paper,
                dp(MirzaTokens.Radius.CARD),
                MirzaTokens.warning.main,
                dp(2),
            )
            setupRow.setOnClickListener { fixSetup() }
            setupRow.isClickable = true
            setupRow.isFocusable = true
            setupRow.foreground = pressable(this)

            heroBody.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(FrameLayout(this@AccountActivity).apply {
                    background = app.getmirza.qalam.UiStyle.rect(MirzaTokens.alpha(accent, MirzaTokens.SOFT_BG), dp(20))
                    addView(
                        IconView(this@AccountActivity, Icon.WARNING, accent).apply { isClickable = false },
                        FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER),
                    )
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(
                    text(title, MirzaTokens.Type.subtitle1, accent),
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
                )
            })
            setupText.text = missing
            setupText.setTextColor(MirzaTokens.textPrimary)
            heroBody.addView(setupText, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) })
            val button = primaryButton(cta) { fixSetup() }.apply {
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            heroBody.addView(button, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(14) })
            setupRow.contentDescription = listOf(title, missing, cta).joinToString(tr("، ", ", "))
        } else {
            val accent = MirzaTokens.Accent.success
            setupRow.background = app.getmirza.qalam.UiStyle.rect(
                MirzaTokens.paper,
                dp(MirzaTokens.Radius.CARD),
                MirzaTokens.alpha(accent, 0.25f),
                dp(1),
            )
            // Clear listener BEFORE disabling clickability: View.setOnClickListener(null) sets isClickable = true.
            setupRow.setOnClickListener(null)
            setupRow.isClickable = false
            setupRow.isFocusable = false
            setupRow.foreground = null
            setupRow.contentDescription = null

            heroBody.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(FrameLayout(this@AccountActivity).apply {
                    background = app.getmirza.qalam.UiStyle.rect(MirzaTokens.alpha(accent, MirzaTokens.SOFT_BG), dp(20))
                    addView(
                        IconView(this@AccountActivity, Icon.CHECK, accent).apply { isClickable = false },
                        FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER),
                    )
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(
                    text(tr("همه‌چیز روبه‌راه است", "Everything is ready"), MirzaTokens.Type.subtitle1, MirzaTokens.textPrimary),
                    LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = dp(12) },
                )
            })
            setupText.text = tr("برو در هر برنامه‌ای که می‌خواهی از کیبورد صوتی میرزا استفاده کن؛ حرف بزن تا تایپ شود.", "Go use Mirza Voice Keyboard in any app; just speak to type.")
            setupText.setTextColor(MirzaTokens.textSecondary)
            heroBody.addView(setupText, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    /** Each settings page's caption on the list, read again when the list shows (a page can change what it names). */
    private val sectionCaptions = mutableListOf<Pair<SettingsSection, android.widget.TextView>>()

    private fun refreshCaptions() = sectionCaptions.forEach { (section, view) ->
        view.text = section.caption
        (view.parent?.parent as? View)?.contentDescription = section.title + tr("، ", ", ") + section.caption
    }

    /** A short heading over a group of rows (owner, 3 Dec: «کیبورد»، «دیکته»، «حساب و اشتراک»…). */
    private fun groupHeading(title: String) = text(title, MirzaTokens.Type.label, MirzaTokens.textSecondary).apply {
        setPadding(dp(8), dp(8), dp(8), dp(6))
        isFocusable = false
        androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
    }

    /**
     * A row of the first settings page: an icon in a soft square, the page's name and one line of what it does, and an
     * arrow. 56 dp high; the screen reader reads the name and the line as one.
     */
    private fun sectionRow(section: SettingsSection) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(MirzaTokens.Size.LIST_ROW)
        isClickable = true
        isFocusable = true
        background = pressable(this@AccountActivity)
        setOnClickListener { section.open?.invoke() ?: openSection(section) }
        val tile = FrameLayout(this@AccountActivity).apply {
            background = app.getmirza.qalam.UiStyle.rect(MirzaTokens.alpha(MirzaTokens.Accent.primary, MirzaTokens.SOFT_BG), dp(10))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            section.icon?.let { addView(IconView(this@AccountActivity, it, MirzaTokens.Accent.primary).apply { isClickable = false }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)) }
        }
        addView(tile, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(16) })
        val caption = text(section.caption, MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }.also { sectionCaptions += section to it }
        addView(LinearLayout(this@AccountActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(text(section.title, MirzaTokens.Type.subtitle2))
            addView(caption)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(IconView(this@AccountActivity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(18), dp(18)))
        contentDescription = section.title + tr("، ", ", ") + section.caption
        tag = section
    }

    /** Opens one settings page in place of the list; Back returns to the list. */
    private fun openSection(section: SettingsSection) {
        val view = section.view ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        val page = scrollPage {
            addView(pageHeader(section.title, textButton(tr("بازگشت", "Back")) { closeSection() }))
            addView(view)
        }
        root.removeAllViews()
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        openSection = page
        // The app uses Android's predictive back, which skips onBackPressed: Back returns to the list here.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, backToList)
        }
        Monitoring.event("settings_section", mapOf("section" to section.title))
    }

    private fun closeSection() {
        val page = openSection ?: return
        (page.getChildAt(0) as? ViewGroup)?.removeAllViews() // free the section's view for the next opening
        root.removeAllViews()
        root.addView(mainPage, FrameLayout.LayoutParams(MATCH, MATCH))
        openSection = null
        accountOpen = false
        refreshCaptions()
        fallbackCard.refresh()
        if (android.os.Build.VERSION.SDK_INT >= 33) onBackInvokedDispatcher.unregisterOnBackInvokedCallback(backToList)
    }

    @Deprecated("Back closes an open settings page first")
    override fun onBackPressed() {
        if (openSection != null) closeSection() else super.onBackPressed()
    }

    /** The stores ask for the privacy text inside the app, easy to reach (Cafe Bazaar: «حریم خصوصی کاربران»). */
    private fun privacyButton() = textButton(tr("حریم خصوصی", "Privacy policy")) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY_URL))) }
    }.apply { setTextColor(MirzaTokens.textSecondary); gravity = Gravity.CENTER }

    /** Who is signed in, or the sign-in button; drawn again after a sign-in or sign-out. */
    private fun drawAccount() {
        if (KeyboardSettingsExtras.sections != null) drawAccountButton()
        account.removeAllViews()
        // The keyboard apps show the account on its own page, whose header already says «حساب میرزا».
        if (KeyboardSettingsExtras.sections == null) account.addView(cardTitle(tr("حساب میرزا", "Mirza account")))
        if (api.auth.isSignedIn) {
            signInPanel?.destroy()
            signInPanel = null
            val name = app.getmirza.qalam.shownAccountName(prefs.userDisplayName)
            account.addView(text(if (name != null) tr("وارد شده‌اید: $name", "Signed in: $name") else tr("وارد شده‌اید.", "Signed in."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            photo.refresh()
            account.addView(photo.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            drawAccountDetails()
            account.addView(textButton(tr("خروج", "Sign out")) {
                api.auth.signOut()
                OfflineDictations.clear(this) // the history's on-phone dictations leave with the account (owner, 4 Dec)
                OfflineFallbackDownloads.onSignOut(this)
                Monitoring.event("sign_out")
                drawAccount()
                // The status card showed this account's time left (review, 1 Dec, finding 7).
                if (KeyboardSettingsExtras.sections != null) status.refresh() else subscription.refresh()
                fallbackCard.refresh()
            }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            // Said before the tap (coordinator, 4 Dec): signing out takes this phone's offline dictations out of the history.
            account.addView(text(tr("با خروج، دیکته‌های آفلاین این گوشی از سابقه پاک می‌شوند.", "Signing out removes this phone's offline dictations from the history."), MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
                gravity = android.view.Gravity.CENTER
            }, LinearLayout.LayoutParams(MATCH, WRAP))
        } else {
            account.addView(text(tr("برای تبدیل صدا به متن وارد شوید. دیکته‌ی بدون اینترنت بدون ورود هم کار می‌کند.", "Sign in to turn speech into text. Offline dictation works without signing in."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            // Kept while the page is only drawn again, so a phone number typed here stays.
            val panel = signInPanel ?: SignInPanel(this, prefs, api, onSignedIn = { drawAccount(); subscription.refresh(); status.refresh(); fallbackCard.refresh() }).also { signInPanel = it }
            account.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    /** The minutes of this period on the account page, drawn again with each status ([accountStatus]). */
    private val minutesBox by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }

    /**
     * Owner, 3 Dec: under the name and photo, the account page shows the status card, the minutes of this period, how
     * the person signed in, the offline models on this phone with their sizes, and the ways to subscriptions and
     * support. Only what the app already has: a plan's size and use, a purchase history and «today» are not sent by the
     * server (SPEC_TESTS: the list of what would need server work).
     */
    private fun drawAccountDetails() {
        // The voice keyboard shows its live subscription card right under the account on the same page: no second
        // status, no minutes from an older read, no links to cards already there (review, 3 Dec).
        if (KeyboardSettingsExtras.sections == null) {
            signInMethod()?.let { (icon, label, value) -> account.addView(infoRow(icon, label, value)) }
            return
        }
        (accountStatus.view.parent as? ViewGroup)?.removeView(accountStatus.view)
        account.addView(accountStatus.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
        accountStatus.view.elevation = 0f
        // Read only while the account page is open (one read per resume for the main card is enough).
        if (accountOpen) accountStatus.refresh()
        (minutesBox.parent as? ViewGroup)?.removeView(minutesBox)
        account.addView(minutesBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        signInMethod()?.let { (icon, label, value) -> account.addView(infoRow(icon, label, value)) }
        val models = app.getmirza.qalam.OfflineModels.all.filter { app.getmirza.qalam.OfflineModel.isReady(this, it) }
        account.addView(infoRow(Icon.DEVICE, tr("مدل‌های آفلاین روی این گوشی", "Offline models on this phone"),
            if (models.isEmpty()) tr("هیچ‌کدام", "None") else models.joinToString(tr("، ", ", ")) { "${it.label()} (${mb(it.downloadBytes)})" }))
        account.addView(rowDivider(this), LinearLayout.LayoutParams(MATCH, dp(1)).apply { topMargin = dp(4); bottomMargin = dp(4) })
        account.addView(linkRow(Icon.CREDIT, tr("اشتراک‌ها", "Subscriptions")) { startActivity(Intent(this, SubscriptionsActivity::class.java)) })
        account.addView(linkRow(Icon.CHAT, tr("پشتیبانی", "Support")) {
            closeSection()
            supportSection?.let { openSection(it) } ?: mainPage.post { (mainPage as? android.widget.ScrollView)?.fullScroll(View.FOCUS_DOWN) }
        })
    }

    /** «۴۵ دقیقه مانده»، and for the gift also what was used of its hour (a plan's use is not sent). */
    private fun drawMinutes() {
        minutesBox.removeAllViews()
        val sub = accountSub ?: return
        // A plan shows no amounts (owner, 3 Dec, like ChatGPT); the gift keeps its minutes.
        if (!sub.trial) return
        val (used, left) = StatusCardModel.minutes(sub)
        minutesBox.addView(infoRow(Icon.WAVE, tr("دقیقه‌های مانده‌ی این دوره", "Minutes left this period"), app.getmirza.qalam.Dates.persianDigits(app.getmirza.qalam.hoursLeftText(left))))
        used?.let { minutesBox.addView(infoRow(Icon.MIC, tr("دقیقه‌های مصرف‌شده‌ی این دوره", "Minutes used this period"), app.getmirza.qalam.Dates.persianDigits(app.getmirza.qalam.hoursLeftText(it)))) }
    }

    /** How the person signed in, masked: the phone number or the e-mail in the sign-in token; null when it has none. */
    private fun signInMethod(): Triple<Icon, String, String>? {
        val token = prefs.accessToken.ifEmpty { return null }
        val json = app.getmirza.qalam.jwtPayload(token) ?: return null
        json.optString("phone_number").takeIf { it.isNotBlank() }?.let {
            return Triple(Icon.PHONE, tr("ورود با شماره‌ی موبایل", "Signed in with a phone number"), ltr(StatusCardModel.maskPhone(it)))
        }
        json.optString("email").takeIf { it.isNotBlank() }?.let {
            return Triple(Icon.MAIL, tr("ورود با ایمیل", "Signed in with e-mail"), ltr(StatusCardModel.maskEmail(it)))
        }
        return null
    }

    /** A number or address kept left to right inside a Persian line (Unicode isolate), so its digits stay in order. */
    private fun ltr(value: String) = "\u2066$value\u2069"

    private fun mb(bytes: Long) = app.getmirza.qalam.Dates.persianDigits(tr("${(bytes + 500_000) / 1_000_000} مگابایت", "${(bytes + 500_000) / 1_000_000} MB"))

    /** One fact on the account page: an icon, what it is, and its value under it. Read as one by the screen reader. */
    private fun infoRow(icon: Icon, label: String, value: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(MirzaTokens.Size.LIST_ROW)
        isFocusable = true
        contentDescription = "$label: $value"
        addView(IconView(this@AccountActivity, icon, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(16) })
        addView(LinearLayout(this@AccountActivity).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(text(label, MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            // A phone number or e-mail is left to right; it still starts at the line's start, under its label.
            addView(text(value, MirzaTokens.Type.body2).apply { textDirection = View.TEXT_DIRECTION_LOCALE; textAlignment = View.TEXT_ALIGNMENT_VIEW_START })
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
    }

    /** A way out of the account page: icon, name, arrow; 48 dp and more. */
    private fun linkRow(icon: Icon, label: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        isClickable = true
        isFocusable = true
        background = pressable(this@AccountActivity)
        contentDescription = label
        setOnClickListener { onClick() }
        addView(IconView(this@AccountActivity, icon, MirzaTokens.Accent.primary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(16) })
        addView(text(label, MirzaTokens.Type.subtitle2).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(IconView(this@AccountActivity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(18), dp(18)))
    }

    override fun onResume() {
        super.onResume()
        // Back from Android's settings (keyboard list, overlay, accessibility): show what is now on.
        drawAccount()
        // The full keyboard's home is this settings page (KeyboardActivity.settingsHome): contact names are offered here, once, after the first run.
        if (app.getmirza.qalam.Prefs(this).onboardingCompleted) KeyboardActivity.afterHome?.invoke(this)
        if (KeyboardSettingsExtras.sections != null) {
            status.refresh()
            topCards.removeAllViews()
            KeyboardSettingsExtras.topCard?.invoke(this) { topCards.removeAllViews() }?.let { topCards.addView(it) }
        } else subscription.refresh()
        settings.refresh()
        offline.refresh()
        fallbackCard.refresh()
        if (KeyboardSettingsExtras.sections != null) refreshSetup()
        refreshCaptions()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The «choose keyboard» window closes without leaving this screen; focus coming back is the sign.
        if (hasFocus) {
            settings.refresh()
            if (KeyboardSettingsExtras.sections != null) refreshSetup()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        app.getmirza.qalam.OwnVoiceRow.onMicAnswer(this, requestCode)
        if (requestCode != REQ_MIC) return
        if (KeyboardSettingsExtras.sections != null) refreshSetup()
        app.getmirza.qalam.MicPermission.afterResult(this, micRationaleBefore)
        micRationaleBefore = false
    }

    @Deprecated("Android's photo picker answers here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        app.getmirza.qalam.OfflinePackSharing.onShareReturned(this, requestCode)
        if (!photo.onActivityResult(requestCode, resultCode, data)) super.onActivityResult(requestCode, resultCode, data)
    }

    /** Under the version line: the found version's download, then «نصب», or the failure with «دوباره» (owner, 3 Dec). */
    private val updateFooter by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL } }
    private var stopWatching: (() -> Unit)? = null

    private fun drawUpdateFooter() {
        updateFooter.removeAllViews()
        val look = KeyboardUpdates.progress?.invoke()?.let(UpdateFooter::look)
        updateFooter.visibility = if (look == null) View.GONE else View.VISIBLE
        look ?: return
        updateFooter.setPadding(0, 0, 0, dp(16))
        updateFooter.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            look.ring?.let { r ->
                addView(app.getmirza.qalam.ProgressRing(this@AccountActivity).apply { percent = r.takeIf { it != UpdateFooter.TURNING } },
                    LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
            }
            look.percent?.let { addView(text(it, MirzaTokens.Type.subtitle2), LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(8) }) }
            addView(text(look.line, MirzaTokens.Type.caption, if (look.failed) MirzaTokens.Accent.error else MirzaTokens.textSecondary).apply {
                gravity = Gravity.CENTER
                // Said once when it changes to done or failed, not at every percent (review of alpha72).
                accessibilityLiveRegion = if (look.ring == null) View.ACCESSIBILITY_LIVE_REGION_POLITE else View.ACCESSIBILITY_LIVE_REGION_NONE
            }, LinearLayout.LayoutParams(WRAP, WRAP))
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        look.ring?.let { r ->
            updateFooter.addView(android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100
                styleMirza()
                isIndeterminate = r == UpdateFooter.TURNING
                if (r != UpdateFooter.TURNING) progress = r.coerceIn(0, 100)
            }, LinearLayout.LayoutParams(MATCH, dp(8)).apply { topMargin = dp(8) })
        }
        look.button?.let { label ->
            updateFooter.addView(textButton(label) {
                if (look.failed) KeyboardUpdates.retry?.invoke(this) else KeyboardUpdates.install?.invoke(this)
            }.apply { setTextColor(MirzaTokens.Accent.primary) }, LinearLayout.LayoutParams(WRAP, WRAP))
        }
    }

    override fun onStart() {
        super.onStart()
        stopWatching = KeyboardUpdates.watch?.invoke { if (!isFinishing) drawUpdateFooter() }
        drawUpdateFooter()
    }

    override fun onStop() {
        stopWatching?.invoke()
        stopWatching = null
        super.onStop()
    }

    override fun onDestroy() {
        offline.destroy()
        fallbackCard.destroy()
        signInPanel?.destroy()
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        /** The privacy policy's text on the site; the stores ask for it to be easy to reach in the app. */
        const val PRIVACY_URL = app.getmirza.qalam.Legal.KEYBOARD_PRIVACY_URL
        /** Android's microphone question asked from the setup line. */
        const val REQ_MIC = 41
        /** Opened to sign in (from «اشتراک‌ها»): the account card is scrolled into view. */
        const val EXTRA_SIGN_IN = "app.getmirza.keyboard.SIGN_IN"
    }
}

/** The switch for keyboard quality counts (off by default; the text says what is sent and how to stop it). */
private fun AccountActivity.qualityCard() = card {
    addView(cardTitle(tr("آمار کیفیت دیکته و تایپ", "Dictation and typing quality counts")))
    addView(ToggleRow(this@qualityCard, tr("فرستادن شمار و زمان", "Send counts and times"),
        tr("شمار و زمان، و ترتیب کلی کارها (نوشتن، فاصله، پاک کردن، دیکته) با فاصله‌ی زمانی تقریبی؛ هرگز حرف‌ها و متن شما و هرگز در کادر رمز. خاموش کنید تا داده‌ی فرستاده‌نشده پاک شود.", "Counts and times, and the rough order of actions (typing, space, delete, dictation) with approximate gaps; never your letters or text, never in password fields. Turning it off deletes unsent data.")).apply {
        isChecked = QualityHub.consentOn(this@qualityCard)
        onChange = { QualityHub.setConsent(this@qualityCard, it) }
    })
}

/** The «تنظیمات دیکته» row's caption names the bubble only in a build that has it (owner, 4 Dec). */
internal fun dictationSettingsCaption(bubble: Boolean): String =
    if (bubble) tr("حباب، مرتب‌سازی متن، دیکته‌ی آفلاین", "Bubble, text cleanup, offline dictation")
    else tr("مرتب‌سازی متن، دیکته‌ی آفلاین، ظاهر کیبورد", "Text cleanup, offline dictation, keyboard look")
