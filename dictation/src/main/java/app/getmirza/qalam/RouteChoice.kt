package app.getmirza.qalam

import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/** How long after a failed connection the Iran route is left alone. */
const val IRAN_RETRY_MS = 10 * 60 * 1000L

/** How long after a stall or a failure the direct route is left alone. */
const val DIRECT_RETRY_MS = 30 * 60 * 1000L

/** The two ways dictation reaches the server: straight, or through the relay in Iran, which passes it on. */
object RouteChoice {
    const val IRAN_HOST = "ir.getmirza.ir"
    private const val MAIN_HOST = "getmirza.ir"

    /** [base] with its main host swapped for the Iran relay when [relay]. */
    fun base(base: String, relay: Boolean): String =
        if (relay) base.replaceFirst("://$MAIN_HOST/", "://$IRAN_HOST/") else base

    fun name(relay: Boolean) = if (relay) DevReportData.RELAY else DevReportData.DIRECT

    /** The other way may still work: no answer at all, or an answer that is the gateway's or the relay's own. */
    fun otherMayHelp(error: Exception, relay: Boolean): Boolean = when {
        error is ApiException -> error.code in 502..504 || (relay && error.code in listOf(404, 413))
        else -> error is IOException
    }
}

/**
 * Which way did badly lately (owner, 27 Dec 2026: the keyboard finds the way by itself). Uploads from Iran to the main
 * server often stop after some tens of kilobytes, so a way is judged by what happened to real audio, not by a ping.
 * One for the whole process ([shared]): the keyboard and the later send of kept audio learn from each other.
 */
class RouteMemory(private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val poorAt = arrayOfNulls<Long>(2)

    @Synchronized
    fun poor(relay: Boolean) { poorAt[index(relay)] = nowMs() }

    /** The person's choice of the relay ([forced]) or the direct way goes first, unless it did badly and the other did not since. */
    @Synchronized
    fun relay(forced: Boolean, auto: Boolean): Boolean {
        if (!forced && !auto) return false
        val first = recent(forced) ?: return forced
        val second = recent(!forced) ?: return !forced
        return if (second < first) !forced else forced
    }

    private fun recent(relay: Boolean): Long? =
        poorAt[index(relay)]?.takeIf { nowMs() - it < if (relay) IRAN_RETRY_MS else DIRECT_RETRY_MS }

    private fun index(relay: Boolean) = if (relay) 1 else 0

    companion object {
        val shared = RouteMemory()
    }
}

/**
 * Runs [send] over [first], and once over the other way when the first gives out and [other] may be used. [poor] hears
 * of every way that gave out. [send]'s second argument is true when no other way is left.
 */
fun <T> overRoutes(first: Boolean, other: Boolean, poor: (relay: Boolean, error: Exception) -> Unit, send: (relay: Boolean, last: Boolean) -> T): T {
    try {
        return send(first, !other)
    } catch (e: Exception) {
        // A cancelled job is not a bad way.
        if (Thread.currentThread().isInterrupted || !RouteChoice.otherMayHelp(e, first)) throw e
        poor(first, e)
        if (!other) throw e
    }
    try {
        return send(!first, true)
    } catch (e: Exception) {
        if (!Thread.currentThread().isInterrupted && RouteChoice.otherMayHelp(e, !first)) poor(!first, e)
        throw e
    }
}

/** An upload that gives up when nothing moves for [stallS] seconds, however long the whole of it takes. */
fun OkHttpClient.givingUpOnStall(stallS: Long): OkHttpClient = newBuilder()
    .connectTimeout(minOf(stallS, 8), TimeUnit.SECONDS)
    .writeTimeout(stallS, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .build()
