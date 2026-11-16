package app.getmirza.qalam

import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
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
        server.start()
    }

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
}
