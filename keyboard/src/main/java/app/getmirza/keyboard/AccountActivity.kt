package app.getmirza.keyboard

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.AppUpdater
import app.getmirza.qalam.DiagnosticLogRows
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.KeyboardSettingsCard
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
    /** Test builds look for a new version here too («بررسی به‌روزرسانی»); the stores update their own apps. */
    private var updater: AppUpdater? = null
    /** The three sign-in choices, while signed out. */
    private var signInPanel: SignInPanel? = null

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
        if (BuildConfig.IN_APP_UPDATE) updater = AppUpdater(this, io, api)
        val page = scrollPage {
            addView(pageHeader(tr("تنظیمات", "Settings"), textButton(tr("بستن", "Close")) { finish() }))
            addView(card { addView(account) })
            addView(subscription.view)
            addView(settings.view)
            addView(card {
                addView(cardTitle(tr("پشتیبانی", "Support")))
                addView(SupportForm(this@AccountActivity, api, io).view)
                addView(rowDivider(this@AccountActivity), LinearLayout.LayoutParams(MATCH, dp(1)).apply { topMargin = dp(12) })
                DiagnosticLogRows.addTo(this, this@AccountActivity, prefs, "$packageName.logs", tr("کیبرد صوتی فارسی میرزا ${BuildConfig.VERSION_NAME}", "Mirza Persian Voice Keyboard ${BuildConfig.VERSION_NAME}"))
            })
            addView(privacyButton())
            addView(versionBlock(BuildConfig.VERSION_NAME, updater?.let { u -> { done: () -> Unit -> u.check(manual = true, onDone = done) } }))
        }
        val root = FrameLayout(this).apply { setBackgroundColor(MirzaTokens.background) }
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
        Monitoring.screen("keyboard_app_settings")
    }

    /** The stores ask for the privacy text inside the app, easy to reach (Cafe Bazaar: «حریم خصوصی کاربران»). */
    private fun privacyButton() = textButton(tr("حریم خصوصی", "Privacy policy")) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY_URL))) }
    }.apply { setTextColor(MirzaTokens.textSecondary); gravity = Gravity.CENTER }

    /** Who is signed in, or the sign-in button; drawn again after a sign-in or sign-out. */
    private fun drawAccount() {
        account.removeAllViews()
        account.addView(cardTitle(tr("حساب میرزا", "Mirza account")))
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
            }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        } else {
            account.addView(text(tr("برای تبدیل صدا به متن وارد شوید. دیکتهٔ بدون اینترنت بدون ورود هم کار می‌کند.", "Sign in to turn speech into text. Offline dictation works without signing in."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            // Kept while the page is only drawn again, so a phone number typed here stays.
            val panel = signInPanel ?: SignInPanel(this, prefs, api, onSignedIn = { drawAccount(); subscription.refresh() }).also { signInPanel = it }
            account.addView(panel.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from Android's settings (keyboard list, overlay, accessibility): show what is now on.
        drawAccount()
        subscription.refresh()
        settings.refresh()
        offline.refresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // The «choose keyboard» window closes without leaving this screen; focus coming back is the sign.
        if (hasFocus) settings.refresh()
    }

    @Deprecated("Android's photo picker answers here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (!photo.onActivityResult(requestCode, resultCode, data)) super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        offline.destroy()
        signInPanel?.destroy()
        io.shutdownNow()
        super.onDestroy()
    }

    private companion object {
        const val PRIVACY_URL = "https://getmirza.ir/privacy"
    }
}
