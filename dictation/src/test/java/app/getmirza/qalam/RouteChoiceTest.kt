package app.getmirza.qalam

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceTest {
    private var now = 1_000_000L
    private val routes = RouteMemory { now }
    private val poor = mutableListOf<Way>()
    private val hear = { way: Way, _: Exception -> poor.add(way); Unit }
    private val all = Way.all(forced = false, auto = true)

    @Test
    fun `only the main host is swapped for the relay`() {
        assertEquals("https://ir.getmirza.ir/api/ai/v1", RouteChoice.base("https://getmirza.ir/api/ai/v1", true))
        assertEquals("https://getmirza.ir/api/ai/v1", RouteChoice.base("https://getmirza.ir/api/ai/v1", false))
        assertEquals("http://10.0.2.2/api", RouteChoice.base("http://10.0.2.2/api", true))
    }

    @Test
    fun `the owner's order, the switch's order, and the one way of other builds`() {
        assertEquals(listOf(Way.DIRECT_LIVE, Way.DIRECT_PACKETS, Way.RELAY_LIVE, Way.RELAY_PACKETS), all)
        assertEquals(listOf(Way.RELAY_LIVE, Way.RELAY_PACKETS, Way.DIRECT_LIVE, Way.DIRECT_PACKETS), Way.all(forced = true, auto = true))
        assertEquals(listOf(Way.RELAY_LIVE, Way.DIRECT_LIVE), Way.all(forced = true, auto = false))
        assertEquals(listOf(Way.DIRECT_LIVE), Way.all(forced = false, auto = false))
    }

    @Test
    fun `each way that does badly gives its place to the next, and gets it back later`() {
        for (way in all) {
            assertEquals(way, routes.order(all).first())
            routes.poor(way, FAILED_RETRY_MS); now += 1000
        }
        assertEquals("all bad: the one that failed longest ago", Way.DIRECT_LIVE, routes.order(all).first())
        now += FAILED_RETRY_MS
        assertEquals(all, routes.order(all))
    }

    @Test
    fun `a stall rests the direct link for hours, a broken connection for minutes`() {
        assertEquals(STALLED_RETRY_MS, RouteChoice.restMs(Way.DIRECT_LIVE, "stalled"))
        assertEquals(FAILED_RETRY_MS, RouteChoice.restMs(Way.RELAY_LIVE, "stalled"))
        for (why in listOf("link_SocketException", "no_open", "slow_open", "not_open")) assertEquals(why, FAILED_RETRY_MS, RouteChoice.restMs(Way.DIRECT_LIVE, why))
        routes.poor(Way.DIRECT_LIVE, STALLED_RETRY_MS)
        routes.poor(Way.DIRECT_LIVE, FAILED_RETRY_MS)
        now += FAILED_RETRY_MS
        assertEquals("a later small failure does not shorten the rest", Way.DIRECT_PACKETS, routes.order(all).first())
        now += STALLED_RETRY_MS
        assertEquals(all, routes.order(all))
    }

    @Test
    fun `opening a link blames a side only when the other did better`() {
        fun bad(way: Way, direct: Long?, relay: Long?) = RouteChoice.badAtOpening(way, 3_000) { if (it) relay else direct }.map { it.first }
        assertEquals("no network at the phone", emptyList<Way>(), bad(Way.DIRECT_LIVE, null, null))
        assertEquals(listOf(Way.DIRECT_PACKETS, Way.DIRECT_LIVE), bad(Way.DIRECT_LIVE, null, 200))
        assertEquals(listOf(Way.RELAY_PACKETS, Way.RELAY_LIVE), bad(Way.RELAY_LIVE, 200, null))
        assertEquals(emptyList<Way>(), bad(Way.DIRECT_LIVE, 500, null))
        assertEquals(listOf(Way.DIRECT_LIVE), bad(Way.DIRECT_LIVE, 5_000, 200))
        assertEquals("both slow", emptyList<Way>(), bad(Way.DIRECT_LIVE, 5_000, 6_000))
    }

    @Test
    fun `a sound that stops on one way goes the next way`() {
        val tried = mutableListOf<Pair<Way, Boolean>>()
        val sent = overWays(listOf(Way.DIRECT_PACKETS, Way.RELAY_PACKETS), hear) { way, last ->
            tried += way to last
            if (!way.relay) throw SocketTimeoutException("timeout")
            "sent"
        }
        assertEquals("sent", sent)
        assertEquals(listOf(Way.DIRECT_PACKETS to false, Way.RELAY_PACKETS to true), tried)
        assertEquals(listOf(Way.DIRECT_PACKETS), poor)
    }

    @Test
    fun `an answer of the server itself is not tried again, a missing relay or gateway is`() {
        var tries = 0
        assertThrows(ApiException::class.java) { overWays(all, hear) { _, _ -> tries++; throw ApiException(402, "") } }
        assertEquals(1, tries)
        assertEquals(emptyList<Way>(), poor)
        assertEquals("ok", overWays(listOf(Way.DIRECT_PACKETS, Way.RELAY_LIVE, Way.DIRECT_LIVE), hear) { way, last -> if (!last) throw ApiException(404, "") else "ok" })
        assertEquals(listOf(Way.DIRECT_PACKETS, Way.RELAY_LIVE), poor)
    }

    @Test
    fun `with one way there is one try`() {
        var tries = 0
        assertThrows(IOException::class.java) { overWays(listOf(Way.DIRECT_LIVE), hear) { _, _ -> tries++; throw IOException("reset") } }
        assertEquals(1, tries)
    }

    /** What the gateway's log showed on 27 Dec 2026: 65,535 bytes arrive and then nothing, until it cuts the request at 60 s. */
    @Test(timeout = 30_000)
    fun `an HTTP 2 upload that stops at its first window gives up in seconds`() {
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                runCatching {
                    val socket = server.accept()
                    socket.getOutputStream().apply { write(byteArrayOf(0, 0, 0, 4, 0, 0, 0, 0, 0)); flush() } // empty SETTINGS, then never a window update
                    val sink = ByteArray(8192)
                    while (socket.getInputStream().read(sink) >= 0) Unit
                }
            }
            val client = OkHttpClient.Builder().protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE)).build().givingUpOnStall(2)
            val start = System.nanoTime()
            assertThrows(IOException::class.java) {
                client.newCall(Request.Builder().url("http://127.0.0.1:${server.localPort}/").post(ByteArray(400_000).toRequestBody()).build()).execute().close()
            }
            val tookS = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - start)
            assertTrue("gave up after $tookS s", tookS in 1..8)
        }
    }
}
