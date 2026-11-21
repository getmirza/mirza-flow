package app.getmirza.keyboard

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.widget.LinearLayout
import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.Dates
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.hoursLeftText
import app.getmirza.qalam.Snack
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.secondaryButton
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.concurrent.ExecutorService

/** Store builds that sell the subscription through the store; the site build sells it through the site's gateway. */
private val SELLING_STORES = setOf("bazaar", "myket")

/** Build-specific purchase screens; main code opens them by name and never links either billing library. */
private const val BAZAAR_SCREEN = "app.getmirza.keyboard.billing.BazaarSubscriptionActivity"
private const val MYKET_SCREEN = "app.getmirza.keyboard.billing.MyketSubscriptionActivity"
private const val MYKET_SYNC = "app.getmirza.keyboard.billing.MyketPurchaseSync"

/**
 * «اشتراک دیکتهٔ آنلاین»: the hours left of the user's subscription and the way to buy it.
 * - Cafe Bazaar build: buy or restore through Bazaar (Bazaar's rule: a digital product of the Bazaar build is paid
 *   only through Bazaar, never the site).
 * - Site build (no store): one button per monthly package; it opens the site's payment page in the browser, and the
 *   hours show here when the user comes back (onResume refreshes the card).
 * - Myket build: buy or restore one-off consumable dictation packs through Myket; the shop grants the hours before the
 *   app consumes a purchase.
 */
class SubscriptionCard(private val activity: Activity, private val api: MirzaApi, private val io: ExecutorService) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val view = activity.card {
        addView(activity.cardTitle(tr("اشتراک دیکتهٔ آنلاین", "Online dictation subscription")))
        addView(body)
    }

    /** Shown only to a signed-in user; reads the hours left again. */
    fun refresh() {
        view.visibility = if (api.auth.isSignedIn) android.view.View.VISIBLE else android.view.View.GONE
        if (!api.auth.isSignedIn) return
        if (BuildConfig.STORE == "myket") retryMyketPurchases()
        draw(tr("در حال خواندن…", "Loading…"))
        io.execute {
            val line = runCatching { describe(api.subscription()) }
                .getOrElse { tr("اکنون اشتراک خوانده نمی‌شود.", "The subscription can't be read now.") }
            activity.runOnUiThread { if (!activity.isFinishing) draw(line) }
        }
    }

    private fun draw(line: String) {
        body.removeAllViews()
        body.addView(activity.text(line, MirzaTokens.Type.body2, MirzaTokens.textSecondary))
        if (BuildConfig.STORE in SELLING_STORES) {
            body.addView(
                activity.primaryButton(tr("خرید یا بازیابی اشتراک", "Buy or restore a subscription")) {
                    val screen = if (BuildConfig.STORE == "myket") MYKET_SCREEN else BAZAAR_SCREEN
                    runCatching { activity.startActivity(Intent().setClassName(activity, screen)) }
                },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
            )
        } else if (BuildConfig.STORE.isEmpty()) {
            for (plan in SubscriptionPlans.all) {
                body.addView(
                    activity.secondaryButton(tr("خرید ${plan.label()}", "Buy ${plan.label()}")) { buyOnSite(plan) },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
                )
            }
        }
    }

    private var opening = false

    /** Myket-only restore without a main-source dependency on Myket's billing library. */
    private fun retryMyketPurchases() {
        runCatching {
            Class.forName(MYKET_SYNC).getMethod("start", android.content.Context::class.java)
                .invoke(null, activity.applicationContext)
        }.onFailure {
            api.logTelemetry("myket_purchase_sync_start_failed", mapOf("error" to it.javaClass.simpleName))
        }
    }

    /** Site build: gets the package's payment link from the shop and opens it in the browser. */
    private fun buyOnSite(plan: SubscriptionPlan) {
        if (opening) return
        opening = true
        Snack.show(activity, tr("در حال باز کردن صفحهٔ پرداخت…", "Opening the payment page…"))
        io.execute {
            val link = runCatching { api.keyboardPurchaseLink(plan.sku) }
            activity.runOnUiThread {
                opening = false
                if (activity.isFinishing) return@runOnUiThread
                link.onSuccess { url ->
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                        .onFailure { Snack.show(activity, tr("مرورگری برای پرداخت پیدا نشد.", "No browser to pay in."), long = true) }
                }.onFailure { Snack.show(activity, SubscriptionPlans.siteBuyError(it), long = true) }
            }
        }
    }
}

/** One line about the subscription for the card. */
fun describe(sub: DictationSubscription): String {
    if (!sub.active) return tr("اشتراک فعالی ندارید. دیکتهٔ آنلاین با سکه کار می‌کند.", "No active subscription. Online dictation uses coins.")
    val left = tr("${hoursLeftText(sub.secondsLeft)} دیکتهٔ آنلاین باقی مانده", "${hoursLeftText(sub.secondsLeft)} of online dictation left")
    val until = sub.expiresAt?.let(::endDate)?.let { tr("، تا $it", ", until $it") }.orEmpty()
    val busy = sub.maxSessions?.takeIf { sub.activeSessions >= it }?.let { max ->
        val n = Dates.persianDigits(max.toString())
        tr(". اکنون $n دیکتهٔ هم‌زمان در حال اجراست", ". $n dictations are running now")
    }.orEmpty()
    return "$left$until$busy."
}

private fun endDate(iso: String): String? = runCatching {
    val date = runCatching { OffsetDateTime.parse(iso).toLocalDate() }.getOrElse { LocalDateTime.parse(iso).toLocalDate() }
    Dates.fullDate(date, jalali = AppLanguage.isFa)
}.getOrNull()
