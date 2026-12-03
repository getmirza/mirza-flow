package app.getmirza.keyboard

import app.getmirza.qalam.Dates
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.GiftLevel
import app.getmirza.qalam.GiftStatus
import app.getmirza.qalam.hoursLeftText
import app.getmirza.qalam.tr

/** What the subscription card at the top of the main screen is showing. */
enum class StatusKind { SIGNED_OUT, SESSION_ENDED, LOADING, FAILED, NONE, ENDED, ACTIVE, LOW }

/** The card's one action (owner, 3 Dec): sign in, buy, renew, see details, or read the status again. */
enum class StatusAction { SIGN_IN, BUY, RENEW, DETAILS, RETRY }

/**
 * The card's content, worked out without views. [amount] is the time left, [progress] what is left of the period
 * (0..1) when its size is known (the gift's hour; a plan's size is not sent), [until] the end date, [note] a line under
 * it (updating, could not update, what is free), [warn] the warning colour (always with words, never colour alone).
 */
data class StatusFace(
    val kind: StatusKind,
    val title: String,
    val amount: String?,
    val progress: Float?,
    val until: String?,
    val note: String?,
    val action: StatusAction,
    val warn: Boolean,
)

/**
 * The subscription card at the top of the main screen (owner, 3 Dec; replaces the 1 Dec rule of a status only as the
 * «اشتراک‌ها» row's caption and a card only when something needs doing). Plain logic: StatusCardModelTest.
 */
object StatusCardModel {
    /** The sign-up gift is one hour (the shop's keyboard trial). */
    const val GIFT_SECONDS = 3600L

    /**
     * [sub]: the status read now, or the last known one while [refreshing] (being read again) or after a failed read
     * ([read] false). [ended]: "gift" or "plan" when one ran out since it was last seen, else "".
     */
    fun face(
        signedIn: Boolean,
        sessionEnded: Boolean,
        sub: DictationSubscription?,
        read: Boolean,
        refreshing: Boolean,
        ended: String,
        nowMs: Long,
    ): StatusFace {
        if (!signedIn) {
            return if (sessionEnded) {
                StatusFace(StatusKind.SESSION_ENDED, tr("نشست شما تمام شد", "Your session ended"), null, null, null,
                    tr("دوباره وارد شوید تا دیکته‌ی آنلاین ادامه پیدا کند.", "Sign in again to go on with online dictation."), StatusAction.SIGN_IN, false)
            } else {
                StatusFace(StatusKind.SIGNED_OUT, tr("یک هفته دیکته‌ی آنلاین رایگان", "A free week of online dictation"), null, null, null,
                    tr("با ورود، هدیه‌ی ثبت‌نام را بگیرید. دیکته‌ی آفلاین بدون ورود هم کار می‌کند.", "Sign in to get the sign-up gift. Offline dictation works without signing in."),
                    StatusAction.SIGN_IN, false)
            }
        }
        val note = when {
            refreshing && sub != null -> tr("در حال به‌روز کردن…", "Updating…")
            !read && sub != null -> tr("وضعیت تازه گرفته نشد؛ این آخرین وضعیت دیده‌شده است", "Couldn't update; this is the last known status")
            else -> null
        }
        if (sub == null) {
            if (!read) return StatusFace(StatusKind.FAILED, tr("وضعیت گرفته نشد", "Couldn't get your status"), null, null, null,
                tr("اینترنت را ببینید و دوباره بزنید.", "Check the connection and try again."), StatusAction.RETRY, false)
            if (ended.isNotEmpty()) return endedFace(ended)
            if (refreshing) return StatusFace(StatusKind.LOADING, tr("در حال گرفتن وضعیت…", "Getting your status…"), null, null, null, null, StatusAction.DETAILS, false)
            return noneFace(null)
        }
        val level = GiftStatus.level(sub, nowMs)
        if (level == GiftLevel.NONE) return if (ended.isNotEmpty()) endedFace(ended) else noneFace(note)
        val name = if (sub.trial) tr("هدیه‌ی ثبت‌نام", "Sign-up gift") else tr("اشتراک دیکته‌ی آنلاین", "Online dictation subscription")
        val low = level == GiftLevel.LOW
        return StatusFace(
            kind = if (low) StatusKind.LOW else StatusKind.ACTIVE,
            title = name,
            amount = Dates.persianDigits(tr("${hoursLeftText(sub.secondsLeft)} مانده", "${hoursLeftText(sub.secondsLeft)} left")),
            progress = if (sub.trial) (sub.secondsLeft.coerceIn(0, GIFT_SECONDS).toFloat() / GIFT_SECONDS) else null,
            until = sub.expiresAt?.let(::endDate)?.let { Dates.persianDigits(tr("تا $it", "until $it")) },
            note = note,
            action = if (low) StatusAction.RENEW else StatusAction.DETAILS,
            warn = low,
        )
    }

    private fun endedFace(ended: String) = StatusFace(
        StatusKind.ENDED,
        if (ended == "gift") tr("هدیه تمام شد", "Your gift is used up") else tr("اشتراک تمام شد", "Your subscription is used up"),
        null, 0f, null,
        tr("اشتراک بگیرید، یا با دیکته‌ی آفلاین رایگان ادامه دهید.", "Subscribe, or go on with free offline dictation."),
        StatusAction.BUY, true,
    )

    private fun noneFace(note: String?) = StatusFace(
        StatusKind.NONE, tr("اشتراک ندارید", "No subscription"), null, null, null,
        note ?: tr("دیکته‌ی آفلاین و تایپ رایگان است.", "Offline dictation and typing are free."),
        StatusAction.BUY, false,
    )

    /** The words on the action. */
    fun label(action: StatusAction): String = when (action) {
        StatusAction.SIGN_IN -> tr("ورود", "Sign in")
        StatusAction.BUY -> tr("خرید", "Buy")
        StatusAction.RENEW -> tr("تمدید", "Renew")
        StatusAction.DETAILS -> tr("جزئیات", "Details")
        StatusAction.RETRY -> tr("دوباره", "Try again")
    }

    /**
     * Seconds used and left this period: the gift knows both (its hour minus what is left); a plan's size and use are
     * not sent by the server, so its used part is null.
     */
    fun minutes(sub: DictationSubscription): Pair<Long?, Long> {
        val left = sub.secondsLeft.coerceAtLeast(0)
        return (if (sub.trial) (GIFT_SECONDS - left).coerceAtLeast(0) else null) to left
    }

    /** «۰۹۱۲×××۴۵۶۷»: the first four and last four digits; the rest hidden (not «•», which reads as the Persian zero). */
    fun maskPhone(phone: String): String {
        val d = phone.filter { it.isDigit() || it == '+' }
        if (d.length < 8) return Dates.persianDigits(d)
        return Dates.persianDigits(d.take(4) + "×××" + d.takeLast(4))
    }

    /** «ma•••@gmail.com»: two letters of the name, then the domain. */
    fun maskEmail(email: String): String {
        val at = email.indexOf('@')
        if (at <= 0) return email
        return email.take(minOf(2, at)) + "•••" + email.substring(at)
    }
}
