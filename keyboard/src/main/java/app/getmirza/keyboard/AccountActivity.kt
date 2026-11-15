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
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.SignIn
import app.getmirza.qalam.SupportForm
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.rowDivider
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import app.getmirza.qalam.updateCheckRow
import java.util.concurrent.Executors

/**
 * «حساب» (owner, 15 Nov): opened from the account icon on the home page. Who is signed in (or the sign-in button),
 * support (a message to the team, Bale, email), the manual «بررسی به‌روزرسانی», the privacy text and the version.
 * Before this, the account card sat at the bottom of the home page.
 */
class AccountActivity : android.app.Activity() {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-account") }
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private val account by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private var updater: AppUpdater? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        prefs = Prefs(this)
        api = MirzaApi(prefs)
        if (BuildConfig.IN_APP_UPDATE) updater = AppUpdater(this, io, api)

        val page = scrollPage {
            addView(pageHeader(tr("حساب", "Account"), textButton(tr("بستن", "Close")) { finish() }))
            addView(card { addView(account) })
            addView(card {
                addView(cardTitle(tr("پشتیبانی", "Support")))
                addView(SupportForm(this@AccountActivity, api, io).view)
            })
            addView(aboutCard())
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
        Monitoring.screen("keyboard_app_account")
    }

    private fun aboutCard() = card {
        addView(cardTitle(tr("درباره", "About")))
        addView(text(tr("کیبرد صوتی میرزا، نسخهٔ ${app.getmirza.qalam.Dates.persianDigits(BuildConfig.VERSION_NAME)}", "Mirza Voice Keyboard, version ${BuildConfig.VERSION_NAME}"), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
        // The stores update their own apps; only the site and test builds look for a new version themselves.
        updater?.let { u -> addView(updateCheckRow { done -> u.check(manual = true, onDone = done) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) }) }
        addView(rowDivider(this@AccountActivity), LinearLayout.LayoutParams(MATCH, dp(1)).apply { topMargin = dp(8) })
        // The stores ask for the privacy text inside the app, easy to reach (Cafe Bazaar: «حریم خصوصی کاربران»).
        addView(textButton(tr("حریم خصوصی", "Privacy policy")) {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(PRIVACY_URL))) }
        }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
    }

    /** Who is signed in, or the sign-in button; drawn again after a sign-in or sign-out. */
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
            }.apply { setTextColor(MirzaTokens.textSecondary) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        } else {
            account.addView(text(tr("برای تبدیل صدا به متن وارد شوید. دیکتهٔ بدون اینترنت بدون ورود هم کار می‌کند.", "Sign in to turn speech into text. Offline dictation works without signing in."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            // The sign-in page returns to the home page (it owns the sign-in link); this page then closes.
            account.addView(primaryButton(tr("ورود به حساب میرزا", "Sign in to Mirza")) { SignIn.start(this, api) }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
        }
    }

    override fun onResume() {
        super.onResume()
        drawAccount()
        updater?.onResume()
    }

    override fun onPause() {
        updater?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private companion object {
        const val PRIVACY_URL = "https://getmirza.ir/privacy"
    }
}
