package app.getmirza.qalam

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.source
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ApiException(val code: Int, message: String) : IOException(message)

/** Thin client for the ai-toolkit dictation endpoints, authenticated with the user's USSO session. */
class MirzaApi(private val prefs: Prefs) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .addInterceptor(TraceInterceptor())
        .build()

    val auth = AuthManager(prefs, http)
    private val connector = Executors.newSingleThreadExecutor()

    private val json = "application/json".toMediaType()

    /** Blocking (may refresh the token). */
    private fun request(path: String) = Request.Builder()
        .url(prefs.apiBase.trimEnd('/') + path)
        .header("Authorization", "Bearer ${auth.accessToken()}")

    /** Blocking. Returns (cleaned text, promptic uid). */
    fun cleanup(text: String, transcribeTaskUid: String?, mode: String = "speed"): Pair<String, String> {
        val body = JSONObject().apply {
            put("text", text)
            put("mode", mode)
            if (transcribeTaskUid != null) put("transcribe_task_uid", transcribeTaskUid)
        }
        val req = request("/dictation/cleanup")
            .post(body.toString().toRequestBody(json))
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            val out = JSONObject(raw)
            return out.getString("text") to out.getString("uid")
        }
    }

    /** Blocking. Process meeting transcript into minutes, pamphlet, or summary. */
    fun processMeeting(text: String, template: String = "minutes"): Pair<String, String> {
        val body = JSONObject().apply {
            put("text", text)
            put("template", template)
        }
        val req = request("/dictation/meeting/process")
            .post(body.toString().toRequestBody(json))
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            val out = JSONObject(raw)
            return out.getString("result") to out.getString("uid")
        }
    }

    /** Non-blocking report of usage/errors to backend for monitoring. */
    fun logTelemetry(event: String, data: Map<String, Any?> = emptyMap()) {
        connector.execute {
            try {
                val jsonBody = JSONObject(data).apply {
                    put("event", event)
                    put("timestamp", System.currentTimeMillis())
                    put("app_version", BuildConfig.VERSION_NAME)
                }
                val req = request("/dictation/telemetry")
                    .post(jsonBody.toString().toRequestBody(json))
                    .build()
                http.newCall(req).execute().close()
            } catch (_: Exception) {}
        }
    }

    /** Checks for updates and dynamic config from backend. */
    fun fetchAppConfig(): JSONObject? {
        return try {
            val req = request("/dictation/config").get().build()
            http.newCall(req).execute().use { res ->
                if (res.isSuccessful) JSONObject(res.body?.string().orEmpty()) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Blocking. Returns wallet summary (coins, debt, minutes remaining). */
    fun getWallet(): JSONObject {
        val req = request("/dictation/wallet").get().build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return JSONObject(raw)
        }
    }

    /** Blocking. Recent cleanups / full-text search across dictations, transcriptions, and OCR. */
    fun fetchHistory(query: String? = null, scope: String = "all"): List<DictationItem> {
        val path = if (!query.isNullOrBlank()) {
            val encodedQ = java.net.URLEncoder.encode(query.trim(), "UTF-8")
            "/dictation/history?q=$encodedQ&scope=$scope&limit=50"
        } else {
            "/dictation/history?limit=30&scope=$scope"
        }
        http.newCall(request(path).get().build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return parseHistory(raw)
        }
    }

    /** Blocking. Confirms the session works against ai-toolkit. */
    fun ping() {
        http.newCall(request("/dictation/vocabulary").get().build()).execute().use { res ->
            if (!res.isSuccessful) {
                throw ApiException(res.code, errorMessage(res.code, res.body?.string().orEmpty()))
            }
        }
    }

    /**
     * Blocking. Upload raw PCM audio (16 kHz mono s16le) for async batch transcription.
     * Returns the transcript text.
     */
    fun transcribeBatch(audio: ByteArray): String =
        transcribeBatch(audio.toRequestBody("application/octet-stream".toMediaType()))

    /** Blocking. Same as [transcribeBatch], streaming a PCM file so a long recording is never held in memory. */
    fun transcribeBatchFile(file: java.io.File): String {
        val octet = "application/octet-stream".toMediaType()
        return transcribeBatch(object : okhttp3.RequestBody() {
            override fun contentType() = octet
            override fun contentLength() = file.length()
            override fun writeTo(sink: okio.BufferedSink) {
                file.source().use { sink.writeAll(it) }
            }
        })
    }

    private fun transcribeBatch(audio: okhttp3.RequestBody): String {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("audio", "recording.pcm", audio)
            .addFormDataPart("audio_format", "pcm_s16le")
            .addFormDataPart("sample_rate", "16000")
            .addFormDataPart("language_hints", "fa,en")
            .build()
        val req = request("/transcribes")
            .post(body)
            .build()
        // Use a longer timeout for batch uploads
        val longHttp = http.newBuilder()
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
        longHttp.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return JSONObject(raw).getString("text")
        }
    }

    /**
     * Non-blocking: returns at once; the token refresh and socket open run on
     * a background thread so the IME main thread never touches the network.
     */
    fun openRealtime(sampleRate: Int, listener: RealtimeListener, languageHints: List<String> = emptyList()): RealtimeSession {
        val session = RealtimeSession()
        connector.execute {
            // Any exception here would otherwise end the process on this thread.
            connectGuarded(listener) {
                val token = auth.accessToken()
                val req = Request.Builder()
                    .url(realtimeUrl(prefs.apiBase))
                    .header("Authorization", "Bearer $token")
                    .build()
                session.attach(http.newWebSocket(req, socketListener(session, sampleRate, listener, languageHints)))
            }
        }
        return session
    }

    private fun socketListener(
        session: RealtimeSession,
        sampleRate: Int,
        listener: RealtimeListener,
        languageHints: List<String>,
    ) =
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                connectGuarded(listener) {
                    webSocket.send(realtimeConfigJson(sampleRate, languageHints))
                    session.flushQueuedAudio(webSocket)
                    listener.onOpen()
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                connectGuarded(listener) { listener.onMessage(parseServerMessage(text)) }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = Unit

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                if (code == 4401) listener.onFailure(ApiException(401, "unauthorized"))
                else if (code == 4403) listener.onFailure(ApiException(403, "service unavailable"))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                listener.onFailure(t)
            }
        }

    private fun errorMessage(code: Int, raw: String): String {
        val fromBody = try {
            val obj = JSONObject(raw)
            obj.optJSONObject("message")?.optString("fa")?.ifEmpty { null }
                ?: obj.optString("detail").ifEmpty { null }
        } catch (_: Exception) {
            null
        }
        return fromBody ?: when (code) {
            401, 403 -> "دوباره وارد حساب میرزا شوید"
            402 -> "اعتبار کافی نیست"
            408 -> "زمان انتظار پاسخ سرور به پایان رسید (تایم‌اوت)"
            else -> "خطای سرور ($code)"
        }
    }
}

interface RealtimeListener {
    fun onOpen()
    fun onMessage(message: ServerMessage)
    fun onFailure(error: Throwable)
}

open class RealtimeSession {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var cancelled = false
    private val pendingAudio = java.util.concurrent.ConcurrentLinkedQueue<ByteString>()

    /** Called from the connector thread; honours a cancel that came first. */
    internal fun attach(ws: WebSocket) {
        socket = ws
        if (cancelled) {
            ws.cancel()
        }
    }

    internal fun flushQueuedAudio(ws: WebSocket) {
        while (true) {
            val chunk = pendingAudio.poll() ?: break
            ws.send(chunk)
        }
    }

    open fun sendAudio(buffer: ByteArray, length: Int) {
        val bytes = buffer.toByteString(0, length)
        val ws = socket
        if (ws != null) {
            ws.send(bytes)
        } else if (!cancelled) {
            pendingAudio.add(bytes)
        }
    }

    /** Bytes accepted but not yet written to the network; used for file-upload backpressure. */
    open fun queuedBytes(): Long = socket?.queueSize() ?: pendingAudio.sumOf { it.size.toLong() }

    open fun end() {
        socket?.send("""{"type":"end"}""")
    }

    open fun cancel() {
        cancelled = true
        pendingAudio.clear()
        socket?.cancel()
    }
}
