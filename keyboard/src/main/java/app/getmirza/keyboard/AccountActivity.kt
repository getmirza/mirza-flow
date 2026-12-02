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
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.Icon
import app.getmirza.qalam.IconView
import app.getmirza.qalam.KeyboardSettingsCard
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.SettingsSection
import app.getmirza.qalam.pressable
import app.getmirza.qalam.OfflineCard
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.ProfilePhotoRow
import app.getmirza.qalam.SignInPanel
import app.getmirza.qalam.SupportForm
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.rowDivider
import app.getmirza.qalam.scrollPage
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
    private lateinit var subscription: SubscriptionCard
    /** The full keyboard's settings (owner, 1 Dec): the gift card on top, buying on its own page. */
    private lateinit var gift: GiftCard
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
        settings = KeyboardSettingsCard(this, prefs, moreSettings = offline.view)
        subscription = SubscriptionCard(this, api, io)
        gift = GiftCard(this, prefs, api, io, onSignIn = { showSignIn() }, onStatus = { giftCaption = it; refreshCaptions() },
            onSignedOut = { drawAccount() })
        if (BuildConfig.IN_APP_UPDATE && KeyboardUpdates.manualCheck == null) updater = AppUpdater(this, io, api)
        supportForm = SupportForm(this, api, io)
        val support = card {
            addView(cardTitle(tr("پشتیبانی", "Support")))
            addView(supportForm.view)
            addView(rowDivider(this@AccountActivity), LinearLayout.LayoutParams(MATCH, dp(1)).apply { topMargin = dp(12) })
            DiagnosticLogRows.addTo(this, this@AccountActivity, prefs, "$packageName.logs", tr("کیبرد صوتی فارسی میرزا ${BuildConfig.VERSION_NAME}", "Mirza Persian Voice Keyboard ${BuildConfig.VERSION_NAME}"))
        }
        val extras = KeyboardSettingsExtras.sections?.invoke(this)
        // The full keyboard has many settings: a list of pages first, each opening on its own (owner, 24 Nov, like
        // Samsung's and SwiftKey's). The voice keyboard keeps everything on one page.
        // «اشتراک‌ها» first, with the status as its caption (owner, 1 Dec): the card on top only when something needs doing.
        // A status that could not be read: the row tries again instead of opening a page (Hamidi, 2 Dec).
        val subscriptions = SettingsSection(tr("اشتراک‌ها", "Subscriptions"), "", null, liveCaption = { giftCaption }) {
            if (gift.failed) gift.refresh() else startActivity(Intent(this, SubscriptionsActivity::class.java))
        }
        // The keyboard's own rows first, the main path; «اشتراک‌ها» after them (Hamidi, 2 Dec: a status row first, with
        // nothing to do, broke the path).
        val sections = extras?.let {
            it + subscriptions + SettingsSection(tr("دیکته", "Dictation"), tr("حباب، مرتب‌سازی متن، ظاهر، پردازش", "Bubble, text cleanup, look, processing"), settings.view) +
                SettingsSection(tr("سابقه‌ی دیکته", "Dictation history"), tr("نوشته‌هایی که با صدا نوشته‌اید", "What you wrote by voice"), null) {
                    startActivity(Intent(this, WritingsActivity::class.java))
                } +
                SettingsSection(tr("پشتیبانی", "Support"), tr("پیام به تیم میرزا", "Message the Mirza team"), support).also { supportSection = it }
        }
        mainPage = scrollPage {
            // The keyboard apps (owner, 1 Dec): the account icon where «بستن» was; Back closes Settings.
            addView(pageHeader(tr("تنظیمات", "Settings"), if (sections != null) accountSlot else textButton(tr("بستن", "Close")) { finish() }))
            // The full keyboard's app opens here: while the keyboard is not on or not chosen, say so first.
            if (sections != null) addView(setupRow)
            if (sections == null) {
                addView(accountCard)
                addView(subscription.view)
                addView(settings.view)
                addView(support)
            } else {
                // The full keyboard (owner, 1 Dec): a card on top only when something needs doing, then the list,
                // «اشتراک‌ها» first; the account is behind the icon at the top; no purchase button on this page.
                addView(topCards)
                addView(gift.view)
                addView(card(padV = 4) {
                    sections.forEachIndexed { i, section ->
                        if (i > 0) addView(rowDivider(this@AccountActivity))
                        addView(sectionRow(section))
                    }
                })
            }
            addView(privacyButton())
            val ownCheck = KeyboardUpdates.manualCheck?.let { c -> { done: () -> Unit -> c(this@AccountActivity, done) } }
            addView(versionBlock(BuildConfig.VERSION_NAME, ownCheck ?: updater?.let { u -> { done: () -> Unit -> u.check(manual = true, onDone = done) } }))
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

    /** The «اشتراک‌ها» row's caption, from [gift]. */
    private var giftCaption = ""

    /** The account icon at the top of the keyboard apps' Settings, drawn again with the account. */
    private val accountSlot by lazy { FrameLayout(this) }

    private fun drawAccountButton() {
        accountSlot.removeAllViews()
        val badge = AccountBadge.create(this, api.auth.isSignedIn, prefs.userDisplayName, app.getmirza.qalam.ProfilePhotoRow.kept(this)) { openAccount() }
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
    }

    /** «کیبرد میرزا روشن نیست»: one line, a tap fixes it; hidden once the keyboard is on and chosen. */
    private val setupText by lazy { text("", MirzaTokens.Type.body2).apply { maxLines = 3 } }
    private val setupRow by lazy {
        card(padV = 12) {
            isClickable = true
            foreground = pressable(this@AccountActivity)
            setOnClickListener { settings.fixMissing { requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), REQ_MIC) } }
            addView(setupText)
        }
    }

    private fun refreshSetup() {
        val missing = settings.missing()
        setupRow.visibility = if (missing == null) View.GONE else View.VISIBLE
        setupText.text = missing.orEmpty()
    }

    /** Each settings page's caption on the list, read again when the list shows (a page can change what it names). */
    private val sectionCaptions = mutableListOf<Pair<SettingsSection, android.widget.TextView>>()

    private fun refreshCaptions() = sectionCaptions.forEach { (section, view) -> view.text = section.caption }

    /** A row of the first settings page: the page's name, what is on it, and an arrow. */
    private fun sectionRow(section: SettingsSection) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(MirzaTokens.Size.LIST_ROW)
        isClickable = true
        background = pressable(this@AccountActivity)
        setOnClickListener { section.open?.invoke() ?: openSection(section) }
        addView(LinearLayout(this@AccountActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            addView(text(section.title, MirzaTokens.Type.body1))
            addView(text(section.caption, MirzaTokens.Type.caption, MirzaTokens.textSecondary).also { sectionCaptions += section to it })
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(IconView(this@AccountActivity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(dp(20), dp(20)))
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
        refreshCaptions()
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
            val name = prefs.userDisplayName.trim().ifEmpty { tr("حساب میرزا", "Mirza account") }
            account.addView(text(tr("وارد شده‌اید: $name", "Signed in: $name"), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            photo.refresh()
            account.addView(photo.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(12) })
            account.addView(textButton(tr("خروج", "Sign out")) {
                api.auth.signOut()
                Monitoring.event("sign_out")
                drawAccount()
                // The gift card showed this account's time left (review, 1 Dec, finding 7).
                if (KeyboardSettingsExtras.sections != null) gift.refresh() else subscription.refresh()
            }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        } else {
            account.addView(text(tr("برای تبدیل صدا به متن وارد شوید. دیکته‌ی بدون اینترنت بدون ورود هم کار می‌کند.", "Sign in to turn speech into text. Offline dictation works without signing in."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            // Kept while the page is only drawn again, so a phone number typed here stays.
            val panel = signInPanel ?: SignInPanel(this, prefs, api, onSignedIn = { drawAccount(); subscription.refresh(); gift.refresh() }).also { signInPanel = it }
            account.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from Android's settings (keyboard list, overlay, accessibility): show what is now on.
        drawAccount()
        if (KeyboardSettingsExtras.sections != null) {
            gift.refresh()
            topCards.removeAllViews()
            KeyboardSettingsExtras.topCard?.invoke(this) { topCards.removeAllViews() }?.let { topCards.addView(it) }
        } else subscription.refresh()
        settings.refresh()
        offline.refresh()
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

    override fun onDestroy() {
        offline.destroy()
        signInPanel?.destroy()
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        private const val PRIVACY_URL = "https://getmirza.ir/privacy"
        /** Android's microphone question asked from the setup line. */
        const val REQ_MIC = 41
        /** Opened to sign in (from «اشتراک‌ها»): the account card is scrolled into view. */
        const val EXTRA_SIGN_IN = "app.getmirza.keyboard.SIGN_IN"
    }
}
