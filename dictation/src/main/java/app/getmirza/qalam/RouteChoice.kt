package app.getmirza.qalam

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** How long after a failed connection a way is left alone: a change of network breaks a good link too. */
val FAILED_RETRY_MS: Long get() = RemoteFlags.number(RemoteFlags.WAY_FAILED_MIN) * 60 * 1000L

/**
 * How long after a stall (a link that is open and does not take the sound) the direct route is left alone. It was half an hour, and each try of it after that
 * cost the person a dictation (owner, 28 Dec 2026, 15:18 and 17:52), while the relay had carried every one between.
 */
val STALLED_RETRY_MS: Long get() = RemoteFlags.number(RemoteFlags.WAY_STALLED_MIN) * 60 * 1000L

/** The two ways dictation reaches the server: straight, or through the relay in Iran, which passes it on. */
object RouteChoice {
    const val IRAN_HOST = "ir.getmirza.ir"
    private const val MAIN_HOST = "getmirza.ir"

    /** [base] with its main host swapped for the Iran relay when [relay]. */
    fun base(base: String, relay: Boolean): String =
        if (relay) base.replaceFirst("://$MAIN_HOST/", "://$IRAN_HOST/") else base

    /** The side to ask next after [used] gave no answer: another one, or the same when it is the only one (the relay switched off). */
    fun other(sides: List<Way>, used: Way): Way = sides.firstOrNull { it != used } ?: used

    /** The other way may still work: no answer at all, or an answer that is the gateway's or the relay's own. */
    fun otherMayHelp(error: Throwable, way: Way): Boolean = when {
        error is ApiException -> error.code in 502..504 || (way.relay && error.code in listOf(404, 413)) ||
            (way.packets && error.code in listOf(404, 410, 413, 429))
        else -> error is IOException
    }

    /** Sound did not move over an open link, as on the lines out of Iran; any other failure may pass in a moment. */
    fun restMs(way: Way, why: String): Long = if (!way.relay && why in listOf("stalled", "behind")) STALLED_RETRY_MS else FAILED_RETRY_MS

    /**
     * What opening a link says before a dictation: the ways to leave, with the reason. [open] tells how long one side
     * took, null when it did not answer. A side is left only for one that did better: when neither answers it is the
     * phone's own network, and nothing is learned (release review of 1.2.12, 28 Dec 2026: a phone in a lift sent its
     * dictations through Iran for six hours).
     */
    fun badAtOpening(way: Way, slowMs: Long, open: (relay: Boolean) -> Long?): List<Pair<Way, String>> {
        val took = open(way.relay)
        if (took != null && took <= slowMs) return emptyList()
        val other = open(!way.relay) ?: return emptyList()
        if (took != null) return if (other < took) listOf(way to "slow_open") else emptyList()
        // A server that does not answer at all will not take packets either.
        return listOf(Way.entries.first { it.packets && it.relay == way.relay } to "no_open", way to "no_open")
    }
}

/**
 * The ways of a dictation in the owner's order (28 Dec 2026): one live link, small packets over many connections, and
 * both again through the relay in Iran. The phone's own engine comes after the last of them ([DictationController]).
 */
enum class Way(val relay: Boolean, val packets: Boolean) {
    DIRECT_LIVE(false, false), DIRECT_PACKETS(false, true), RELAY_LIVE(true, false), RELAY_PACKETS(true, true);

    val route get() = if (relay) DevReportData.RELAY else DevReportData.DIRECT
    val transport get() = if (packets) "packets" else "live"
    /** A sound file goes over one long connection too, so it does as well or as badly as the live link of its side. */
    val live get() = if (relay) RELAY_LIVE else DIRECT_LIVE

    companion object {
        /** [forced]: the relay first. Not [auto]: no packets, and without [forced] only the straight link, as before. */
        fun all(forced: Boolean, auto: Boolean): List<Way> = when {
            auto -> (if (forced) entries.sortedByDescending { it.relay } else entries).filter {
                (!it.packets || RemoteFlags.on(RemoteFlags.DICTATION_PACKETS)) && (!it.relay || RemoteFlags.on(RemoteFlags.DICTATION_RELAY))
            } // the straight live link always stays
            forced -> listOf(RELAY_LIVE, DIRECT_LIVE)
            else -> listOf(DIRECT_LIVE)
        }
    }
}

/**
 * Which way did badly lately (owner, 27 Dec 2026: the keyboard finds the way by itself). Uploads from Iran to the main
 * server often stop after some tens of kilobytes, so a way is judged by what happened to real audio, not by a ping.
 * One for the whole process ([shared]): the keyboard and the later send of kept audio learn from each other.
 */
class RouteMemory(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val poorAt = HashMap<Way, Long>()
    private val restsUntil = HashMap<Way, Long>()

    @Synchronized
    fun poor(way: Way, restMs: Long) {
        poorAt[way] = nowMs()
        restsUntil[way] = maxOf(restsUntil[way] ?: 0L, nowMs() + restMs)
    }

    /** [ways] with those that did badly lately last, the one that failed longest ago before the others. */
    @Synchronized
    fun order(ways: List<Way>): List<Way> {
        val (bad, good) = ways.partition { way -> restsUntil[way]?.let { nowMs() < it } == true }
        return good + bad.sortedBy { poorAt[it] }
    }

    companion object {
        val shared = RouteMemory()
    }
}

/**
 * Runs [send] over the first of [ways], and over the next when one gives out. [poor] hears of every way that gave out.
 * [send]'s second argument is true when no other way is left.
 */
fun <T> overWays(ways: List<Way>, poor: (way: Way, error: Exception) -> Unit, send: (way: Way, last: Boolean) -> T): T {
    ways.forEachIndexed { i, way ->
        try {
            return send(way, i == ways.lastIndex)
        } catch (e: Exception) {
            // A cancelled job is not a bad way.
            if (Thread.currentThread().isInterrupted || !RouteChoice.otherMayHelp(e, way)) throw e
            poor(way, e)
            if (i == ways.lastIndex) throw e
        }
    }
    throw IllegalArgumentException("no way")
}

/** An upload that gives up when nothing moves for [stallS] seconds, however long the whole of it takes. */
fun OkHttpClient.givingUpOnStall(stallS: Long): OkHttpClient = newBuilder()
    .connectTimeout(minOf(stallS, 8), TimeUnit.SECONDS)
    .writeTimeout(stallS, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .build()
