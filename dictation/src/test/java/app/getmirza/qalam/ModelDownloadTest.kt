package app.getmirza.qalam

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A model file is only ever at its real name with the pinned content (review finding, 16 Nov). */
class ModelDownloadTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: HttpServer
    private val good = "the right model".toByteArray()
    private val bad = "a damaged model".toByteArray()
    private val goodSha = MessageDigest.getInstance("SHA-256").digest(good).joinToString("") { "%02x".format(it) }

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        mapOf("/good" to good, "/bad" to bad).forEach { (path, body) ->
            server.createContext(path) { ex -> ex.sendResponseHeaders(200, body.size.toLong()); ex.responseBody.use { it.write(body) } }
        }
        // A server that honours Range, like getmirza.ir, and breaks the link after [dropAfter] bytes of a reply.
        server.createContext("/ranged") { ex ->
            requests++
            val range = ex.requestHeaders.getFirst("Range")?.removePrefix("bytes=")?.split("-")
            val from = range?.get(0)?.toInt() ?: 0
            val to = minOf(range?.getOrNull(1)?.toIntOrNull() ?: (big.size - 1), big.size - 1)
            if (from >= big.size) { ex.sendResponseHeaders(416, -1); ex.close(); return@createContext }
            val slice = big.copyOfRange(from, to + 1)
            ex.responseHeaders.add("Content-Range", "bytes $from-$to/${big.size}")
            ex.sendResponseHeaders(206, slice.size.toLong())
            val cut = dropAfter
            if (cut != null && slice.size > cut) {
                dropAfter = null
                ex.responseBody.write(slice, 0, cut); ex.responseBody.flush(); ex.close()
            } else ex.responseBody.use { it.write(slice) }
        }
        server.start()
    }

    private val big = ByteArray(10_000) { (it % 251).toByte() }
    private val bigSha = MessageDigest.getInstance("SHA-256").digest(big).joinToString("") { "%02x".format(it) }
    @Volatile private var dropAfter: Int? = null
    @Volatile private var requests = 0

    @After fun stop() = server.stop(0)

    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"

    @Test fun `a damaged copy is skipped and the next address is used`() {
        val dest = File(tmp.root, "model.onnx")
        OfflineModel.downloadVerified(listOf(url("/bad"), url("/good")), dest, goodSha, isCancelled = { false }) {}
        assertArrayEquals(good, dest.readBytes())
        assertFalse(File(dest.path + ".unchecked").exists())
    }

    @Test fun `when every copy is damaged nothing appears under the real name`() {
        val dest = File(tmp.root, "model.onnx")
        try {
            OfflineModel.downloadVerified(listOf(url("/bad")), dest, goodSha, isCancelled = { false }) {}
            fail("a damaged file was accepted")
        } catch (_: java.io.IOException) {}
        assertFalse(dest.exists())
        assertFalse(File(dest.path + ".unchecked").exists())
        assertFalse(File(dest.path + ".unchecked.part").exists())
    }

    @Test fun `a damaged download never replaces a good file already there`() {
        val dest = File(tmp.root, "model.onnx").apply { writeBytes(good) }
        try {
            OfflineModel.downloadVerified(listOf(url("/bad")), dest, goodSha, isCancelled = { false }) {}
        } catch (_: java.io.IOException) {}
        assertArrayEquals(good, dest.readBytes())
    }

    @Test fun `a missing file on the server says so, not "no internet"`() {
        val dest = File(tmp.root, "model.onnx")
        try {
            OfflineModel.downloadVerified(listOf(url("/missing")), dest, goodSha, isCancelled = { false }) {}
            fail("expected a failure")
        } catch (e: java.io.IOException) {
            val text = UserErrors.text(e)
            org.junit.Assert.assertNotEquals(UserErrors.NO_INTERNET, text)
            org.junit.Assert.assertTrue(text, text.contains("Mirza") || text.contains("میرزا"))
        }
    }

    @Test fun `the file comes in pieces and a broken piece continues where it stopped`() {
        val dest = File(tmp.root, "model.onnx")
        dropAfter = 1_500
        val waits = mutableListOf<Long>()
        OfflineModel.download(url("/ranged"), dest, isCancelled = { false }, onProgress = {}, pieceBytes = 3_000, pause = { waits += it })
        assertArrayEquals(big, dest.readBytes())
        assertEquals(1, waits.size)
        // 0-2999 broke at 1500; then 1500-4499, 4500-7499, 7500-9999: the broken piece is not asked for from 0 again.
        assertEquals(4, requests)
        assertFalse(File(dest.path + ".part").exists())
    }

    @Test fun `a stopped download keeps its pieces and the next try asks only for the rest`() {
        val dest = File(tmp.root, "model.onnx")
        var reads = 0
        try {
            OfflineModel.download(url("/ranged"), dest, isCancelled = { reads > 0 }, onProgress = { reads++ }, pieceBytes = 3_000)
            fail("expected the stop")
        } catch (_: java.io.IOException) {}
        val kept = File(dest.path + ".part").length()
        assertTrue("kept $kept", kept in 1..9_999)
        requests = 0
        OfflineModel.downloadVerified(listOf(url("/ranged")), dest, bigSha, isCancelled = { false }) {}
        assertArrayEquals(big, dest.readBytes())
        assertTrue("asked again for $requests pieces", requests <= 4)
    }

    @Test fun `a link that keeps breaking gives up after the retries and keeps what came`() {
        val dest = File(tmp.root, "model.onnx")
        server.createContext("/always-drops") { ex ->
            ex.sendResponseHeaders(206, 3_000); ex.responseBody.flush(); ex.close()
        }
        var waits = 0
        try {
            OfflineModel.download(url("/always-drops"), dest, isCancelled = { false }, onProgress = {}, pieceBytes = 3_000, pause = { waits++ })
            fail("expected a failure")
        } catch (_: java.io.IOException) {}
        assertFalse(dest.exists())
        assertEquals(OfflineModel.RETRIES, waits)
    }
}
