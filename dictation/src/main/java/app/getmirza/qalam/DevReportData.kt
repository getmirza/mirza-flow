package app.getmirza.qalam

/**
 * The numbers of the developer report of test builds: what one comparison of the servers says, how it is kept on the
 * phone, and the summary of the past. No Android here. Names are those of the event schema (`stream_quality_events.py`,
 * branch feature/adaptive-streaming): `route` is `direct` (the main server) or `relay` (the server in Iran).
 */
object DevReportData {
    const val DIRECT = "direct"
    const val RELAY = "relay"

    /** Fresh connections and round trips on an open connection, per server, in one comparison. */
    const val FRESH = 3
    const val ROUND_TRIPS = 10

    /** Kept comparison lines (one per server per comparison) and kept dictations. */
    const val KEEP_PROBES = 200
    const val KEEP_DICTATIONS = 100

    /** Fewer answered round trips than this on either side: no verdict. */
    const val ENOUGH = 5

    /** A gap under both of these is «تفاوت کم». */
    const val SMALL_GAP_MS = 30L
    const val SMALL_GAP_PERCENT = 20

    /** One server's tries, in the order made; null is a try that failed. */
    data class Samples(val route: String, val connectMs: List<Long?>, val rttMs: List<Long?>)

    data class Stat(val tries: Int, val failed: Int, val medianMs: Long?, val worstMs: Long?)

    /** What the phone was on while measuring: `wifi`, `cellular` or `other`; never the network's name. */
    data class Conditions(val networkType: String, val vpn: Boolean, val version: String)

    fun stat(samples: List<Long?>): Stat {
        val ok = samples.filterNotNull().sorted()
        val median = if (ok.isEmpty()) null else (ok[(ok.size - 1) / 2] + ok[ok.size / 2]) / 2
        return Stat(samples.size, samples.size - ok.size, median, ok.lastOrNull())
    }

    enum class Result { FASTER, CLOSE, FEW, ONLY, NONE }

    /** [route] is the faster one (FASTER, CLOSE) or the only one that answered (ONLY); [gapMs] is between the medians. */
    data class Verdict(val result: Result, val route: String? = null, val gapMs: Long = 0)

    /** Which of two servers answers sooner on an open connection, when the samples can say so. */
    fun verdict(a: Samples, b: Samples): Verdict {
        fun answered(s: Samples) = (s.connectMs + s.rttMs).any { it != null }
        if (!answered(a) || !answered(b)) {
            return if (answered(a)) Verdict(Result.ONLY, a.route) else if (answered(b)) Verdict(Result.ONLY, b.route) else Verdict(Result.NONE)
        }
        val ofA = stat(a.rttMs)
        val ofB = stat(b.rttMs)
        if (ofA.tries - ofA.failed < ENOUGH || ofB.tries - ofB.failed < ENOUGH) return Verdict(Result.FEW)
        val (fast, slow) = if (ofA.medianMs!! <= ofB.medianMs!!) a to ofB.medianMs else b to ofA.medianMs
        val gap = kotlin.math.abs(ofA.medianMs - ofB.medianMs)
        val small = gap < SMALL_GAP_MS || gap * 100 < slow * SMALL_GAP_PERCENT
        return Verdict(if (small) Result.CLOSE else Result.FASTER, fast.route, gap)
    }

    private fun list(samples: List<Long?>) = samples.joinToString(",") { it?.toString() ?: "x" }

    /** One server of one comparison as a kept line: «time name=value …», a failed try as `x`. [time] has no space. */
    fun line(time: String, samples: Samples, on: Conditions): String =
        "$time operation=route_probe route=${samples.route} network_type=${on.networkType} vpn_active=${on.vpn} " +
            "version=${on.version.filterNot(Char::isWhitespace)} connect_ms=${list(samples.connectMs)} app_rtt_ms=${list(samples.rttMs)}"

    /** The names and values of a kept line (a comparison's or a dictation's). */
    fun fields(line: String): Map<String, String> =
        line.split(' ').filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=') }

    /** A line of [line] read back; null for anything else. */
    fun parse(line: String): Pair<Conditions, Samples>? {
        val data = fields(line)
        if (data["operation"] != "route_probe") return null
        fun samples(name: String) = data[name].orEmpty().split(',').filter { it.isNotEmpty() }.map { it.toLongOrNull() }
        val on = Conditions(data["network_type"] ?: "other", data["vpn_active"] == "true", data["version"].orEmpty())
        return on to Samples(data["route"] ?: return null, samples("connect_ms"), samples("app_rtt_ms"))
    }

    /** [kept] with [added] at its end, the oldest lines dropped beyond [max]. */
    fun keep(kept: String, added: List<String>, max: Int): String =
        (kept.lines().filter { it.isNotBlank() } + added).takeLast(max).joinToString("\n")

    /** Every comparison made under the same conditions, its servers' tries put together. */
    data class Past(val on: Conditions, val times: Int, val routes: List<Samples>)

    /** The kept comparisons by conditions, the conditions measured last first. */
    fun past(lines: List<String>): List<Past> =
        lines.mapNotNull(::parse).asReversed().groupBy { it.first }.map { (on, group) ->
            val routes = group.asReversed().groupBy { it.second.route }.map { (route, runs) ->
                Samples(route, runs.flatMap { it.second.connectMs }, runs.flatMap { it.second.rttMs })
            }
            Past(on, group.size / routes.size.coerceAtLeast(1), routes)
        }

    /**
     * The kept dictations in numbers. [stalled] is counted only among the [stallsKnown] records that say it
     * (`link_stalls`); the waits are of the dictations that were not cancelled.
     */
    data class Dictations(
        val count: Int,
        val onPhone: Int,
        val asFile: Int,
        val failed: Int,
        val stalled: Int,
        val stallsKnown: Int,
        val wait: Stat,
    )

    fun dictations(lines: List<String>): Dictations {
        val all = lines.map(::fields).filter { "path" in it }
        val stalls = all.mapNotNull { it["link_stalls"]?.toIntOrNull() }
        return Dictations(
            count = all.size,
            onPhone = all.count { it["path"] == "phone" },
            asFile = all.count { it["path"] == "file" },
            failed = all.count { it["status"] == "failed" },
            stalled = stalls.count { it > 0 },
            stallsKnown = stalls.size,
            wait = stat(all.filter { it["status"] != "abandoned" }.mapNotNull { it["finalize_ms"]?.toLongOrNull() }),
        )
    }
}
