package app.getmirza.qalam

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
        prefs.devLinks = (prefs.devLinks.lines().filter { it.isNotBlank() } + line).takeLast(KEEP).joinToString("\n")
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

    /** One fresh connection to [url]. Blocking. */
    fun probe(url: String): Probe {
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
        val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).eventListener(listener).build()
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
