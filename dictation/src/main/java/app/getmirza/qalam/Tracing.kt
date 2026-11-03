package app.getmirza.qalam

import java.security.SecureRandom
import java.util.UUID
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Request trace ID (`X-Trace-ID`), same contract as the Mirza backend services:
 * a canonical UUID (v7 when minted here), sent only to Mirza hosts, never to
 * third parties, and never overwriting a valid ID the caller already set.
 */
object Tracing {
    const val HEADER = "X-Trace-ID"

    private val uuidPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    private val internalDomains = listOf("getmirza.ir", "uln.me")
    private val random = SecureRandom()
    private const val MAX_RAW_LENGTH = 64

    /** UUID7: 48-bit ms timestamp, version 7, RFC 9562 layout. */
    fun newTraceId(): String {
        val millis = System.currentTimeMillis() and 0xFFFF_FFFF_FFFFL
        val rand = random.nextLong()
        val msb = (millis shl 16) or (0x7L shl 12) or ((rand ushr 52) and 0xFFFL)
        val lsb = (random.nextLong() and 0x3FFF_FFFF_FFFF_FFFFL) or (0x2L shl 62)
        return UUID(msb, lsb).toString()
    }

    /** The canonical lowercase UUID for [raw], or null when it is missing or malformed. */
    fun sanitize(raw: String?): String? {
        if (raw == null || raw.length > MAX_RAW_LENGTH) return null
        val candidate = raw.trim().lowercase()
        return candidate.takeIf { uuidPattern.matches(it) }
    }

    fun isInternalHost(host: String): Boolean =
        internalDomains.any { host == it || host.endsWith(".$it") }
}

/** Adds `X-Trace-ID` to requests for Mirza hosts (HTTP calls and WebSocket handshakes). */
class TraceInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!Tracing.isInternalHost(request.url.host)) return chain.proceed(request)
        val id = Tracing.sanitize(request.header(Tracing.HEADER)) ?: Tracing.newTraceId()
        return chain.proceed(request.newBuilder().header(Tracing.HEADER, id).build())
    }
}
