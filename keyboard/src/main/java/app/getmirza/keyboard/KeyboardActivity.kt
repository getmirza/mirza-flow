package app.getmirza.keyboard

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.AppUpdater
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.KeyboardScreen
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.OfflineFallbackCard
import app.getmirza.qalam.OnboardingScreen
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.SessionNotice
import app.getmirza.qalam.SignIn
import app.getmirza.qalam.Snack
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import app.getmirza.qalam.UpdateCard
import java.util.concurrent.Executors

/**
 * The keyboard app's home. The first time: the keyboard-first welcome ([OnboardingScreen]). After it: the keyboard
 * page shared with the full app ([KeyboardScreen]): the update card when there is one ([UpdateCard], as in Mirza
 * Qalam), one setup line while something is still off, try it, and recent writing ([RecentWritingsCard]). Every
 * setting is on «تنظیمات» ([AccountActivity]), opened from the account icon (owner, 15 Nov).
 */
class KeyboardActivity : android.app.Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-app") }
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private lateinit var root: FrameLayout
    private lateinit var shell: LinearLayout
    private lateinit var content: FrameLayout
    private var onboarding: OnboardingScreen? = null
    private var keyboardPage: KeyboardScreen? = null
    private var recent: RecentWritingsCard? = null
    /** Test builds update themselves from getmirza.ir/app/beta/keyboard/. */
    private var updater: AppUpdater? = null
    private var appliedDark = false

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        prefs = Prefs(this)
        api = MirzaApi(prefs)
        // The full keyboard's app is its settings, like SwiftKey's (owner, 24 Nov: "the first page with a text box is
        // the wrong page"). The welcome still comes first; a sign-in or payment return is still handled here.
        if (settingsHome && prefs.onboardingCompleted && intent?.data == null) {
            openSettings()
            finish()
            return
        }
        root = FrameLayout(this).apply { setBackgroundColor(MirzaTokens.background) }
        // System bars and the on-screen keyboard: pad the screen so nothing hides under them.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val pad = Insets.max(bars, Insets.of(0, 0, 0, ime.bottom))
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
            WindowInsetsCompat.CONSUMED
        }
        shell = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content = FrameLayout(this)
        shell.addView(content, LinearLayout.LayoutParams(MATCH, 0, 1f))
        root.addView(shell, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        if (!prefs.onboardingCompleted) showOnboarding() else showHome()
        handle(intent)
        if (BuildConfig.IN_APP_UPDATE && KeyboardUpdates.manualCheck == null) updater = AppUpdater(this, io, api, onOffer = { updateCard.showOffer(it) }, onState = { updateCard.showProgress(it) }).also { it.check(manual = false) }
    }

    /** The newer-version card, the same as in Mirza Qalam; kept across rebuilds of the home page. */
    private val updateCard by lazy {
        UpdateCard(this, update = { updater?.updateNow() }, install = { updater?.installNow() }, cancel = { updater?.cancelDownload() })
    }

    // ---- The two views -------------------------------------------------------------------------------

    private fun showOnboarding() {
        val screen = OnboardingScreen(
            this, prefs, api,
            onSignedIn = { afterSignIn(null) },
            askMicrophone = { askMicrophone() },
            onDone = { setUpBubble ->
                prefs.onboardingCompleted = true
                Monitoring.event("onboarding_done", mapOf("signed_in" to api.auth.isSignedIn))
                if (setUpBubble) prefs.bubbleEnabled = true
                onboarding?.destroy()
                onboarding = null
                if (settingsHome) {
                    openSettings()
                    finish()
                } else showHome()
                // The first run tried the keyboard and ended on its closing screen (owner, 3 Dec): home opens with its
                // subscription card in view, no keyboard over it.
                // The bubble needs two Android permissions; the keyboard page lists the missing ones with «اجازه بده».
                if (setUpBubble && !bubbleReady()) Snack.show(this, tr("برای دکمه‌ی شناور، دو اجازه‌ی «نمایش روی برنامه‌ها» و «دسترس‌پذیری» را در صفحه‌ی کیبورد بدهید.", "For the floating button, allow «Display over other apps» and «Accessibility» on the keyboard page."), long = true)
            },
            keyboardApp = true,
            welcomeIcon = R.drawable.ic_keyboard_app_icon,
        )
        // A saved finished step (an older version's «عالی شد!», or the bubble step) ends the run inside the
        // constructor: home is already showing, and no empty onboarding page goes over it (review of alpha53, 1 Dec).
        if (prefs.onboardingCompleted) {
            screen.destroy()
            return
        }
        onboarding = screen
        content.removeAllViews()
        content.addView(screen.view, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun showHome() {
        // Right after the first run ends this is the first time the home page shows: the full keyboard may offer contact names (once).
        content.post { afterHome?.invoke(this) }
        // Order of the page: the update (when there is one), what is still off, try it, recent writing.
        val recentCard = RecentWritingsCard(this, api, io).also { recent = it }.view
        (updateCard.view.parent as? android.view.ViewGroup)?.removeView(updateCard.view)
        // Owner, 3 Dec: the subscription card at the top of the main screen, under the update card when there is one.
        // A session that ends while the status is read: the page (and its account badge) is drawn again, signed out.
        val status = StatusCard(this, prefs, api, io, onSignIn = { openSettings() }, onSignedOut = { showHome() }).also { statusCard = it }
        fallbackCard?.destroy()
        val fallback = OfflineFallbackCard(this, prefs, api, surface = "home").also { fallbackCard = it }
        val top = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            addView(updateCard.view)
            addView(status.view)
            addView(fallback.view)
        }
        val page = KeyboardScreen(this, prefs, api, object : KeyboardScreen.Actions {
            override fun askMicrophone() = this@KeyboardActivity.askMicrophone()
        }, below = recentCard, topCard = top, openSettings = { openSettings() }, micToTry = false, headerEnd = { AccountBadge.create(this, api.auth.isSignedIn, app.getmirza.qalam.shownAccountName(prefs.userDisplayName).orEmpty(), app.getmirza.qalam.ProfilePhotoRow.kept(this)) { openSettings() } })
        keyboardPage = page
        content.removeAllViews()
        content.addView(page.view, FrameLayout.LayoutParams(MATCH, MATCH))
        refresh()
        Monitoring.screen("keyboard_app_home")
    }

    private fun openSettings() = startActivity(Intent(this, AccountActivity::class.java))

    /** The full keyboard (it adds settings pages): its home is the settings page. */
    private val settingsHome get() = app.getmirza.qalam.KeyboardSettingsExtras.sections != null

    /** The subscription card on the home page (the voice keyboard app; the full keyboard's home is Settings). */
    private var statusCard: StatusCard? = null
    private var fallbackCard: OfflineFallbackCard? = null

    private fun refresh() {
        statusCard?.refresh()
        fallbackCard?.refresh()
        keyboardPage?.refresh()
        recent?.refresh()
    }

    // ---- What Android sends --------------------------------------------------------------------------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val uri = intent?.data ?: return
        // The site's payment page sends the buyer back with app.getmirza.keyboard:/paid: show the hours on «تنظیمات».
        if (uri.scheme == "app.getmirza.keyboard" && uri.path == "/paid") {
            intent.data = null
            openSettings()
            // The full keyboard's home is its settings: this page is not left under it.
            if (settingsHome && prefs.onboardingCompleted) finish()
            return
        }
        val done = { error: String? -> main.post { afterSignIn(error) } }
        when {
            SignIn.isCallback(uri) -> {
                intent.data = null // a rebuilt screen must not use the same code twice
                SignIn.finish(uri, prefs, api, { io.execute(it) }) { done(it) }
            }
            SignIn.isTelegramReturn(uri) -> {
                intent.data = null
                SignIn.finishTelegram(uri, prefs, api, { io.execute(it) }) { done(it) }
            }
        }
    }

    private fun afterSignIn(error: String?) {
        if (isDestroyed) return
        // The full keyboard's home is its settings (owner, 16 Dec 2026: after Telegram's sign-in this page showed
        // instead): the sign-in return opens them, and this page closes.
        if (settingsHome && prefs.onboardingCompleted && onboarding == null) {
            android.widget.Toast.makeText(this, error ?: tr("وارد شدید", "Signed in"), android.widget.Toast.LENGTH_LONG).show()
            openSettings()
            finish()
            return
        }
        if (error != null) return Snack.show(this, error, long = true)
        onboarding?.signedIn() ?: run {
            refresh()
            Snack.show(this, tr("وارد شدید", "Signed in"))
        }
    }

    private fun bubbleReady() = android.provider.Settings.canDrawOverlays(this) && app.getmirza.qalam.FlowAccessibilityService.instance != null

    private fun askMicrophone() = requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) { onboarding?.refresh(); refresh(); app.getmirza.qalam.MicPermission.afterResult(this) }
        // «صدای من» on the first run's models page asks for the microphone with its own code.
        app.getmirza.qalam.OwnVoiceRow.onMicAnswer(this, requestCode)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) onboarding?.stopped()
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return // the full keyboard went on to its settings page
        if (Appearance.changed(this, appliedDark)) { recreate(); return }
        if (prefs.onboardingCompleted) SessionNotice.showIfNeeded(this, prefs, api) { afterSignIn(null) }
        if (prefs.onboardingCompleted) afterHome?.invoke(this)
        // Back from Android's settings (keyboard list, overlay, accessibility): show what is now on.
        onboarding?.refresh()
        refresh()
        updater?.onResume()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The «choose keyboard» window closes without leaving this screen; focus coming back is the sign.
        if (hasFocus) { onboarding?.refresh(); keyboardPage?.refresh() }
    }

    override fun onPause() {
        updater?.onPause()
        super.onPause()
        keyboardPage?.onLeave()
    }

    override fun onDestroy() {
        onboarding?.destroy()
        fallbackCard?.destroy()
        keyboardPage?.destroy()
        io.shutdownNow()
        super.onDestroy()
    }

    companion object {
        /** A hook of the full keyboard: runs when the home page is on screen (it offers contact names there, once). */
        @JvmStatic var afterHome: ((android.app.Activity) -> Unit)? = null
        private const val REQ_MIC = 22
    }
}
