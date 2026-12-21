package app.getmirza.qalam

import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.Executor
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Optional loopback contract test with ai-toolkit's disposable quality API. */
class QualityWireTest {
    @Test fun sendFieldAndVoice() {
        val port = System.getProperty("quality.wire.port") ?: System.getenv("QUALITY_WIRE_PORT")
        assumeTrue(port != null)
        val endpoint = URI("http://127.0.0.1:${requireNotNull(port).toInt()}/dictation/quality").toURL()
        val codes = mutableListOf<Int>()
        val clock = FakeQualityClock()
        val q = QualityTelemetry({ true }, { true }, { true }, "full", "1.2.7", clock,
            MemoryQualityStore(), { body ->
                repeat(2) {
                    val request = endpoint.openConnection() as HttpURLConnection
                    try {
                        request.instanceFollowRedirects = false
                        request.connectTimeout = 3000
                        request.readTimeout = 8000
                        request.requestMethod = "POST"
                        request.setRequestProperty("Content-Type", "application/json")
                        request.doOutput = true
                        request.outputStream.use { it.write(body.toByteArray()) }
                        codes.add(request.responseCode)
                    } finally {
                        request.disconnect()
                    }
                }
                codes.last() == 204
            }, worker = Executor { it.run() }, aggregateOnly = true, model = "Pixel 8", network = { "wifi" })
        q.inputStarted(false, lang = "fa")
        q.voiceTurn().apply { start(); failed() }
        clock.now = 500
        q.typed("test")
        q.autoApplied()
        q.autoReversed()
        q.inputEnded()
        q.inputStarted(true)
        q.typed("blocked")
        q.inputEnded()
        assertEquals(listOf(204, 204, 204, 204), codes)
    }
}
