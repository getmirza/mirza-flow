package ir.getmirza.flow

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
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
        .build()

    val auth = AuthManager(prefs, http)
    private val connector = Executors.newSingleThreadExecutor()

    private val json = "application/json".toMediaType()

    /** Blocking (may refresh the token). */
    private fun request(path: String) = Request.Builder()
        .url(prefs.apiBase.trimEnd('/') + path)
        .header("Authorization", "Bearer ${auth.accessToken()}")

    /** Blocking. Returns (cleaned text, promptic uid). */
    fun cleanup(text: String, transcribeTaskUid: String?): Pair<String, String> {
        val body = JSONObject().put("text", text)
        if (transcribeTaskUid != null) body.put("transcribe_task_uid", transcribeTaskUid)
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

    /** Blocking. Confirms the session works against ai-toolkit. */
    fun ping() {
        http.newCall(request("/dictation/vocabulary").get().build()).execute().use { res ->
            if (!res.isSuccessful) {
                throw ApiException(res.code, errorMessage(res.code, res.body?.string().orEmpty()))
            }
        }
    }

    /**
     * Non-blocking: returns at once; the token refresh and socket open run on
     * a background thread so the IME main thread never touches the network.
     */
    fun openRealtime(sampleRate: Int, listener: RealtimeListener): RealtimeSession {
        val session = RealtimeSession()
        connector.execute {
            val token = try {
                auth.accessToken()
            } catch (e: Exception) {
                listener.onFailure(e)
                return@execute
            }
            val req = Request.Builder()
                .url(realtimeUrl(prefs.apiBase))
                .header("Authorization", "Bearer $token")
                .build()
            session.attach(http.newWebSocket(req, socketListener(sampleRate, listener)))
        }
        return session
    }

    private fun socketListener(sampleRate: Int, listener: RealtimeListener) =
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(realtimeConfigJson(sampleRate))
                listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                listener.onMessage(parseServerMessage(text))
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

    /** Called from the connector thread; honours a cancel that came first. */
    internal fun attach(ws: WebSocket) {
        socket = ws
        if (cancelled) ws.cancel()
    }

    open fun sendAudio(buffer: ByteArray, length: Int) {
        socket?.send(buffer.toByteString(0, length))
    }

    open fun end() {
        socket?.send("""{"type":"end"}""")
    }

    open fun cancel() {
        cancelled = true
        socket?.cancel()
    }
}
