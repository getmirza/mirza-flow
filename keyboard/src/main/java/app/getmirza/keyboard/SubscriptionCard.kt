package app.getmirza.keyboard

import android.app.Activity
import android.content.Intent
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
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.util.concurrent.ExecutorService

/** Store builds that sell the subscription inside the app; every other build only shows the hours left. */
private val SELLING_STORES = setOf("bazaar")

/** The purchase screen of the Cafe Bazaar build (src/bazaar); no other build has it. */
private const val BAZAAR_SCREEN = "app.getmirza.keyboard.billing.BazaarSubscriptionActivity"

/**
 * «اشتراک دیکتهٔ آنلاین»: the hours left of the user's subscription and, in the Cafe Bazaar build, the way to buy
 * or restore it (Bazaar's rule: a digital product of the Bazaar build is paid only through Bazaar, never the site).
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
                    runCatching { activity.startActivity(Intent().setClassName(activity, BAZAAR_SCREEN)) }
                },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) },
            )
        }
    }
}

/** «۴ ساعت و ۱۲ دقیقه» from seconds. */
fun hoursLeftText(seconds: Long): String {
    val minutes = (seconds.coerceAtLeast(0) / 60)
    val h = minutes / 60
    val m = minutes % 60
    val text = when {
        h > 0 && m > 0 -> tr("$h ساعت و $m دقیقه", "$h h $m min")
        h > 0 -> tr("$h ساعت", "$h h")
        else -> tr("$m دقیقه", "$m min")
    }
    return Dates.persianDigits(text)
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
