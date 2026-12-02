package app.getmirza.keyboard

import android.app.Activity
import android.content.Intent
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.view.View
import app.getmirza.qalam.Dates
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
import app.getmirza.qalam.styleMirza
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import java.util.concurrent.Executor

/**
 * The card at the top of the keyboard app's settings (owner, 1 Dec, flow screens 7, 7ب and 9): how much online
 * dictation is left and until when, and always the way to «اشتراک‌ها». No purchase button here: buying is on its own
 * page. Ten minutes or a day before the end the card turns orange and the way to the subscriptions becomes a button.
 * Signed out, it says offline dictation is on and offers the gift ([onSignIn]).
 *
 * On «اشتراک‌ها» itself ([onSubscriptionsPage]) the same card is the page's status, as in the approved mockup: «الان»,
 * the name, and what is left.
 *
 * Never empty (owner's phone test, 1 Dec): the last known status shows at once, marked while it is read again; without
 * one a loading line shows; a failed read says so with «دوباره».
 */
class GiftCard(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val io: Executor,
    private val onSignIn: () -> Unit,
    /** On the subscriptions page itself: no way to «اشتراک‌ها» on the card. */
    private val onSubscriptionsPage: Boolean = false,
    /**
     * Settings (owner, 1 Dec): the status goes to the «اشتراک‌ها» row's caption through this, and the card shows only
     * when something needs doing: little left, the gift or package ran out, or offline on while time is left.
     */
    private val onStatus: ((String) -> Unit)? = null,
    /** The session ended while the status was read (the sign-in server refused it): the page draws its account again. */
    private val onSignedOut: () -> Unit = {},
    /** Blocking read of the status; the server's by default. */
    private val fetch: () -> DictationSubscription = { api.subscription() },
) {
    /** The last read failed; Settings' row then tries again instead of opening the page. */
    var failed = false
        private set

    private val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val view: LinearLayout = activity.card { addView(body) }

    fun refresh() {
        if (!api.auth.isSignedIn) return drawSignedOut()
        val cached = readCache()
        if (cached != null) draw(cached, read = true, refreshing = true) else drawLoading()
        io.execute {
            val sub = runCatching { fetch() }
            sub.getOrNull()?.let { new ->
                noteEnded(cached, new)
                writeCache(new)
            }
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                // Signed out while reading (Hamidi, 2 Dec: his account was merged, the server refused the session): the
                // sign-in, not a dead «وضعیت گرفته نشد» under an account that is no longer there.
                if (sub.isFailure && !api.auth.isSignedIn) {
                    drawSignedOut()
                    onSignedOut()
                    return@runOnUiThread
                }
                sub.fold({ draw(it, read = true) }, { draw(cached, read = false) })
            }
        }
    }

    private fun drawSignedOut() {
        failed = false
        reset(warn = false)
        // Signed out, the next step is the sign-in: the card shows on Settings too (Hamidi, 2 Dec).
        if (prefs.sessionEndedNotice) {
            app.getmirza.qalam.FirstRun.of(prefs).deadEnd("session_ended")
            status(tr("نشست شما تمام شد؛ دوباره وارد شوید", "Your session ended; sign in again"), show = true)
            body.addView(activity.text(tr("نشست شما تمام شد؛ دوباره وارد شوید", "Your session ended; sign in again"), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            body.addView(activity.primaryButton(tr("ورود", "Sign in")) { onSignIn() },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
            return
        }
        status(tr("با ورود، یک هفته دیکته‌ی رایگان", "Sign in for a free week of dictation"), show = true)
        val offline = prefs.useOfflineModel && prefs.isOfflineModelDownloaded()
        body.addView(caption(if (offline) tr("دیکته‌ی آفلاین روشن است", "Offline dictation is on") else tr("دیکته‌ی آنلاین", "Online dictation")))
        body.addView(activity.text(tr("برای کیفیت بهتر، یک هفته دیکته‌ی رایگان بگیرید.", "For better quality, get a free week of dictation."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
        body.addView(activity.primaryButton(tr("ورود و گرفتن هدیه", "Sign in and get the gift")) { onSignIn() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        body.addView(subscriptionsLink())
    }

    private fun drawLoading() {
        failed = false // a read is on its way: a tap on the row starts no second one (review of alpha61)
        reset(warn = false)
        status(tr("در حال گرفتن وضعیت…", "Getting your status…"), show = false)
        if (onSubscriptionsPage) body.addView(caption(tr("الان", "Now")))
        body.addView(waitRow(tr("در حال گرفتن وضعیت…", "Getting your status…")))
        body.addView(subscriptionsLink())
    }

    /**
     * [read]: false when the status could not be read now; [sub] is then the last known one, if any.
     * [refreshing]: [sub] is the last known status and is being read again.
     */
    internal fun draw(sub: DictationSubscription?, read: Boolean, refreshing: Boolean = false) {
        lastSub = sub
        lastRead = read
        failed = !read
        if (!read && sub == null) return drawFailed()
        val level = GiftStatus.level(sub, System.currentTimeMillis())
        reset(warn = level == GiftLevel.LOW)
        if ((sub == null || level == GiftLevel.NONE) && onStatus != null) return drawSettingsNone(read)
        if (sub == null || level == GiftLevel.NONE) {
            if (onSubscriptionsPage) {
                body.addView(caption(tr("الان", "Now")))
                body.addView(activity.text(tr("اشتراک ندارید", "No subscription"), MirzaTokens.Type.subtitle1, MirzaTokens.textPrimary))
                body.addView(activity.text(tr("دیکته‌ی آفلاین و تایپ رایگان است.", "Offline dictation and typing are free."), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            } else {
                body.addView(activity.text(tr("اشتراک ندارید. دیکته‌ی آفلاین و تایپ رایگان است.", "No subscription. Offline dictation and typing are free."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
            }
            freshness(read, refreshing)
            body.addView(subscriptionsLink())
            return
        }
        val name = if (sub!!.trial) tr("هدیه‌ی ثبت‌نام", "Sign-up gift") else tr("اشتراک دیکته‌ی آنلاین", "Online dictation subscription")
        val until = sub.expiresAt?.let(::endDate)
        status(
            if (read) tr("$name: ${hoursLeftText(sub.secondsLeft)} مانده", "$name: ${hoursLeftText(sub.secondsLeft)} left") else RETRY_CAPTION,
            show = level == GiftLevel.LOW || prefs.useOfflineModel,
        )
        if (onSubscriptionsPage) {
            body.addView(caption(if (level == GiftLevel.LOW) ending(sub) else tr("الان", "Now"), if (level == GiftLevel.LOW) MirzaTokens.Accent.warning else MirzaTokens.textSecondary))
            body.addView(activity.text(name, MirzaTokens.Type.subtitle1, MirzaTokens.textPrimary))
            val left = tr("${hoursLeftText(sub.secondsLeft)} مانده", "${hoursLeftText(sub.secondsLeft)} left") +
                (until?.let { tr("، تا $it", ", until $it") } ?: "")
            body.addView(activity.text(left, MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        } else {
            body.addView(if (level == GiftLevel.LOW) caption(ending(sub), MirzaTokens.Accent.warning) else caption(name))
            body.addView(activity.text(tr("${hoursLeftText(sub.secondsLeft)} مانده", "${hoursLeftText(sub.secondsLeft)} left"), MirzaTokens.Type.h4))
            // The gift is one hour (shop's keyboard trial); a package's own size is not sent, so only the gift has a bar.
            if (sub.trial) body.addView(bar(sub.secondsLeft, GIFT_SECONDS, level == GiftLevel.LOW), LinearLayout.LayoutParams(MATCH, activity.dp(6)).apply { topMargin = activity.dp(6) })
            until?.let { body.addView(activity.text(tr("تا $it", "until $it"), MirzaTokens.Type.caption, MirzaTokens.textSecondary), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) }) }
        }
        freshness(read, refreshing)
        // Offline chosen when the time ran out stays on after a purchase, and the paid time would go unused (review,
        // 1 Dec, finding 2). Say so, with one tap back; never switch by itself.
        if (prefs.useOfflineModel) {
            body.addView(activity.text(tr("دیکته‌ی آفلاین روشن است", "Offline dictation is on"), MirzaTokens.Type.body2, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
            body.addView(linkButton(tr("برگشت به آنلاین", "Back to online")) {
                prefs.useOfflineModel = false
                app.getmirza.qalam.Monitoring.event("gift_card_back_online")
                draw(lastSub, lastRead)
            })
        }
        if (level == GiftLevel.LOW && !onSubscriptionsPage) {
            body.addView(activity.primaryButton(tr("دیدن اشتراک‌ها", "See subscriptions")) { openSubscriptions() },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
        } else body.addView(subscriptionsLink())
    }

    private fun drawFailed() {
        reset(warn = false)
        // Never a dead row: the caption says how to try again, and the card shows its «دوباره» (Hamidi, 2 Dec).
        app.getmirza.qalam.FirstRun.of(prefs).deadEnd("settings_status_failed")
        status(RETRY_CAPTION, show = true)
        if (onSubscriptionsPage) body.addView(caption(tr("الان", "Now")))
        freshness(read = false, refreshing = false)
        body.addView(subscriptionsLink())
    }

    /** Under a status: «در حال به‌روز کردن…» while the last known one is read again, or the failure with «دوباره». */
    private fun freshness(read: Boolean, refreshing: Boolean) {
        if (refreshing) body.addView(waitRow(tr("در حال به‌روز کردن…", "Updating…")))
        else if (!read) {
            body.addView(activity.text(tr("وضعیت گرفته نشد", "Couldn't get your status"), MirzaTokens.Type.body2, MirzaTokens.textSecondary),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) })
            body.addView(linkButton(tr("دوباره", "Try again")) { refresh() })
        }
    }

    /** Settings: the row's caption, and whether the card shows (only when something needs doing). */
    private fun status(caption: String, show: Boolean) {
        val report = onStatus ?: return
        report(Dates.persianDigits(caption))
        view.visibility = if (show) View.VISIBLE else View.GONE
    }

    /** Settings with no gift or package: no card, unless one ran out since it was last seen (until «اشتراک‌ها» opens). */
    private fun drawSettingsNone(read: Boolean) {
        val ended = prefs.subscriptionEnded
        status(if (read) tr("اشتراک ندارید", "No subscription") else RETRY_CAPTION, show = ended.isNotEmpty() || !read)
        if (ended.isEmpty()) {
            // Not read now: the card shows its «دوباره», never a dead row (Hamidi, 2 Dec).
            if (!read) freshness(read = false, refreshing = false)
            return
        }
        view.background = UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD), MirzaTokens.warning.main, activity.dp(1))
        body.addView(caption(if (ended == "gift") tr("هدیه تمام شد", "Your gift is used up") else tr("اشتراک تمام شد", "Your subscription is used up"), MirzaTokens.Accent.warning))
        body.addView(activity.text(tr("می‌توانید اشتراک بگیرید، یا با دیکته‌ی آفلاین رایگان ادامه دهید.", "You can subscribe, or go on with free offline dictation."), MirzaTokens.Type.body2, MirzaTokens.textSecondary))
        body.addView(activity.primaryButton(tr("دیدن اشتراک‌ها", "See subscriptions")) { openSubscriptions() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(12) })
    }

    /** Remembers that the gift or a package ran out since the last read, so Settings can say so once. */
    private fun noteEnded(before: DictationSubscription?, now: DictationSubscription) {
        val wasOn = before != null && GiftStatus.level(before, System.currentTimeMillis()) != GiftLevel.NONE
        val isOn = GiftStatus.level(now, System.currentTimeMillis()) != GiftLevel.NONE
        if (isOn) prefs.subscriptionEnded = ""
        else if (wasOn) prefs.subscriptionEnded = if (before!!.trial) "gift" else "plan"
    }

    private fun ending(sub: DictationSubscription) =
        if (sub.trial) tr("هدیه رو به تمام شدن است", "Your gift is running out") else tr("اشتراک رو به تمام شدن است", "Your subscription is running out")

    private var lastSub: DictationSubscription? = null
    private var lastRead = false

    private fun readCache(): DictationSubscription? {
        val raw = prefs.subscriptionCache
        val user = raw.substringBefore('\n', "")
        if (user.isEmpty() || user != prefs.userId) return null
        return runCatching { DictationSubscription.parse(raw.substringAfter('\n')) }.getOrNull()
    }

    private fun writeCache(sub: DictationSubscription) {
        if (prefs.userId.isNotEmpty()) prefs.subscriptionCache = prefs.userId + "\n" + sub.toJson()
    }

    private fun reset(warn: Boolean) {
        body.removeAllViews()
        view.background = if (warn) UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD), MirzaTokens.warning.main, activity.dp(1))
        else UiStyle.rect(MirzaTokens.paper, activity.dp(MirzaTokens.Radius.CARD))
    }

    private fun caption(label: String, color: Int = MirzaTokens.textSecondary) = activity.text(label, MirzaTokens.Type.subtitle2, color)

    /** A small turning circle and a short caption: the card is waiting for the server. */
    private fun waitRow(label: String) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(ProgressBar(activity).apply { isIndeterminate = true; styleMirza() }, LinearLayout.LayoutParams(activity.dp(16), activity.dp(16)))
        addView(activity.text(label, MirzaTokens.Type.caption, MirzaTokens.textSecondary),
            LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = activity.dp(8) })
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(4) }
    }

    private fun linkButton(label: String, onClick: () -> Unit) = activity.textButton(label) { onClick() }.apply {
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, 0)
        layoutParams = LinearLayout.LayoutParams(WRAP, WRAP)
    }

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
        /** The «اشتراک‌ها» row when the status could not be read: what to do, not only what failed. */
        val RETRY_CAPTION: String get() = tr("وضعیت گرفته نشد؛ برای دوباره بزنید", "Couldn't get your status; tap to try again")
        const val GIFT_SECONDS = 3600L
    }
}
