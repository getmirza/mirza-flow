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
import app.getmirza.qalam.OfflineCard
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
import java.util.concurrent.Executors

/**
 * The keyboard app's one screen. The first time: the keyboard-first welcome ([OnboardingScreen]). After it: the
 * keyboard page shared with the full app ([KeyboardScreen]: try it, the bubble, the keyboard, cleanup), then recent
 * writing ([RecentWritingsCard]), the account, and the processing mode ([OfflineCard]).
 */
class KeyboardActivity : android.app.Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-app") }
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private lateinit var root: FrameLayout
    private var onboarding: OnboardingScreen? = null
    private var keyboardPage: KeyboardScreen? = null
    private var offline: OfflineCard? = null
    private var recent: RecentWritingsCard? = null
    /** Test builds update themselves from getmirza.ir/app/beta/keyboard/. */
    private var updater: AppUpdater? = null
    private val account by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private var appliedDark = false

    override fun onCreate(savedInstanceState: Bundle?) {
        appliedDark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, appliedDark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        prefs = Prefs(this)
        api = MirzaApi(prefs)
        root = FrameLayout(this).apply { setBackgroundColor(MirzaTokens.background) }
        // System bars and the on-screen keyboard: pad the screen so nothing hides under them.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val pad = Insets.max(bars, Insets.of(0, 0, 0, ime.bottom))
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
            WindowInsetsCompat.CONSUMED
        }
        setContentView(root)
        if (!prefs.onboardingCompleted) showOnboarding() else showHome()
        handle(intent)
        if (BuildConfig.IN_APP_UPDATE) updater = AppUpdater(this, io, api, onState = { showUpdateState(it) }).also { it.check(manual = false) }
    }

    /** A thin bar over the top while an update downloads in the background, ready to install, or failed. Nothing locks. */
    private val updateBanner by lazy {
        android.widget.TextView(this).apply {
            setBackgroundColor(MirzaTokens.paper)
            setTextColor(MirzaTokens.textPrimary)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            visibility = View.GONE
            root.addView(this, FrameLayout.LayoutParams(MATCH, WRAP, android.view.Gravity.TOP))
        }
    }

    private fun showUpdateState(s: app.getmirza.qalam.UpdateDownloads.State) {
        val banner = updateBanner
        when (s.phase) {
            app.getmirza.qalam.UpdateDownloads.Phase.DOWNLOADING -> {
                val shown = s.percent?.toString().orEmpty()
                banner.text = if (s.percent == null) tr("در حال دریافت نسخهٔ تازه", "Downloading the new version") else tr("در حال دریافت نسخهٔ تازه · ${app.getmirza.qalam.Dates.persianDigits(shown)}٪", "Downloading the new version · $shown%")
                banner.setOnClickListener(null)
                banner.visibility = View.VISIBLE
            }
            app.getmirza.qalam.UpdateDownloads.Phase.READY -> {
                banner.text = tr("نسخهٔ تازه آماده است — برای نصب اینجا را بزنید", "The new version is ready — tap here to install")
                banner.setOnClickListener { updater?.installNow() }
                banner.visibility = View.VISIBLE
            }
            app.getmirza.qalam.UpdateDownloads.Phase.FAILED -> {
                banner.text = (s.error ?: tr("دریافت کامل نشد", "The download didn't finish")) + " " + tr("— برای دوباره اینجا را بزنید", "— tap here to retry")
                banner.setOnClickListener { updater?.updateNow() }
                banner.visibility = View.VISIBLE
            }
            else -> banner.visibility = View.GONE
        }
    }

    // ---- The two views -------------------------------------------------------------------------------

    private fun showOnboarding() {
        val screen = OnboardingScreen(
            this, prefs, api,
            onSignIn = { SignIn.start(this, api, it) },
            askMicrophone = { askMicrophone() },
            onDone = { setUpBubble ->
                prefs.onboardingCompleted = true
                Monitoring.event("onboarding_done", mapOf("signed_in" to api.auth.isSignedIn))
                if (setUpBubble) prefs.bubbleEnabled = true
                onboarding?.destroy()
                onboarding = null
                showHome()
                // The bubble needs two Android permissions; the keyboard page lists the missing ones with «اجازه بده».
                if (setUpBubble && !bubbleReady()) Snack.show(this, tr("برای دکمهٔ شناور، دو اجازهٔ «نمایش روی برنامه‌ها» و «دسترس‌پذیری» را در صفحهٔ کیبرد بدهید.", "For the floating button, allow «Display over other apps» and «Accessibility» on the keyboard page."), long = true)
            },
        )
        onboarding = screen
        root.removeAllViews()
        root.addView(screen.view, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun showHome() {
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(RecentWritingsCard(this@KeyboardActivity, api, io).also { recent = it }.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(MirzaTokens.Size.CARD_GAP) })
            addView(card { addView(account) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(MirzaTokens.Size.CARD_GAP) })
            val card = OfflineCard(this@KeyboardActivity, prefs).also { offline = it }
            addView(card.view)
        }
        val page = KeyboardScreen(this, prefs, api, object : KeyboardScreen.Actions {
            override fun askMicrophone() = this@KeyboardActivity.askMicrophone()
        }, below = bottom)
        keyboardPage = page
        root.removeAllViews()
        root.addView(page.view, FrameLayout.LayoutParams(MATCH, MATCH))
        refresh()
        Monitoring.screen("keyboard_app_home")
    }

    /** The account row: who is signed in, or the sign-in button. */
    private fun drawAccount() {
        account.removeAllViews()
        account.addView(cardTitle(tr("حساب میرزا", "Mirza account")))
        if (api.auth.isSignedIn) {
            val name = prefs.userDisplayName.trim().ifEmpty { tr("حساب میرزا", "Mirza account") }
            account.addView(text(tr("وارد شده‌اید: $name", "Signed in: $name"), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            account.addView(textButton(tr("خروج", "Sign out")) {
                api.auth.signOut()
                Monitoring.event("sign_out")
                drawAccount()
                recent?.refresh()
            }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        } else {
            account.addView(text(tr("برای تبدیل صدا به متن وارد شوید. دیکتهٔ بدون اینترنت بدون ورود هم کار می‌کند.", "Sign in to turn speech into text. Offline dictation works without signing in."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            account.addView(primaryButton(tr("ورود به حساب میرزا", "Sign in to Mirza")) { SignIn.start(this, api) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
        // The stores ask for the privacy text inside the app, easy to reach (Cafe Bazaar: «حریم خصوصی کاربران»).
        account.addView(textButton(tr("حریم خصوصی", "Privacy policy")) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY_URL))) }
        }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
    }

    private fun refresh() {
        keyboardPage?.refresh()
        offline?.refresh()
        recent?.refresh()
        if (keyboardPage != null) drawAccount()
    }

    // ---- What Android sends --------------------------------------------------------------------------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val uri = intent?.data ?: return
        if (!SignIn.isCallback(uri)) return
        intent.data = null // a rebuilt screen must not use the same code twice
        SignIn.finish(uri, prefs, api, { io.execute(it) }) { error -> main.post { afterSignIn(error) } }
    }

    private fun afterSignIn(error: String?) {
        if (isDestroyed) return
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
    }

    override fun onResume() {
        super.onResume()
        if (Appearance.changed(this, appliedDark)) { recreate(); return }
        if (prefs.onboardingCompleted) SessionNotice.showIfNeeded(this, prefs, api)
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
        keyboardPage?.destroy()
        offline?.destroy()
        io.shutdownNow()
        super.onDestroy()
    }

    private companion object {
        const val REQ_MIC = 22
        const val PRIVACY_URL = "https://getmirza.ir/privacy"
    }
}
