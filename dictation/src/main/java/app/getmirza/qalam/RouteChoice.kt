package app.getmirza.qalam

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** How long after a failed connection the Iran route is left alone. */
const val IRAN_RETRY_MS = 10 * 60 * 1000L

/**
 * How long after a stall or a failure the direct route is left alone. It was half an hour, and each try of it after that
 * cost the person a dictation (owner, 28 Dec 2026, 15:18 and 17:52), while the relay had carried every one between.
 */
const val DIRECT_RETRY_MS = 6 * 60 * 60 * 1000L

/** The two ways dictation reaches the server: straight, or through the relay in Iran, which passes it on. */
object RouteChoice {
    const val IRAN_HOST = "ir.getmirza.ir"
    private const val MAIN_HOST = "getmirza.ir"

    /** [base] with its main host swapped for the Iran relay when [relay]. */
    fun base(base: String, relay: Boolean): String =
        if (relay) base.replaceFirst("://$MAIN_HOST/", "://$IRAN_HOST/") else base

    /** The other way may still work: no answer at all, or an answer that is the gateway's or the relay's own. */
    fun otherMayHelp(error: Throwable, way: Way): Boolean = when {
        error is ApiException -> error.code in 502..504 || (way.relay && error.code in listOf(404, 413)) ||
            (way.packets && error.code in listOf(404, 410, 413, 429))
        else -> error is IOException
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
            auto -> if (forced) entries.sortedByDescending { it.relay } else entries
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

    @Synchronized
    fun poor(way: Way) { poorAt[way] = nowMs() }

    /** [ways] with those that did badly lately last, the one that failed longest ago before the others. */
    @Synchronized
    fun order(ways: List<Way>): List<Way> {
        val (bad, good) = ways.partition { way ->
            poorAt[way]?.let { nowMs() - it < if (way.relay) IRAN_RETRY_MS else DIRECT_RETRY_MS } == true
        }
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
