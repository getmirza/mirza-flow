package app.getmirza.qalam

import com.sun.net.httpserver.HttpServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.security.MessageDigest

/** The update download against a small local web server: resumes after a cut, refuses a damaged file. */
class UpdateFetcherTest {
    private val apk = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    private lateinit var server: HttpServer
    private lateinit var dir: File
    private val ranges = ArrayList<String?>()
    /** Bytes the server sends before it cuts the connection (-1 = never). */
    @Volatile private var cutAfter = -1

    @Before fun setUp() {
        dir = Files.createTempDirectory("upd").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/a.apk") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            ranges += range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull() ?: 0
            val body = apk.copyOfRange(from, apk.size)
            ex.responseHeaders.add("Content-Length", body.size.toString())
            ex.sendResponseHeaders(if (from > 0) 206 else 200, body.size.toLong())
            val limit = if (cutAfter >= 0) cutAfter else body.size
            ex.responseBody.write(body, 0, minOf(limit, body.size))
            ex.responseBody.flush()
            if (cutAfter >= 0) ex.close() else ex.responseBody.close()
        }
        server.start()
    }

    @After fun tearDown() { server.stop(0); dir.deleteRecursively() }

    private val url get() = "http://127.0.0.1:${server.address.port}/a.apk"
    private fun fetcher(percents: MutableList<Int?> = ArrayList()) = UpdateFetcher(OkHttpClient(), dir, onPercent = { percents += it })

    @Test fun `a whole download is checked and kept`() {
        val percents = ArrayList<Int?>()
        val file = fetcher(percents).fetch("9.9.9", url, sha, apk.size.toLong())
        assertArrayEquals(apk, file.readBytes())
        assertEquals(100, percents.last())
        assertFalse(File(dir, "qalam-9.9.9.apk.part").exists())
    }

    @Test fun `after a cut connection the next try asks for the rest and ends with the same file`() {
        cutAfter = 100_000
        try { fetcher().fetch("9.9.9", url, sha, apk.size.toLong()); fail("a cut must stop the download") } catch (e: IOException) { /* expected */ }
        val part = File(dir, "qalam-9.9.9.apk.part")
        assertTrue("the half file is kept", part.isFile && part.length() in 1 until apk.size.toLong())
        val kept = part.length()
        cutAfter = -1
        val file = fetcher().fetch("9.9.9", url, sha, apk.size.toLong())
        assertEquals("bytes=$kept-", ranges.last())
        assertArrayEquals(apk, file.readBytes())
    }

    @Test fun `a damaged file is refused and removed`() {
        try { fetcher().fetch("9.9.9", url, "0".repeat(64), apk.size.toLong()); fail("a wrong hash must be refused") } catch (e: UpdateFetcher.BadFile) { /* expected */ }
        assertFalse(File(dir, "qalam-9.9.9.apk").exists())
        assertFalse(File(dir, "qalam-9.9.9.apk.part").exists())
    }

    @Test fun `a file that was already downloaded and checked is used again without asking the server`() {
        fetcher().fetch("9.9.9", url, sha, apk.size.toLong())
        val before = ranges.size
        fetcher().fetch("9.9.9", url, sha, apk.size.toLong())
        assertEquals(before, ranges.size)
    }

    // Wave 2b review (U-1, U-2): the fetcher never hands back a file it did not check, and stops at the declared size.

    @Test fun `a kept file with the right digest but not the declared size is not used`() {
        fetcher().fetch("9.9.9", url, sha, apk.size.toLong())
        try { fetcher().fetch("9.9.9", url, sha, apk.size + 5L); fail("the declared size must hold for a kept file too") } catch (e: IOException) { /* expected */ }
    }

    @Test fun `a checked file that cannot take its final name is an error, never handed back`() {
        File(dir, "qalam-9.9.9.apk").apply { mkdirs(); File(this, "x").writeText("x") } // a folder holds the name
        try { fetcher().fetch("9.9.9", url, sha, apk.size.toLong()); fail("the rename failed") } catch (e: IOException) { /* expected */ }
    }

    @Test fun `an answer longer than the declared size stops at it and is refused`() {
        val percents = ArrayList<Int?>()
        try { fetcher(percents).fetch("9.9.9", url, sha, 1_000); fail("too long") } catch (e: UpdateFetcher.BadFile) { assertTrue(e.message!!, "size" in e.message!!) }
        assertTrue("stopped before reading the whole answer: $percents", percents.isEmpty())
        assertFalse(File(dir, "qalam-9.9.9.apk.part").exists())
    }
}
