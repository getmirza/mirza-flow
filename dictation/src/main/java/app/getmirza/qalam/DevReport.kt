package app.getmirza.qalam

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/**
 * The developer report of an account the server marks as developer (owner, 24 Dec 2026): how the last dictations'
 * audio travelled, and a test of the path to both servers. Numbers and the app's own words only; never any text.
 */
object DevReport {
    private const val KEEP = 30

    /** The main server, and the standby one in Iran (dictation does not use it yet). */
    val SERVERS = listOf(
        "اصلی" to "https://getmirza.ir/api/ai/v1/health",
        "داخل ایران" to "https://ir.getmirza.ir/island/health",
    )

    /** A test build: the comparison of the servers and the summary of the past are for these only. */
    val testBuild get() = "-alpha" in AppIdentity.versionName

    /** What a comparison measures: the main server, and the relay in Iran that passes dictation on to it. */
    val ROUTES = listOf(
        DevReportData.DIRECT to SERVERS[0].second,
        DevReportData.RELAY to "https://${RouteChoice.IRAN_HOST}/api/ai/v1/health",
    )
    private const val FRESH_TIMEOUT_S = 8L
    private const val ROUND_TRIP_TIMEOUT_S = 4L

    /** What the phone is on right now, and the app's version. Never the network's name. */
    fun conditions(context: Context): DevReportData.Conditions {
        val caps = runCatching {
            context.getSystemService(ConnectivityManager::class.java)?.let { it.getNetworkCapabilities(it.activeNetwork) }
        }.getOrNull()
        val type = when {
            caps == null -> "other"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            else -> "other"
        }
        return DevReportData.Conditions(type, caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true, AppIdentity.versionName)
    }

    /**
     * What a test build adds to a dictation's kept record [data]: the server the developer chose for the live link
     * (`route`; the link itself goes to the main server when the one in Iran did not connect), how often the link
     * stalled when the dictation's timing said it, and the conditions. Nothing in other builds.
     */
    fun more(context: Context, prefs: Prefs, data: Map<String, Any?>, stalls: Int?): Map<String, Any?> {
        if (!testBuild || !prefs.developer || "path" !in data) return emptyMap()
        val on = conditions(context)
        return mapOf(
            "route" to (if (prefs.dictationViaIran) DevReportData.RELAY else DevReportData.DIRECT).takeIf { data["path"] != "phone" },
            "link_stalls" to stalls.takeIf { "link_stalls" !in data },
            "network_type" to on.networkType,
            "vpn_active" to on.vpn,
            "version" to on.version.filterNot(Char::isWhitespace),
        )
    }

    /** Asks the server for the switch and keeps it; turns the diagnostic log on with it. Blocking. */
    fun refresh(api: MirzaApi, prefs: Prefs) {
        val on = api.developer() ?: return
        if (on && !prefs.developer) {
            prefs.debugLog = true
            AppLog.fileEnabled = true
        }
        if (!on) prefs.devLinks = ""
        prefs.developer = on
    }

    /** Keeps a dictation's link record when [data] is one and the account is a developer's. */
    fun record(prefs: Prefs, data: Map<String, Any?>, now: Date = Date()) {
        if (!prefs.developer || "path" !in data) return
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(now)
        val line = time + " " + data.entries.filter { it.value != null }.joinToString(" ") { "${it.key}=${it.value}" }
        prefs.devLinks = (prefs.devLinks.lines().filter { it.isNotBlank() } + line).takeLast(if (testBuild) DevReportData.KEEP_DICTATIONS else KEEP).joinToString("\n")
    }

    /**
     * One test of a server: each step's own time (not the time since the start), under the names of the event schema
     * (`stream_quality_events.py`, branch feature/adaptive-streaming). [code] is null when no answer came; [failedAt] is
     * the step it stopped in (`dns`, `tcp`, `tls`, `answer`).
     */
    data class Probe(
        val code: Int? = null,
        val dnsMs: Long? = null,
        val tcpMs: Long? = null,
        val tlsMs: Long? = null,
        val answerMs: Long? = null,
        val totalMs: Long = 0,
        val ip: String? = null,
        val proxy: Boolean = false,
        val error: String? = null,
        val failedAt: String? = null,
    ) {
        val ok get() = code != null && code in 200..299

        /** The technical line, as the report sends it. */
        fun raw(vpn: Boolean): String = listOfNotNull(
            code?.let { "HTTP $it" } ?: "$error at $failedAt",
            dnsMs?.let { "dns_ms=$it" },
            tcpMs?.let { "tcp_ms=$it" },
            tlsMs?.let { "tls_ms=$it" },
            answerMs?.let { "app_rtt_ms=$it" },
            "total_ms=$totalMs",
            ip?.let { "ip=$it" },
            "proxy".takeIf { proxy },
            "vpn_active=$vpn",
        ).joinToString(" | ")
    }

    /**
     * One comparison of [routes] (name to address): fresh connections first, then round trips on a connection kept
     * open, taking the servers in turn so a change of the network falls on both. A server that no fresh connection
     * reached gets no round trips. Blocking, at most about a minute and a half; [progress] is called after every try.
     */
    fun compare(routes: List<Pair<String, String>> = ROUTES, progress: (done: Int, of: Int) -> Unit = { _, _ -> }): List<DevReportData.Samples> {
        val connect = routes.map { mutableListOf<Long?>() }
        val rtt = routes.map { mutableListOf<Long?>() }
        val of = routes.size * (DevReportData.FRESH + DevReportData.ROUND_TRIPS)
        var done = 0
        repeat(DevReportData.FRESH) {
            routes.forEachIndexed { i, (_, url) ->
                val fresh = probe(url, FRESH_TIMEOUT_S)
                connect[i] += if (fresh.ok) fresh.totalMs else null
                progress(++done, of)
            }
        }
        val open = routes.mapIndexed { i, (_, url) -> if (connect[i].any { it != null }) OpenLink(url) else null }
        try {
            repeat(DevReportData.ROUND_TRIPS) {
                open.forEachIndexed { i, link ->
                    if (link != null) rtt[i] += link.roundTrip()
                    progress(++done, of)
                }
            }
        } finally {
            open.forEach { it?.close() }
        }
        return routes.mapIndexed { i, (route, _) -> DevReportData.Samples(route, connect[i], rtt[i]) }
    }

    /** A connection to [url] that stays open: each round trip is from the request leaving to the answer's first line. */
    private class OpenLink(private val url: String) {
        @Volatile private var sentAt = 0L
        @Volatile private var answeredAt = 0L
        private val client = OkHttpClient.Builder().callTimeout(ROUND_TRIP_TIMEOUT_S, TimeUnit.SECONDS)
            .eventListener(object : EventListener() {
                override fun requestHeadersStart(call: Call) { sentAt = System.nanoTime() }
                override fun responseHeadersEnd(call: Call, response: Response) { answeredAt = System.nanoTime() }
            }).build()

        init {
            get() // opens the connection; not counted
        }

        private fun get(): Boolean {
            sentAt = 0L
            answeredAt = 0L
            return try {
                client.newCall(Request.Builder().url(url).build()).execute().use { res ->
                    res.body?.bytes() // read to the end, so the connection is used again
                    res.isSuccessful
                }
            } catch (e: Exception) {
                false
            }
        }

        fun roundTrip(): Long? = if (get() && sentAt != 0L && answeredAt >= sentAt) (answeredAt - sentAt) / 1_000_000 else null

        fun close() = client.connectionPool.evictAll()
    }

    /** One fresh connection to [url]. Blocking. */
    fun probe(url: String, timeoutS: Long = 15): Probe {
        val start = System.nanoTime()
        fun now() = (System.nanoTime() - start) / 1_000_000
        var last = "dns"
        var since = 0L
        var result = Probe()
        /** The time of the step that just ended. */
        fun step(): Long = now().let { at -> (at - since).also { since = at } }
        val listener = object : EventListener() {
            override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
                result = result.copy(dnsMs = step(), ip = inetAddressList.firstOrNull()?.hostAddress); last = "tcp"
            }
            override fun secureConnectStart(call: Call) { result = result.copy(tcpMs = step()); last = "tls" }
            override fun secureConnectEnd(call: Call, handshake: Handshake?) { result = result.copy(tlsMs = step()); last = "answer" }
            override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: okhttp3.Protocol?) {
                if (proxy.type() != Proxy.Type.DIRECT) result = result.copy(proxy = true)
            }
        }
        val client = OkHttpClient.Builder().callTimeout(timeoutS, TimeUnit.SECONDS).eventListener(listener).build()
        return try {
            client.newCall(Request.Builder().url(url).build()).execute().use { res ->
                result.copy(code = res.code, answerMs = step(), totalMs = now())
            }
        } catch (e: Exception) {
            result.copy(error = e.javaClass.simpleName, failedAt = last, totalMs = now())
        } finally {
            client.connectionPool.evictAll()
        }
    }
}
