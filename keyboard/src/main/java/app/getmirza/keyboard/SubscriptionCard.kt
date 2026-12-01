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
 * «اشتراک دیکته‌ی آنلاین»: the hours left of the user's subscription and the way to buy it.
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
        addView(activity.cardTitle(tr("اشتراک دیکته‌ی آنلاین", "Online dictation subscription")))
        addView(body)
    }

    /** Shown only to a signed-in user; reads the hours left again. */
    fun refresh() {
        view.visibility = if (api.auth.isSignedIn) android.view.View.VISIBLE else android.view.View.GONE
        if (!api.auth.isSignedIn) return
        if (BuildConfig.STORE == "myket") retryMyketPurchases()
        draw(tr("در حال خواندن…", "Loading…"))
        io.execute {
            val sub = runCatching { api.subscription() }.getOrNull()
            val line = tr("اکنون اشتراک خوانده نمی‌شود.", "The subscription can't be read now.")
            activity.runOnUiThread { if (!activity.isFinishing) draw(line, sub) }
        }
    }

    /** [sub] null: still loading or unreadable; [line] says which. */
    private fun draw(line: String, sub: DictationSubscription? = null) {
        body.removeAllViews()
        if (sub == null) {
            body.addView(activity.text(line, MirzaTokens.Type.body2, MirzaTokens.textSecondary))
        } else {
            // Owner, 22 Nov: "I don't understand how I'm being charged right now." First what pays now, then what
            // is left, then the three rules, then buying.
            trialLine(sub)?.let { body.addView(activity.text(it, MirzaTokens.Type.subtitle1, MirzaTokens.Accent.success)) }
            body.addView(activity.text(nowLine(sub), MirzaTokens.Type.body1, MirzaTokens.textPrimary))
            leftLine(sub)?.let { body.addView(activity.text(it, MirzaTokens.Type.body2, MirzaTokens.textSecondary)) }
            body.addView(
                activity.text(rules(), MirzaTokens.Type.caption, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
            )
            if (BuildConfig.STORE.isEmpty()) {
                body.addView(
                    activity.text(
                        if (sub.active) tr("خرید ساعت بیشتر:", "Buy more hours:") else tr("خرید اشتراک:", "Buy a subscription:"),
                        MirzaTokens.Type.body2, MirzaTokens.textPrimary,
                    ),
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) },
                )
            }
        }
        if (BuildConfig.STORE in SELLING_STORES) {
            body.addView(
                activity.primaryButton(tr("خرید یا بازیابی اشتراک", "Buy or restore a subscription")) { openStoreScreen() },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
            )
        } else if (BuildConfig.STORE.isEmpty()) {
            for (plan in SubscriptionPlans.all) {
                body.addView(
                    activity.secondaryButton(tr("خرید ${plan.label()}", "Buy ${plan.label()}")) { buyOnSite(plan.sku) },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
                )
            }
        }
        addCoinPacks()
    }

    /**
     * «پرداخت به اندازه‌ی مصرف»: coin packs, bought where the build sells: the site's payment page, or the Myket screen
     * (which lists the packs with Myket's own prices). The Bazaar build shows none: its coin purchase is not built yet
     * (Bazaar's consumable check is not confirmed).
     */
    private fun addCoinPacks() {
        when (BuildConfig.STORE) {
            "" -> {
                body.addView(
                    activity.text(tr("پرداخت به اندازه‌ی مصرف:", "Pay as you go:"), MirzaTokens.Type.body2, MirzaTokens.textPrimary),
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) },
                )
                for (pack in CoinPacks.all) {
                    body.addView(
                        activity.secondaryButton(pack.label()) { buyOnSite(pack.sku) },
                        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
                    )
                }
            }
            "myket" -> body.addView(
                activity.secondaryButton(tr("خرید سکه", "Buy coins")) { openStoreScreen() },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) },
            )
        }
    }

    private fun openStoreScreen() {
        val screen = if (BuildConfig.STORE == "myket") MYKET_SCREEN else BAZAAR_SCREEN
        runCatching { activity.startActivity(Intent().setClassName(activity, screen)) }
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

    /** Site build: gets the package's payment link from the shop and opens it in the browser. [sku]: a plan or a coin pack. */
    private fun buyOnSite(sku: String) {
        if (opening) return
        opening = true
        Snack.show(activity, tr("در حال باز کردن صفحه‌ی پرداخت…", "Opening the payment page…"))
        io.execute {
            val link = runCatching { api.keyboardPurchaseLink(sku) }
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

/** The main line while the free week runs (owner, 22 Nov); null otherwise. */
fun trialLine(sub: DictationSubscription): String? =
    if (sub.active && sub.trial) tr("هفته‌ی آزمایشی رایگان شما فعال است.", "Your free one-week trial is active.") else null

/** What pays for an online dictation started now. */
fun nowLine(sub: DictationSubscription): String {
    val max = sub.maxSessions
    return when {
    !sub.active -> tr("اکنون دیکته‌ی آنلاین با سکه حساب می‌شود؛ اشتراک فعالی ندارید.", "Online dictation is paid with coins now; you have no active subscription.")
    max != null && sub.activeSessions >= max ->
        tr("اکنون دیکته‌ی تازه با سکه حساب می‌شود، چون ${Dates.persianDigits(max.toString())} دیکته‌ی هم‌زمان از اشتراک در حال اجراست.", "A new dictation is paid with coins now: $max dictations already run on the subscription.")
    else -> tr("اکنون دیکته‌ی آنلاین از اشتراک کم می‌شود، نه از سکه.", "Online dictation now comes out of your subscription, not your coins.")
    }
}

/** «۴۷ دقیقه باقی مانده، تا ۴ آذر ۱۴۰۵». Null without a subscription. */
fun leftLine(sub: DictationSubscription): String? {
    if (!sub.active) return null
    val until = sub.expiresAt?.let(::endDate)?.let { tr("، تا $it", ", until $it") }.orEmpty()
    return tr("${hoursLeftText(sub.secondsLeft)} باقی مانده$until.", "${hoursLeftText(sub.secondsLeft)} left$until.")
}

/** One short text for the store purchase screens: what pays now and what is left. */
fun describe(sub: DictationSubscription): String = listOfNotNull(nowLine(sub), leftLine(sub)).joinToString("\n")

/** How the time is counted, the same for everyone. */
fun rules(): String = tr("• فقط مدت ضبطِ دیکته‌ی آنلاین کم می‌شود.\n• دیکته‌ی آفلاین (بدون اینترنت) رایگان است.\n• وقتی ساعت‌ها یا مهلت تمام شود، دیکته‌ی آنلاین با سکه حساب می‌شود.", "• Only the recording time of online dictation is counted.\n• Offline dictation (no internet) is free.\n• When the hours or the period run out, online dictation is paid with coins.")

internal fun endDate(iso: String): String? = runCatching {
    val date = runCatching { OffsetDateTime.parse(iso).toLocalDate() }.getOrElse { LocalDateTime.parse(iso).toLocalDate() }
    Dates.fullDate(date, jalali = AppLanguage.isFa)
}.getOrNull()
