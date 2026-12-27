package app.getmirza.keyboard

import app.getmirza.qalam.Dates
import app.getmirza.qalam.DictationSubscription
import app.getmirza.qalam.GiftLevel
import app.getmirza.qalam.GiftStatus
import app.getmirza.qalam.ServerCard
import app.getmirza.qalam.hoursLeftText
import app.getmirza.qalam.tr

/** What the subscription card at the top of the main screen is showing. */
enum class StatusKind { SIGNED_OUT, SESSION_ENDED, LOADING, FAILED, NONE, ENDED, ACTIVE, LOW }

/** The card's one action (owner, 3 Dec): sign in, buy, renew, see details, or read the status again. */
enum class StatusAction { SIGN_IN, BUY, RENEW, DETAILS, RETRY }

/**
 * The card's button is shown, except «جزئیات» on the account page (owner, 16 Dec 2026: «این صفحه هم عجیبه»): there the
 * «اشتراک‌ها» row under the card opens the same page, so the button was a second way to one place.
 */
fun StatusCardModel.showsButton(action: StatusAction?, onAccountPage: Boolean): Boolean =
    !(onAccountPage && action == StatusAction.DETAILS)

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
    /** The action's words when the server gives them; else [StatusCardModel.label]. */
    val button: String? = null,
    /** Online dictation is shut until a new package: the bar is empty, as it shows what is left, with a lock (owner, 27 Dec 2026). */
    val locked: Boolean = false,
    /** «۱ ساعت از ۱ ساعت مصرف شد» under a locked bar, when the package's size is known. */
    val usage: String? = null,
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
                StatusFace(StatusKind.SESSION_ENDED, tr("از حساب بیرون آمده‌اید", "You were signed out"), null, null, null,
                    tr("دوباره وارد شوید تا دیکته‌ی آنلاین ادامه پیدا کند.", "Sign in again to go on with online dictation."), StatusAction.SIGN_IN, false)
            } else {
                StatusFace(StatusKind.SIGNED_OUT, tr("یک ساعت دیکته‌ی آنلاین رایگان", "An hour of free online dictation"), null, null, null,
                    tr("با ورود، هدیه‌ی ثبت‌نام را بگیرید. دیکته‌ی آفلاین بدون ورود هم کار می‌کند.", "Sign in to get the sign-up gift. Offline dictation works without signing in."),
                    StatusAction.SIGN_IN, false)
            }
        }
        val note = when {
            refreshing && sub != null -> tr("در حال به‌روز کردن…", "Updating…")
            !read && sub != null -> tr("به‌روز نشد؛ آخرین وضعیت را می‌بینید", "Couldn't update; this is the last known status")
            else -> null
        }
        if (sub == null) {
            if (!read) return StatusFace(StatusKind.FAILED, tr("وضعیت گرفته نشد", "Couldn't get your status"), null, null, null,
                tr("اینترنت را بررسی کنید و دوباره امتحان کنید.", "Check the connection and try again."), StatusAction.RETRY, false)
            if (ended.isNotEmpty()) return endedFace(ended, null)
            if (refreshing) return StatusFace(StatusKind.LOADING, tr("در حال گرفتن وضعیت…", "Getting your status…"), null, null, null, null, StatusAction.DETAILS, false)
            return noneFace(null)
        }
        sub.card?.let { return serverFace(it, sub, note) }
        val level = GiftStatus.level(sub, nowMs)
        if (level == GiftLevel.NONE) {
            // Owner, 16 Dec 2026: a used-up package read «no subscription». The server now sends the package's size
            // and period: seconds used up within the period mean it ran out.
            val usedUp = sub.secondsLeft <= 0 && (sub.totalSeconds ?: 0) > 0 &&
                sub.periodEndsAt?.let { GiftStatus.endMs(it) }?.let { it > nowMs } != false
            val gone = ended.ifEmpty { if (sub.secondsLeft > 0 || usedUp) (if (sub.trial) "gift" else "plan") else "" }
            return if (gone.isNotEmpty()) endedFace(gone, sub.totalSeconds) else noneFace(note)
        }
        val low = level == GiftLevel.LOW
        // Low says so in words, not colour alone (review, 3 Dec).
        val name = when {
            low && sub.trial -> tr("هدیه رو به تمام شدن است", "Your gift is running out")
            low -> tr("اشتراک رو به تمام شدن است", "Your plan is running out")
            sub.trial -> tr("هدیه‌ی ثبت‌نام", "Sign-up gift")
            else -> tr("دیکته‌ی آنلاین", "Online dictation")
        }
        return StatusFace(
            kind = if (low) StatusKind.LOW else StatusKind.ACTIVE,
            title = name,
            // Owner, 16 Dec 2026 (replaces 3 Dec «a plan shows only that it is on»): the card says how much time is left
            // and how many days, for a plan as for the gift. Owner, 16 Dec 2026: a plan has a bar too, from the
            // package size the server sends; an older server sends none, and then only the gift has a bar.
            amount = Dates.persianDigits(tr("${hoursLeftText(sub.secondsLeft)} مانده", "${hoursLeftText(sub.secondsLeft)} left")),
            progress = barLeft(sub),
            until = sub.expiresAt?.let { iso -> endDate(iso)?.let { untilText(it, daysLeft(iso, nowMs)) } },
            note = note,
            // A gift cannot be renewed: buying is the way on; a plan is renewed (review, 3 Dec).
            action = if (!low) StatusAction.DETAILS else if (sub.trial) StatusAction.BUY else StatusAction.RENEW,
            warn = low,
        )
    }

    /** The share of the package left, 0..1: the gift is one hour; a plan's size comes from the server, else no bar. */
    internal fun barLeft(sub: DictationSubscription): Float? {
        val total = if (sub.trial) GIFT_SECONDS else sub.totalSeconds?.takeIf { it > 0 } ?: return null
        return sub.secondsLeft.coerceIn(0, total).toFloat() / total
    }

    /** The card as the server words it; the time left is still the app's. */
    private fun serverFace(card: ServerCard, sub: DictationSubscription, note: String?): StatusFace {
        val kind = when (card.kind) {
            "ended" -> StatusKind.ENDED
            "low" -> StatusKind.LOW
            "none" -> StatusKind.NONE
            else -> StatusKind.ACTIVE
        }
        val action = when (card.action) {
            "buy" -> StatusAction.BUY
            "renew" -> StatusAction.RENEW
            else -> StatusAction.DETAILS
        }
        val left = kind == StatusKind.ACTIVE || kind == StatusKind.LOW
        return StatusFace(
            kind = kind,
            title = card.title,
            amount = if (left) Dates.persianDigits(tr("${hoursLeftText(sub.secondsLeft)} مانده", "${hoursLeftText(sub.secondsLeft)} left")) else null,
            progress = if (kind == StatusKind.ENDED) 0f else null,
            until = null,
            note = note ?: card.body,
            action = action,
            warn = card.warn,
            button = card.button ?: if (kind == StatusKind.ENDED) NEW_PACKAGE else null,
            locked = kind == StatusKind.ENDED,
            usage = if (kind == StatusKind.ENDED) usage(sub.totalSeconds) else null,
        )
    }

    private fun endedFace(ended: String, total: Long?) = StatusFace(
        StatusKind.ENDED,
        if (ended == "gift") tr("هدیه تمام شد", "Your gift is used up") else tr("بسته تمام شد", "Your package is used up"),
        null, 0f, null,
        tr("دیکته‌ی آنلاین تا خرید بسته‌ی تازه قفل است. دیکته‌ی آفلاین و تایپ رایگان است.",
            "Online dictation is locked until you buy a new package. Offline dictation and typing are free."),
        if (ended == "gift") StatusAction.BUY else StatusAction.RENEW, true,
        button = NEW_PACKAGE,
        locked = true,
        usage = usage(total ?: if (ended == "gift") GIFT_SECONDS else null),
    )

    private val NEW_PACKAGE get() = tr("خرید بسته‌ی تازه", "Buy a new package")

    /** «۱ ساعت از ۱ ساعت مصرف شد»; null when the size is not known. */
    private fun usage(total: Long?): String? = total?.takeIf { it > 0 }?.let {
        val t = hoursLeftText(it)
        tr("$t از $t مصرف شد", "$t of $t used")
    }

    private fun noneFace(note: String?) = StatusFace(
        StatusKind.NONE, tr("اشتراک ندارید", "No subscription"), null, null, null,
        note ?: tr("دیکته‌ی آفلاین و تایپ رایگان است.", "Offline dictation and typing are free."),
        StatusAction.BUY, false,
    )

    /** Whole days until [iso] ends, counting a started day as one; null when unreadable. */
    fun daysLeft(iso: String, nowMs: Long): Long? {
        val end = GiftStatus.endMs(iso) ?: return null
        val day = 24 * 60 * 60 * 1000L
        return ((end - nowMs + day - 1) / day).coerceAtLeast(0)
    }

    private fun untilText(date: String, days: Long?): String = Dates.persianDigits(when {
        days == null -> tr("تا $date", "until $date")
        days <= 1 -> tr("تا $date، امروز آخرین روز است", "until $date, the last day")
        else -> tr("تا $date، $days روز مانده", "until $date, $days days left")
    })

    /** The words on the action. */
    fun label(action: StatusAction): String = when (action) {
        StatusAction.SIGN_IN -> tr("ورود", "Sign in")
        StatusAction.BUY -> tr("خرید", "Buy")
        StatusAction.RENEW -> tr("تمدید", "Renew")
        StatusAction.DETAILS -> tr("جزئیات", "Details")
        StatusAction.RETRY -> tr("تلاش دوباره", "Try again")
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
