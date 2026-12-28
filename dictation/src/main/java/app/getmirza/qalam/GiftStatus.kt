package app.getmirza.qalam

import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** How the online time of the signed-in user looks on the keyboard app's settings card. */
enum class GiftLevel {
    /** No active gift or package: the card offers the subscriptions. */
    NONE,
    /** Time left: a calm card. */
    OK,
    /** Ten minutes or less; or the gift's last day, a plan's last three days. The card turns orange. */
    LOW,
}

/**
 * The card at the top of the keyboard app's settings (owner, 1 Dec, flow screens 7 and 9): the minutes left of the gift
 * or the package, its end date, and the subscriptions. Pure, so it is tested on the JVM.
 */
object GiftStatus {
    /** Ten minutes, unless the server's settings say another number ([RemoteFlags.LOW_MINUTES]). */
    val LOW_SECONDS: Long get() = RemoteFlags.number(RemoteFlags.LOW_MINUTES) * 60L
    private const val LOW_MS_BEFORE_END = 24 * 60 * 60 * 1000L
    /**
     * A plan warns in its last three days (owner, 15 Dec 2026: «فقط ۳ روز آخر بسته»), and when ten minutes or less are
     * left (owner, same day: «چرا بهم هشدار نداد؟» when the minutes ran out with no warning).
     */
    private val PLAN_LOW_MS_BEFORE_END: Long get() = RemoteFlags.number(RemoteFlags.PLAN_LOW_DAYS) * 24 * 60 * 60 * 1000L

    fun level(sub: DictationSubscription?, nowMs: Long): GiftLevel {
        if (sub == null || !sub.active || sub.secondsLeft <= 0) return GiftLevel.NONE
        val end = sub.expiresAt?.let(::endMs)
        // An end date already passed: nothing is left, whatever the last known seconds say (review, 3 Dec).
        if (end != null && end <= nowMs) return GiftLevel.NONE
        if (!sub.trial) return if (sub.secondsLeft <= LOW_SECONDS || (end != null && end - nowMs <= PLAN_LOW_MS_BEFORE_END)) GiftLevel.LOW else GiftLevel.OK
        val soon = end != null && end - nowMs <= LOW_MS_BEFORE_END
        return if (sub.secondsLeft <= LOW_SECONDS || soon) GiftLevel.LOW else GiftLevel.OK
    }

    /** The end time in ms; a time without a zone is the server's (UTC). Null when unreadable. */
    fun endMs(iso: String): Long? = runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(iso).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli() }.getOrNull()
}
