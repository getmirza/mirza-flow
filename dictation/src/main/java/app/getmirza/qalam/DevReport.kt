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
        if (!prefs.developer || "link_path" !in data) return
        val time = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(now)
        val line = time + " " + data.entries.filter { it.value != null }
            .joinToString(" ") { "${it.key.removePrefix("link_")}=${it.value}" }
        prefs.devLinks = (prefs.devLinks.lines().filter { it.isNotBlank() } + line).takeLast(KEEP).joinToString("\n")
    }

    /** One fresh connection to [url]: the time of each step in ms, or where it failed. Blocking. */
    fun probe(url: String): String {
        val start = System.nanoTime()
        val steps = mutableListOf<String>()
        var last = "dns"
        fun mark(name: String) { steps += "$name ${(System.nanoTime() - start) / 1_000_000}" }
        val listener = object : EventListener() {
            override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
                mark("dns"); steps += "ip ${inetAddressList.firstOrNull()?.hostAddress}"; last = "tcp"
            }
            override fun secureConnectStart(call: Call) { mark("tcp"); last = "tls" }
            override fun secureConnectEnd(call: Call, handshake: Handshake?) { mark("tls"); last = "answer" }
            override fun connectEnd(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy, protocol: okhttp3.Protocol?) {
                if (proxy.type() != Proxy.Type.DIRECT) steps += "proxy"
            }
        }
        val client = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).eventListener(listener).build()
        return try {
            client.newCall(Request.Builder().url(url).build()).execute().use { res ->
                mark("total")
                "HTTP ${res.code} | " + steps.joinToString(" | ")
            }
        } catch (e: Exception) {
            mark("failed")
            "${e.javaClass.simpleName} at $last | " + steps.joinToString(" | ")
        } finally {
            client.connectionPool.evictAll()
        }
    }
}
