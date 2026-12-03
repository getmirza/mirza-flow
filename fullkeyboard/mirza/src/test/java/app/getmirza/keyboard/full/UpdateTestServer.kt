package app.getmirza.keyboard.full

import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.net.InetSocketAddress
import java.security.MessageDigest

/**
 * A small web server on 127.0.0.1 that plays getmirza.ir for the update tests: a `latest.json` (keyboard/UPDATES.md)
 * and the APK it names, with HTTP Range for resumed downloads and an optional cut after some bytes.
 */
class UpdateTestServer(@Volatile var apk: ByteArray = ByteArray(200_000) { (it * 31 % 251).toByte() }) : Closeable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        // Handlers may call back into this server (a refresh during a download): one thread per request.
        executor = java.util.concurrent.Executors.newCachedThreadPool()
    }
    @Volatile var feed: String = "{}"
    @Volatile var listStatus = 200
    /** Bytes the APK answer sends before the connection is cut (-1 = never). */
    @Volatile var cutAfter = -1
    val ranges = java.util.Collections.synchronizedList(ArrayList<String?>())
    @Volatile var listRequests = 0
    /** Milliseconds the list answer waits before it is sent (a slow server). */
    @Volatile var listDelayMs = 0L
    /** Runs once an APK request has come in, before its bytes are sent (e.g. the site changes its list meanwhile). */
    @Volatile var onApkRequest: (() -> Unit)? = null
    /** Where `/r.apk` and `/r.json` send the client (HTTP 302). */
    @Volatile var redirectTo: String = "/k.apk"

    init {
        server.createContext("/latest.json") { ex ->
            listRequests++
            if (listDelayMs > 0) Thread.sleep(listDelayMs)
            val body = feed.toByteArray()
            ex.sendResponseHeaders(listStatus, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.createContext("/k.apk") { ex ->
            val range = ex.requestHeaders.getFirst("Range")
            ranges += range
            onApkRequest?.let { onApkRequest = null; it() }
            val apk = apk
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull() ?: 0
            val body = apk.copyOfRange(from, apk.size)
            ex.responseHeaders.add("Content-Length", body.size.toString())
            ex.sendResponseHeaders(if (from > 0) 206 else 200, body.size.toLong())
            val limit = if (cutAfter >= 0) minOf(cutAfter, body.size) else body.size
            ex.responseBody.write(body, 0, limit)
            ex.responseBody.flush()
            if (cutAfter >= 0) ex.close() else ex.responseBody.close()
        }
        for (path in listOf("/r.apk", "/r.json")) server.createContext(path) { ex ->
            ex.responseHeaders.add("Location", redirectTo)
            ex.sendResponseHeaders(302, -1)
            ex.close()
        }
        server.start()
    }

    val origin get() = "http://127.0.0.1:${server.address.port}"
    val listUrl get() = "$origin/latest.json"
    val apkUrl get() = "$origin/k.apk"
    val sha: String get() = sha256(apk)

    fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Announces version [code] as the list on the site does. */
    fun publish(
        code: Int,
        forced: Boolean = false,
        sha256: String = sha,
        size: Long = apk.size.toLong(),
        minSdk: Int = 26,
        notes: String = "• نوار بالا نسخهٔ تازه را نشان می‌دهد",
        url: String = apkUrl,
        name: String = "1.0.$code-alpha$code",
    ) {
        feed = """{"latest_version":"$name","version_code":$code,"update_url":"$url","size_bytes":$size,""" +
            """"sha256":"$sha256","min_sdk":$minSdk,"forced":$forced,"changelog":"$notes"}"""
    }

    override fun close() = server.stop(0)
}
