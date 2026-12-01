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
import app.getmirza.qalam.rowDivider
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import java.util.concurrent.Executors

/**
 * «اشتراک‌ها» (owner, 1 Dec, flow screen 8): a page of its own, opened from every «دیدن اشتراک‌ها» on Settings and
 * from the keyboard when the gift or the package is used up. What is left now, the monthly plans, buying through the
 * build's store ([SubscriptionCard]), and the free offline dictation as the other way on.
 */
class SubscriptionsActivity : android.app.Activity() {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-subscriptions") }
    private lateinit var status: GiftCard
    private lateinit var buy: SubscriptionCard
    private lateinit var offline: OfflineCard
    private var offlineCard: android.view.View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        val prefs = Prefs(this)
        val api = MirzaApi(prefs)
        // Signed out: back to Settings, at its sign-in.
        status = GiftCard(this, prefs, api, io, onSignIn = {
            startActivity(android.content.Intent(this, AccountActivity::class.java).putExtra(AccountActivity.EXTRA_SIGN_IN, true)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
            finish()
        }, onSubscriptionsPage = true)
        buy = SubscriptionCard(this, api, io)
        offline = OfflineCard(this, prefs, compact = true)
        val page = scrollPage {
            addView(pageHeader(tr("اشتراک‌ها", "Subscriptions"), textButton(tr("بستن", "Close")) { finish() }))
            addView(status.view)
            addView(card {
                addView(cardTitle(tr("دیکته‌ی آنلاین، ماهانه", "Online dictation, monthly")))
                // The site build's purchase card names each plan on its own button (review, 1 Dec): no second list.
                if (BuildConfig.STORE.isNotEmpty()) SubscriptionPlans.all.forEachIndexed { i, plan ->
                    if (i > 0) addView(rowDivider(this@SubscriptionsActivity))
                    addView(text(plan.label(), MirzaTokens.Type.body1), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8); bottomMargin = dp(8) })
                }
                addView(text(storeLine(), MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(4) })
            })
            addView(buy.view)
            addView(card {
                offlineCard = this
                addView(cardTitle(tr("دیکته‌ی آفلاین رایگان", "Free offline dictation")))
                addView(text(tr("بدون اینترنت و بدون اشتراک، روی خود گوشی. کیفیتش از دیکته‌ی آنلاین پایین‌تر است.", "No internet and no subscription, on the phone itself. Its quality is lower than online dictation."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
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

    /** Where the plans are paid: the build's store, or the site's payment page. */
    private fun storeLine() = when (BuildConfig.STORE) {
        "bazaar" -> tr("پرداخت با کافه‌بازار. دیکته‌ی آفلاین و تایپ همیشه رایگان است.", "Paid through Cafe Bazaar. Offline dictation and typing are always free.")
        "myket" -> tr("پرداخت با مایکت. دیکته‌ی آفلاین و تایپ همیشه رایگان است.", "Paid through Myket. Offline dictation and typing are always free.")
        else -> tr("پرداخت در صفحه‌ی امن میرزا. دیکته‌ی آفلاین و تایپ همیشه رایگان است.", "Paid on Mirza's secure page. Offline dictation and typing are always free.")
    }

    override fun onResume() {
        super.onResume()
        status.refresh()
        buy.refresh()
        offline.refresh()
    }

    override fun onDestroy() {
        offline.destroy()
        io.shutdownNow()
        super.onDestroy()
    }
}
