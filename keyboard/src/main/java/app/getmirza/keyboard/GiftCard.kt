package app.getmirza.keyboard

import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.GiftLevel
import app.getmirza.qalam.GiftStatus
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.UiStyle
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.dp
import app.getmirza.qalam.hoursLeftText
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import java.util.concurrent.ExecutorService

/**
 * The card at the top of the keyboard app's settings (owner, 1 Dec, flow screens 7, 7ب and 9): how much online
 * dictation is left and until when, and always the way to «اشتراک‌ها». No purchase button here: buying is on its own
 * page. Ten minutes or a day before the end the card turns orange and the way to the subscriptions becomes a button.
 * Signed out, it says offline dictation is on and offers the gift ([onSignIn]).
 */
class GiftCard(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val io: ExecutorService,
    private val onSignIn: () -> Unit,
    /** On the subscriptions page itself: no way to «اشتراک‌ها» on the card. */
    private val onSubscriptionsPage: Boolean = false,
) {
    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val view: LinearLayout = activity.card { addView(body) }

    fun refresh() {
        if (!api.auth.isSignedIn) return drawSignedOut()
        io.execute {
            val sub = runCatching { api.subscription() }
            activity.runOnUiThread { if (!activity.isFinishing) draw(sub.getOrNull(), sub.isSuccess) }
        }
    }

    private fun drawSignedOut() {
        reset(warn = false)
        val offline = prefs.useOfflineModel && prefs.isOfflineModelDownloaded()
        body.addView(caption(if (offline) tr("دیکته‌ی آفلاین روشن است", "Offline dictation is on") else tr("دیکته‌ی آنلاین", "Online dictation")))
        body.addView(activity.text(tr("برای کیفیت بهتر، یک هفته دیکته‌ی رایگان بگیرید.", "For better quality, get a free week of dictation."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
        body.addView(activity.primaryButton(tr("ورود و گرفتن هدیه", "Sign in and get the gift")) { onSignIn() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        body.addView(subscriptionsLink())
    }

    /** [read]: false when the subscription could not be read now. */
    internal fun draw(sub: DictationSubscription?, read: Boolean) {
        lastSub = sub
        lastRead = read
        val level = GiftStatus.level(sub, System.currentTimeMillis())
        reset(warn = level == GiftLevel.LOW)
        if (!read) {
            body.addView(caption(tr("دیکته‌ی آنلاین", "Online dictation")))
            body.addView(activity.text(tr("اکنون اشتراک خوانده نمی‌شود.", "The subscription can't be read now."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            body.addView(subscriptionsLink())
            return
        }
        if (sub == null || level == GiftLevel.NONE) {
            body.addView(caption(tr("دیکته‌ی آنلاین", "Online dictation")))
            body.addView(activity.text(tr("اشتراک فعالی ندارید. دیکته‌ی آفلاین و تایپ رایگان است.", "You have no active subscription. Offline dictation and typing are free."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            body.addView(subscriptionsLink())
            return
        }
        val name = if (sub.trial) tr("هدیه‌ی ثبت‌نام", "Sign-up gift") else tr("اشتراک دیکته‌ی آنلاین", "Online dictation subscription")
        if (level == GiftLevel.LOW) {
            val ending = if (sub.trial) tr("هدیه رو به تمام شدن است", "Your gift is running out") else tr("اشتراک رو به تمام شدن است", "Your subscription is running out")
            body.addView(caption(ending, MirzaTokens.Accent.warning))
        } else body.addView(caption(name))
        body.addView(activity.text(tr("${hoursLeftText(sub.secondsLeft)} مانده", "${hoursLeftText(sub.secondsLeft)} left"), MirzaTokens.Type.h4))
        // The gift is one hour (shop's keyboard trial); a package's own size is not sent, so only the gift has a bar.
        if (sub.trial) body.addView(bar(sub.secondsLeft, GIFT_SECONDS, level == GiftLevel.LOW), LinearLayout.LayoutParams(MATCH, activity.dp(6)).apply { topMargin = activity.dp(6) })
        sub.expiresAt?.let(::endDate)?.let { body.addView(activity.text(tr("تا $it", "until $it"), MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) }) }
        // Offline chosen when the time ran out stays on after a purchase, and the paid time would go unused (review,
        // 1 Dec, finding 2). Say so, with one tap back; never switch by itself.
        if (prefs.useOfflineModel) {
            body.addView(activity.text(tr("دیکته‌ی آفلاین روشن است", "Offline dictation is on"), MirzaTokens.Type.body2, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
            body.addView(activity.textButton(tr("برگشت به آنلاین", "Back to online")) {
                prefs.useOfflineModel = false
                app.getmirza.qalam.Monitoring.event("gift_card_back_online")
                draw(lastSub, lastRead)
            }.apply {
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(0, 0, 0, 0)
            }, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        if (level == GiftLevel.LOW && !onSubscriptionsPage) {
            body.addView(activity.primaryButton(tr("دیدن اشتراک‌ها", "See subscriptions")) { openSubscriptions() },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        } else body.addView(subscriptionsLink())
    }

    private var lastSub: DictationSubscription? = null
    private var lastRead = false

    private fun reset(warn: Boolean) {
        body.removeAllViews()
        view.background = if (warn) UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD), MirzaTokens.warning.main, activity.dp(1))
        else UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD))
    }

    private fun caption(label: String, color: Int = MirzaTokens.textSecondary) = activity.text(label, MirzaTokens.Type.subtitle2, color)

    private fun subscriptionsLink(): android.view.View = if (onSubscriptionsPage) android.view.View(activity) else activity.textButton(tr("دیدن اشتراک‌ها", "See subscriptions")) { openSubscriptions() }.apply {
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, 0)
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = activity.dp(4) }
    }

    private fun bar(left: Long, total: Long, warn: Boolean) = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = total.toInt()
        progress = left.coerceIn(0, total).toInt()
        progressTintList = android.content.res.ColorStateList.valueOf(if (warn) MirzaTokens.warning.main else MirzaTokens.Accent.primary)
        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.neutral)
    }

    private fun openSubscriptions() {
        activity.startActivity(Intent(activity, SubscriptionsActivity::class.java))
    }

    private companion object {
        const val GIFT_SECONDS = 3600L
    }
}
