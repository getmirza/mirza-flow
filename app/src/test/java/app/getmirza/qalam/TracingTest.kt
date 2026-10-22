package app.getmirza.qalam

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TracingTest {
    private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    /** Runs [url] through the interceptor with no network and returns the request that reached the wire. */
    private fun sent(url: String, preset: String? = null): Request {
        var seen: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(TraceInterceptor())
            .addInterceptor(Interceptor { chain ->
                seen = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body("".toResponseBody())
                    .build()
            })
            .build()
        val builder = Request.Builder().url(url)
        if (preset != null) builder.header(Tracing.HEADER, preset)
        client.newCall(builder.build()).execute().close()
        return seen!!
    }

    @Test
    fun newTraceIdIsCanonicalUuidVersion7() {
        val id = Tracing.newTraceId()
        assertTrue(id, uuid.matches(id))
        assertEquals('7', id[14])
        assertTrue(id, id[19] in "89ab")
    }

    @Test
    fun newTraceIdsAreUnique() {
        assertEquals(1000, (1..1000).map { Tracing.newTraceId() }.toSet().size)
    }

    @Test
    fun sanitizeAcceptsOnlyCanonicalUuid() {
        val id = Tracing.newTraceId()
        assertEquals(id, Tracing.sanitize("  ${id.uppercase()} "))
        assertNull(Tracing.sanitize("not-a-uuid"))
        assertNull(Tracing.sanitize("x".repeat(200)))
        assertNull(Tracing.sanitize(null))
    }

    @Test
    fun internalHostsMatchByDomainSuffixOnly() {
        assertTrue(Tracing.isInternalHost("getmirza.ir"))
        assertTrue(Tracing.isInternalHost("sso.getmirza.ir"))
        assertTrue(Tracing.isInternalHost("mirza.uln.me"))
        assertFalse(Tracing.isInternalHost("evilgetmirza.ir"))
        assertFalse(Tracing.isInternalHost("getmirza.ir.evil.com"))
        assertFalse(Tracing.isInternalHost("huggingface.co"))
    }

    @Test
    fun internalRequestCarriesTraceId() {
        val header = sent("https://getmirza.ir/api/ai/v1/dictation/history").header(Tracing.HEADER)
        assertTrue(header.toString(), uuid.matches(header.orEmpty()))
    }

    @Test
    fun thirdPartyRequestNeverCarriesTraceId() {
        assertNull(sent("https://huggingface.co/x/model.onnx").header(Tracing.HEADER))
    }

    @Test
    fun existingValidHeaderIsKept() {
        val id = Tracing.newTraceId()
        assertEquals(id, sent("https://getmirza.ir/x", preset = id).header(Tracing.HEADER))
    }

    @Test
    fun invalidPresetHeaderIsReplaced() {
        val header = sent("https://getmirza.ir/x", preset = "evil value").header(Tracing.HEADER)
        assertNotEquals("evil value", header)
        assertTrue(uuid.matches(header.orEmpty()))
    }
}
