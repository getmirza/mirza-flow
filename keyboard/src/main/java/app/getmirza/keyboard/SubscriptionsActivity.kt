package app.getmirza.keyboard

import android.os.Bundle
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.OfflineCard
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.pageHeader
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import java.util.concurrent.Executors

/**
 * «اشتراک‌ها» (owner, 1 Dec, flow screen 8): a page of its own, opened from every «دیدن اشتراک‌ها» on Settings and
 * from the keyboard when the gift or the package is used up. As the approved mockup (owner's phone test, 1 Dec: no
 * repeated status, no rules, no coins): what is left now ([GiftCard]), the monthly plans with one «خرید»
 * ([KeyboardPlansCard]), and the free offline dictation as the other way on.
 */
class SubscriptionsActivity : android.app.Activity() {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-subscriptions") }
    private lateinit var status: GiftCard
    private lateinit var offline: OfflineCard
    private var offlineCard: android.view.View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        val prefs = Prefs(this)
        // Seen: Settings stops saying the gift or package ran out (owner, 1 Dec).
        prefs.subscriptionEnded = ""
        val api = MirzaApi(prefs)
        // Signed out: back to Settings, at its sign-in.
        val signIn = {
            startActivity(android.content.Intent(this, AccountActivity::class.java).putExtra(AccountActivity.EXTRA_SIGN_IN, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }
        status = GiftCard(this, prefs, api, io, onSignIn = signIn, onSubscriptionsPage = true)
        val buyPlan = KeyboardPlansCard.defaultBuy(this, api, io)
        // Signed out, «خرید» goes to the sign-in first: the hours are added to an account.
        val plans = KeyboardPlansCard(this) { plan -> if (api.auth.isSignedIn) buyPlan(plan) else signIn() }
        val credit = CustomCreditCard(this, api, io, signedIn = { api.auth.isSignedIn }, onSignIn = signIn)
        offline = OfflineCard(this, prefs, compact = true, modelsAlways = true)
        val page = scrollPage {
            addView(pageHeader(tr("اشتراک‌ها", "Subscriptions"), textButton(tr("بستن", "Close")) { finish() }))
            addView(status.view)
            addView(plans.view)
            // Owner, 20 Dec 2026: below the packages, with a gap.
            addView(credit.view, android.widget.LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
            addView(card {
                offlineCard = this
                // Owner, 3 Dec: the offline models and the online/offline choice, here too.
                addView(cardTitle(tr("مدل‌های آفلاین", "Offline models")))
                addView(text(tr("دیکته‌ی رایگان، بدون اینترنت و روی خود گوشی. کیفیتش از دیکته‌ی آنلاین پایین‌تر است.", "Free dictation, without internet, on the phone itself. Its quality is lower than online dictation."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
                addView(offline.view, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
            })
        }
        val root = FrameLayout(this).apply { setBackgroundColor(MirzaTokens.background) }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        root.addView(page, FrameLayout.LayoutParams(MATCH, MATCH))
        setContentView(root)
        // From the keyboard's «دیکته‌ی آفلاین رایگان» without the engine on the phone: open at its download.
        // The cards above fill in later (the status and the store are read from the network) and push it down, so it
        // is followed each time it moves, until the person touches the page (review, 1 Dec).
        if (intent.getBooleanExtra(app.getmirza.qalam.VoicePanel.EXTRA_OFFLINE, false)) offlineCard?.let { target ->
            var follow = true
            page.setOnTouchListener { _, _ -> follow = false; false }
            target.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> if (follow) page.post { page.smoothScrollTo(0, v.top) } }
            page.post { page.smoothScrollTo(0, target.top) }
        }
        Monitoring.screen("keyboard_subscriptions")
    }

    override fun onResume() {
        super.onResume()
        status.refresh()
        offline.refresh()
    }

    @Deprecated("Android's share sheet answers here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        // «ارسال به گوشی دیگر»: the shared file is removed once the share sheet returns.
        app.getmirza.qalam.OfflinePackSharing.onShareReturned(this, requestCode)
        super.onActivityResult(requestCode, resultCode, data)
    }

    /** «صدای من» on the offline card asks for the microphone. */
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        app.getmirza.qalam.OwnVoiceRow.onMicAnswer(this, requestCode)
    }

    override fun onDestroy() {
        offline.destroy()
        io.shutdownNow()
        super.onDestroy()
    }
}
