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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteChoiceTest {
    private var now = 1_000_000L
    private val routes = RouteMemory { now }
    private val poor = mutableListOf<Boolean>()
    private val hear = { relay: Boolean, _: Exception -> poor.add(relay); Unit }

    @Test
    fun `only the main host is swapped for the relay`() {
        assertEquals("https://ir.getmirza.ir/api/ai/v1", RouteChoice.base("https://getmirza.ir/api/ai/v1", true))
        assertEquals("https://getmirza.ir/api/ai/v1", RouteChoice.base("https://getmirza.ir/api/ai/v1", false))
        assertEquals("http://10.0.2.2/api", RouteChoice.base("http://10.0.2.2/api", true))
    }

    @Test
    fun `the direct way is used until it does badly, then the relay, and later the direct way again`() {
        assertFalse(routes.relay(forced = false, auto = true))
        routes.poor(relay = false)
        assertTrue(routes.relay(forced = false, auto = true))
        now += DIRECT_RETRY_MS
        assertFalse(routes.relay(forced = false, auto = true))
    }

    @Test
    fun `with both bad the one that failed longer ago is tried`() {
        routes.poor(relay = false); now += 1000
        routes.poor(relay = true); now += 1000
        assertFalse(routes.relay(forced = false, auto = true))
        routes.poor(relay = false)
        assertTrue(routes.relay(forced = false, auto = true))
    }

    @Test
    fun `the switch puts the relay first, and other builds never leave the direct way`() {
        assertTrue(routes.relay(forced = true, auto = false))
        routes.poor(relay = true)
        assertFalse(routes.relay(forced = true, auto = false))
        now += IRAN_RETRY_MS
        assertTrue(routes.relay(forced = true, auto = false))
        routes.poor(relay = false)
        assertFalse(routes.relay(forced = false, auto = false))
    }

    @Test
    fun `a file that stops on one way goes the other way`() {
        val tried = mutableListOf<Pair<Boolean, Boolean>>()
        val sent = overRoutes(first = false, other = true, hear) { relay, last ->
            tried += relay to last
            if (!relay) throw SocketTimeoutException("timeout")
            "sent"
        }
        assertEquals("sent", sent)
        assertEquals(listOf(false to false, true to true), tried)
        assertEquals(listOf(false), poor)
    }

    @Test
    fun `an answer of the server itself is not tried again, a missing relay page is`() {
        var tries = 0
        assertThrows(ApiException::class.java) { overRoutes(false, true, hear) { _, _ -> tries++; throw ApiException(402, "") } }
        assertEquals(1, tries)
        assertEquals(emptyList<Boolean>(), poor)
        assertEquals("ok", overRoutes(true, true, hear) { relay, _ -> if (relay) throw ApiException(404, "") else "ok" })
        assertEquals(listOf(true), poor)
    }

    @Test
    fun `with one way there is one try`() {
        var tries = 0
        assertThrows(IOException::class.java) { overRoutes(false, false, hear) { _, _ -> tries++; throw IOException("reset") } }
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
