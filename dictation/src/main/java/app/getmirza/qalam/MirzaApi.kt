package app.getmirza.qalam

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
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

/**
 * One time limit for several calls in a row ([timeoutMs] 0: none). Each call gets the time left; with none left it
 * throws the same "timeout" a call's own limit throws.
 */
class Deadline(private val timeoutMs: Long, private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val end = nowMs() + timeoutMs

    fun bound(call: okhttp3.Call) {
        if (timeoutMs <= 0) return
        val left = end - nowMs()
        if (left <= 0) throw java.io.InterruptedIOException("timeout")
        call.timeout().timeout(left, TimeUnit.MILLISECONDS)
    }
}

/** The server answers `"title": null` when it has none; `optString` alone reads that as the word "null". */
fun serverTitle(o: JSONObject): String? = if (o.isNull("title")) null else o.optString("title").trim().ifEmpty { null }

/** Thin client for the ai-toolkit dictation endpoints, authenticated with the user's USSO session. */
class MirzaApi(private val prefs: Prefs) {
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .addInterceptor(TraceInterceptor())
        .build()
    /** For [startMeeting] on a server from before `wait: false`: its answer comes only with the result. */
    private val slowHttp by lazy { http.newBuilder().readTimeout(5, TimeUnit.MINUTES).build() }

    val auth = AuthManager(prefs, http)
    /** Sign-in without a browser (phone, Google, Telegram); it shares this client, which keeps no cookies. */
    val nativeSignIn = NativeSignIn(http)
    private val connector = Executors.newSingleThreadExecutor()
    /** Reports have their own thread: on a bad way one waits up to a minute, and the next live link must not wait behind it. */
    private val reporter by lazy { Executors.newSingleThreadExecutor() }

    /**
     * Keeps a ready connection to the server for the rewrite that follows a dictation: a new secure connection
     * costs about half a second, so it is opened while the user talks and again when they stop.
     */
    private val warmer = ConnectionWarmer(Executors.newSingleThreadExecutor()) {
        http.newCall(Request.Builder().url(prefs.apiBase.trimEnd('/') + "/health").get().build()).execute().close()
    }

    /**
     * Owner, 14 Dec 2026 (fastest reaction): the live dictation link opens a new secure connection (about half a second)
     * and refreshes an old sign-in token after the mic is pressed, and the first words wait for both. [prepareRealtime]
     * does both when the keyboard opens. The connection is HTTP/1.1, the protocol of the live socket, so OkHttp reuses
     * it for the socket (a pooled HTTP/2 connection is not used for a WebSocket). Its own thread: the mic never waits.
     */
    private val socketHttp by lazy { http.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build() }
    private val realtimeWarmer = ConnectionWarmer(Executors.newSingleThreadExecutor()) {
        auth.accessToken()
        val way = ways().first()
        if (way.packets) return@ConnectionWarmer // every packet opens its own connection
        if (!routing) return@ConnectionWarmer openLiveConnection(way.relay)
        // The way the link will take is tried now; when it does badly, another one is made ready instead.
        RouteChoice.badAtOpening(way, SLOW_OPEN_MS) { relay ->
            val start = System.nanoTime()
            if (runCatching { openLiveConnection(relay) }.isSuccess) (System.nanoTime() - start) / 1_000_000 else null
        }.forEach { (bad, why) -> poorWay(bad, why) }
    }

    /** Throws when the server does not answer, or answers that it is not there (a relay that was switched off). */
    private fun openLiveConnection(relay: Boolean) =
        socketHttp.newCall(Request.Builder().url(base(relay).trimEnd('/') + "/health").get().build()).execute().use {
            if (routing && !it.isSuccessful) throw IOException("health ${it.code}")
        }

    /** Each packet has a connection of its own: where a line stops one connection after some tens of kilobytes, the next is fresh. */
    private val packetHttp by lazy {
        http.newBuilder().protocols(listOf(Protocol.HTTP_1_1)).connectionPool(okhttp3.ConnectionPool(0, 1, TimeUnit.SECONDS))
            .connectTimeout(5, TimeUnit.SECONDS).writeTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    private inner class HttpPackets(relay: Boolean) : PacketWire {
        private val root = base(relay).trimEnd('/') + "/dictation/packets/" + java.util.UUID.randomUUID().toString().replace("-", "")
        /** One sign-in for the whole session: the gateway keeps a session to the one that opened it. */
        private val token by lazy { auth.accessToken() }

        override fun send(seq: Int, body: ByteArray, end: Boolean, ack: Int) = call("$seq?ack=$ack${if (end) "&end=1" else ""}", body)
        override fun poll(ack: Int) = call("poll?ack=$ack&wait=2500", ByteArray(0))
        override fun close() { call("close", ByteArray(0)) }

        private fun call(path: String, body: ByteArray): PacketAnswer {
            val req = Request.Builder().url("$root/$path").header("Authorization", "Bearer $token").header("Connection", "close")
                .post(body.toRequestBody("application/octet-stream".toMediaType())).build()
            packetHttp.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
                val o = try { JSONObject(raw) } catch (e: org.json.JSONException) { throw IOException("not the gateway's answer") }
                val messages = o.getJSONArray("messages")
                return PacketAnswer(o.getInt("from"), List(messages.length()) { messages.getString(it) }, if (o.isNull("closed")) null else o.getInt("closed"))
            }
        }
    }

    @Volatile private var preparedAtMs = 0L

    /** Readies the live link (token and connection) at most once in [PREPARE_EVERY_MS]; signed-in only. */
    fun prepareRealtime(nowMs: Long = System.currentTimeMillis()) {
        if (!auth.isSignedIn || nowMs - preparedAtMs < PREPARE_EVERY_MS) return
        preparedAtMs = nowMs
        realtimeWarmer.warm()
        if (prefs.keptReports.isNotEmpty()) reporter.execute { sendKeptReports() }
    }

    /** The developer's switch: the relay in Iran goes first. */
    private val relayForced get() = prefs.developer && prefs.dictationViaIran

    /** All the ways are tried by themselves: in the full keyboard, and in a developer's test build of any app. */
    private val auto get() = AppIdentity.findsWay || (prefs.developer && DevReport.testBuild)

    /** More than one way is in use; without it dictation goes straight to the server. */
    private val routing get() = auto || relayForced

    private fun ways() = RouteMemory.shared.order(Way.all(relayForced, auto))
    private fun base(relay: Boolean) = RouteChoice.base(prefs.apiBase, relay)

    /** How many ways a dictation can try before the phone's own engine. */
    val wayCount: Int get() = Way.all(relayForced, auto).size

    /** The way the last dictation audio took, for its record. */
    @Volatile var lastWay: Way = Way.DIRECT_LIVE
        private set

    private fun poorWay(way: Way, why: String) {
        // With no network at all it is not the way's fault.
        if (!prefs.hasNetwork()) return AppLog.d("route", "$way: $why, but the phone has no network")
        RouteMemory.shared.poor(way, RouteChoice.restMs(way, why))
        val next = ways().first()
        AppLog.d("route", "$way did badly: $why; next $next")
        if (routing) logTelemetry("dictation_route_poor", mapOf("route" to way.route, "transport" to way.transport, "failure_reason" to why,
            "next_route" to next.route, "next_transport" to next.transport))
    }

    @Volatile private var liveWay = Way.DIRECT_LIVE

    /** The server does not hear the live link, or it does not open: the next link takes the next way. */
    fun livePoor(why: String) = poorWay(liveWay, why)

    private val json = "application/json".toMediaType()

    /** Blocking (may refresh the token). */
    private fun request(path: String, accessToken: String = auth.accessToken(), base: String = prefs.apiBase) = Request.Builder()
        .url(base.trimEnd('/') + path)
        .header("Authorization", "Bearer $accessToken")

    /**
     * Blocking. Returns (cleaned text, promptic uid). [timeoutMs] > 0 bounds the whole request, a sign-in renewal
     * before it included: each call gets only the time left. [onCall] gets every call (renewal, cleanup) before it is
     * sent, so the keyboard can cancel it (spec ب۶). The defaults keep the voice keyboard's behaviour. [style] asks
     * for a rewrite instead of the cleanup (V4: `formal`, `friendly`, `shorter`, `register`, `english`, `bullets`;
     * keyboard/VOICE_PANEL.md); null sends none, as before.
     */
    fun cleanup(
        text: String,
        transcribeTaskUid: String?,
        mode: String = "speed",
        timeoutMs: Long = 0,
        onCall: (okhttp3.Call) -> Unit = {},
        style: String? = null,
        toneProfile: String? = null,
        targetLanguage: String? = null,
        /** «مرتب کن» of written text: the server uses its layout prompt, not the dictation clean-up. */
        tidy: Boolean = false,
        /** «نویسنده»: the kind of text to write (`write_kind`); the style is then `write`. */
        writeKind: String? = null,
    ): Pair<String, String> {
        // A translation into a chosen language is its own style on the server; the answer echoes it.
        val sentStyle = if (targetLanguage != null) "translate" else if (writeKind != null) "write" else style
        val body = JSONObject().apply {
            put("text", text)
            put("mode", mode)
            if (transcribeTaskUid != null) put("transcribe_task_uid", transcribeTaskUid)
            if (targetLanguage != null) put("target_language", targetLanguage)
            if (writeKind != null) put("write_kind", writeKind)
            if (sentStyle != null) put("style", sentStyle)
            if (tidy && sentStyle == null) put("tidy", true)
            if (toneProfile != null) put("tone_profile", toneProfile)
        }
        val deadline = Deadline(timeoutMs)
        fun bounded(call: okhttp3.Call) {
            deadline.bound(call)
            onCall(call)
        }
        val req = request("/dictation/cleanup", auth.accessToken(onCall = ::bounded))
            .post(body.toString().toRequestBody(json))
            .build()
        val call = http.newCall(req)
        bounded(call)
        call.execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            val out = JSONObject(raw)
            val result = out.getString("text")
            if (sentStyle != null && (out.optString("style") != sentStyle || out.optString("raw_text") != text || result.isBlank())) {
                throw ApiException(502, tr("بازنویسی انجام نشد", "Rewrite failed"))
            }
            return result to out.getString("uid")
        }
    }

    /**
     * Blocking, but short. Asks for a summary, minutes (`meeting_minutes`) or a booklet (`framework`) of a text, written
     * in the text's own language (the server decides it from the text), or a translation (`translate`) into [language].
     * [notes]: the user's marks and notes with their times, which the minutes give weight to. The server only takes the
     * task and answers with where it stands; [meetingTask] asks again until it is done. Asking for the same thing again
     * does not make (or charge for) it twice: the server answers with the task it already has.
     */
    fun startMeeting(
        text: String,
        template: String = "meeting_minutes",
        language: String? = null,
        notes: String? = null,
        notBeforeMs: Long? = null,
    ): MeetingTask {
        val body = JSONObject().apply {
            put("text", text)
            put("template", template)
            put("wait", false)
            language?.let { put("language", it) }
            notes?.let { put("notes", it) }
            // «از نو»: a result the server made before this moment is not handed back.
            notBeforeMs?.let { put("not_before_ms", it) }
        }
        return meetingTask(slowHttp, request("/dictation/meeting/process").post(body.toString().toRequestBody(json)).build())
    }

    /** Blocking, but short. Where the task [uid] of [startMeeting] stands; its result once it is done. */
    fun meetingTask(uid: String): MeetingTask = meetingTask(http, request("/dictation/meeting/process/$uid").get().build())

    private fun meetingTask(client: OkHttpClient, req: Request): MeetingTask =
        client.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            MeetingTask.parse(JSONObject(raw))
        }

    /**
     * Blocking. A short title for a file from its text, in the text's language, or null when the server could not
     * make one in time (it then answers with no title, never an error). About a second.
     */
    fun title(text: String): String? {
        val body = JSONObject().put("text", text.take(TITLE_INPUT_CHARS))
        val req = request("/dictation/title").post(body.toString().toRequestBody(json)).build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return serverTitle(JSONObject(raw))
        }
    }

    /** Non-blocking report of usage/errors to backend for monitoring. */
    fun logTelemetry(event: String, data: Map<String, Any?> = emptyMap()) {
        val keep = auth.isSignedIn && KeptReports.keeps(event, data)
        val body = JSONObject(data).apply {
            put("event", event)
            put("timestamp", System.currentTimeMillis())
            put("app_version", AppIdentity.versionName)
            if (keep) put("event_id", java.util.UUID.randomUUID().toString()) // the same report may arrive twice
        }.toString()
        if (keep) keptReports.add(body)
        reporter.execute {
            if (keep || runCatching { postTelemetry(body) }.isSuccess) sendKeptReports()
        }
    }

    private val keptReports = KeptReports.of(prefs)

    /** Blocking. The reports an earlier bad line held back. */
    private fun sendKeptReports() = keptReports.drain({ auth.isSignedIn && Monitoring.usageAllowed() }, ::postTelemetry)

    private fun postTelemetry(body: String): Int =
        http.newCall(request("/dictation/telemetry").post(body.toRequestBody(json)).build()).execute().use { it.code }

    /**
     * Blocking. One batch of keyboard quality summaries (`{"items":[...]}`, QualityOutbox). True when the batch is done
     * (taken, or refused for good: see [qualityBatchFinished]). The body is never logged and never put in an error message.
     */
    fun postQuality(body: String): Boolean {
        val req = request("/dictation/quality").post(body.toRequestBody(json)).build()
        http.newCall(req).execute().use { res -> return qualityBatchFinished(res.code) }
    }

    /** What the server switched on for this account: the developer report, and the offer of alpha versions. */
    data class Switches(val developer: Boolean, val alphaUpdates: Boolean, val spellMarks: Boolean = false)

    /** Blocking. This account's switches (`GET /dictation/developer`); null when not answered. */
    fun switches(): Switches? = runCatching {
        http.newCall(request("/dictation/developer").get().build()).execute().use { res ->
            if (!res.isSuccessful) return@use null
            val o = JSONObject(res.body?.string().orEmpty())
            Switches(o.getBoolean("developer"), o.optBoolean("alpha_updates", false), o.optBoolean("spell_marks", false))
        }
    }.getOrNull()

    /** Blocking. Stores this installation's phone and app (`PUT /dictation/device`); false when it did not take. */
    fun reportDevice(body: String): Boolean = runCatching {
        http.newCall(request("/dictation/device").put(body.toRequestBody(json)).build()).execute().use { it.isSuccessful }
    }.getOrDefault(false)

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
    fun fetchHistory(query: String? = null, scope: String = "all", limit: Int? = null): List<DictationItem> {
        val path = if (!query.isNullOrBlank()) {
            val encodedQ = java.net.URLEncoder.encode(query.trim(), "UTF-8")
            "/dictation/history?q=$encodedQ&scope=$scope&limit=${limit ?: 50}"
        } else {
            "/dictation/history?limit=${limit ?: 30}&scope=$scope"
        }
        http.newCall(request(path).get().build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return parseHistory(raw)
        }
    }

    /**
     * Blocking. One call to the library API (`/library/...`, hub: docs/LIBRARY_PLAN_2026-11.md). Returns the answer's
     * body ("" for 204). [traceId] ties every call of one sync run together on the server (`X-Trace-ID`); a
     * malformed one is replaced by the app's own. Errors are [ApiException] with the server's status code.
     */
    /** Blocking. [slow]: a model writes the answer (a question to the library), which can take a minute or more. */
    fun libraryCall(method: String, path: String, body: String? = null, traceId: String? = null, slow: Boolean = false): String {
        val builder = request("/library$path")
        Tracing.sanitize(traceId)?.let { builder.header(Tracing.HEADER, it) }
        builder.method(method, body?.toRequestBody(json))
        (if (slow) slowHttp else http).newCall(builder.build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return raw
        }
    }

    /**
     * Blocking. The photo on the account's profile, or null. Read through Mirza's server: the account service refuses
     * the app's sign-in on its own routes (owner, 17 Nov).
     */
    fun fetchProfilePhoto(): String? {
        http.newCall(request("/dictation/profile/photo").get().build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return JSONObject(raw).optString("avatar_url").takeIf { it.startsWith("https://") }
        }
    }

    /**
     * Blocking. Stores [jpeg] as the profile photo: uploads it to the file service with public read (an avatar is
     * shown to others, like on the dashboard), then asks Mirza's server to put its address on the profile (it keeps
     * the rest of the profile). Returns the photo's address.
     */
    fun setProfilePhoto(jpeg: ByteArray): String {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", "avatar.jpg", jpeg.toRequestBody("image/jpeg".toMediaType()))
            .addFormDataPart("public_permission", """{"permission":"read"}""")
            .addFormDataPart("blocking", "true")
            .build()
        val upload = Request.Builder()
            .url("$siteRoot/api/media/v1/f/upload")
            .header("Authorization", "Bearer ${auth.accessToken()}")
            .post(body).build()
        val url = uploadHttp.newCall(upload).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            JSONObject(raw).optString("url").takeIf { it.startsWith("https://") }
                ?: throw ApiException(502, tr("نشانی عکس از سرور نیامد", "The server returned no address for the photo"))
        }
        val set = request("/dictation/profile/photo").post(JSONObject().put("url", url).toString().toRequestBody(json)).build()
        http.newCall(set).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
        }
        return url
    }

    /** Blocking. The keyboard subscription: hours left and live dictations (503 while the server cannot read it). */
    fun subscription(): DictationSubscription {
        http.newCall(request("/dictation/subscription").get().build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return DictationSubscription.parse(raw)
        }
    }

    /**
     * Blocking. Hands a Cafe Bazaar subscription purchase to the shop, which checks it with Bazaar and adds its hours
     * (`POST /api/shop/v1/stores/bazaar/subscriptions`). Safe to repeat. Throws [ApiException] with the shop's code:
     * 402 Bazaar does not know it, 409 it belongs to another account, 503 try again later.
     */
    fun verifyBazaarSubscription(sku: String, purchaseToken: String) {
        val body = JSONObject().put("sku", sku).put("purchase_token", purchaseToken)
        val req = Request.Builder()
            .url("$siteRoot/api/shop/v1/stores/bazaar/subscriptions")
            .header("Authorization", "Bearer ${auth.accessToken()}")
            .post(body.toString().toRequestBody(json))
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
        }
    }

    /**
     * Blocking. Hands a Myket consumable purchase to the shop. Safe to repeat; the caller consumes it only after this
     * returns successfully (`POST /api/shop/v1/stores/myket/purchases`).
     */
    fun verifyMyketPurchase(sku: String, purchaseToken: String) {
        val body = JSONObject().put("sku", sku).put("purchase_token", purchaseToken)
        val req = Request.Builder()
            .url("$siteRoot/api/shop/v1/stores/myket/purchases")
            .header("Authorization", "Bearer ${auth.accessToken()}")
            .post(body.toString().toRequestBody(json))
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
        }
    }

    /**
     * «اعتبار دلخواه»: today's price in rials of [minutes] a year (the shop's live dollar rate).
     * Throws [ApiException] with the shop's code.
     */
    fun keyboardCreditQuote(minutes: Int): Long {
        val req = Request.Builder()
            .url("$siteRoot/api/shop/v1/keyboard/credit-quote?minutes=$minutes")
            .header("Authorization", "Bearer ${auth.accessToken()}")
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return runCatching { JSONObject(raw).getLong("price_irr") }.getOrElse { throw ApiException(res.code, "no price") }
        }
    }

    /** The payment page of [minutes] of custom credit for a year; the shop prices it at the live rate. */
    fun keyboardCreditLink(minutes: Int): String {
        val req = Request.Builder()
            .url("$siteRoot/api/shop/v1/keyboard/credit-purchases")
            .header("Authorization", "Bearer ${auth.accessToken()}")
            .post(JSONObject().put("minutes", minutes).toString().toRequestBody(json))
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            val url = runCatching { JSONObject(raw).optString("redirect_url") }.getOrDefault("")
            if (!url.startsWith("https://")) throw ApiException(res.code, "no payment link")
            return url
        }
    }

    /**
     * Blocking. The payment gateway link of one keyboard package bought on the site (site build only;
     * `POST /api/shop/v1/keyboard/purchases`). The browser opens it; once paid, the shop adds the package's hours.
     * Throws [ApiException] with the shop's code.
     */
    fun keyboardPurchaseLink(sku: String): String {
        val req = Request.Builder()
            .url("$siteRoot/api/shop/v1/keyboard/purchases")
            .header("Authorization", "Bearer ${auth.accessToken()}")
            .post(JSONObject().put("sku", sku).toString().toRequestBody(json))
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            val url = runCatching { JSONObject(raw).optString("redirect_url") }.getOrDefault("")
            if (!url.startsWith("https://")) throw ApiException(res.code, "no payment link")
            return url
        }
    }

    /**
     * Blocking. Reads [text] aloud with Mirza's speech service and returns the MP3 bytes (`POST /openai/v1/audio/speech`;
     * the server picks the voice and charges the user's credit). Keep [text] short (a few paragraphs): a long one is
     * read in parts by the caller.
     */
    fun speech(text: String): ByteArray {
        val body = JSONObject().put("input", text).put("response_format", "mp3").put("language", "fa")
        val req = request("/openai/v1/audio/speech").post(body.toString().toRequestBody(json)).build()
        slowHttp.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, res.body?.string().orEmpty()))
            return res.body?.bytes()?.takeIf { it.isNotEmpty() } ?: throw ApiException(502, "empty audio")
        }
    }

    /** Blocking. The bytes of a photo at [url] (the profile photo), or null. */
    fun fetchImage(url: String): ByteArray? = runCatching {
        http.newCall(Request.Builder().url(url).get().build()).execute().use { if (it.isSuccessful) it.body?.bytes() else null }
    }.getOrNull()

    /**
     * Blocking. The words the person saved in their dictation vocabulary on the server (see [VoiceHints]); null when
     * the answer has no list of words, so the room left is unknown.
     */
    fun vocabularyTerms(): List<String>? =
        http.newCall(request("/dictation/vocabulary").get().build()).execute().use { res ->
            val body = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, body))
            VoiceHints.serverTerms(body)
        }

    /**
     * Blocking. The keyboard's pins kept on the account (`GET /dictation/keyboard-sync`), the raw JSON answer. The
     * account is the signed-in session's; nothing in the request names it.
     */
    fun keyboardSync(): String =
        http.newCall(request("/dictation/keyboard-sync").get().build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            raw
        }

    /** Blocking. Stores [body] (`PUT /dictation/keyboard-sync`: only the fields in it); 409 when the copy moved on. */
    fun putKeyboardSync(body: String): String =
        http.newCall(request("/dictation/keyboard-sync").put(body.toRequestBody(json)).build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            raw
        }

    /** Blocking. Removes the keyboard's pins from the account (`DELETE /dictation/keyboard-sync`). */
    fun deleteKeyboardSync() {
        http.newCall(request("/dictation/keyboard-sync").delete().build()).execute().use { res ->
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, res.body?.string().orEmpty()))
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

    /** `https://getmirza.ir` for an api base of `https://getmirza.ir/api/ai/v1`. */
    private val siteRoot: String get() = prefs.apiBase.trimEnd('/').substringBefore("/api/")

    /** Uploads can take minutes on a slow mobile link; no read/write deadline cuts them short. */
    private val uploadHttp by lazy {
        http.newBuilder()
            .writeTimeout(15, TimeUnit.MINUTES)
            .readTimeout(5, TimeUnit.MINUTES)
            .build()
    }

    /**
     * Blocking. Short dictation fallback when the live socket failed: uploads the PCM as WAV,
     * creates a server transcription task and waits for it (at most [maxWaitMs]).
     */
    fun transcribeBatch(audio: ByteArray, maxWaitMs: Long = 180_000, attemptId: String? = null): String {
        val wav = wavHeader(audio.size.toLong()) + audio
        val poor = { way: Way, e: Exception -> poorWay(way, "file_${e.javaClass.simpleName}") }
        val sides = RouteMemory.shared.order(Way.all(relayForced, routing).map { it.live }.distinct())
        var used = sides.first()
        val url = overWays(sides, poor) { way, last ->
            used = way
            lastWay = way
            val client = if (routing) http.givingUpOnStall(if (last) LAST_STALL_S else STALL_S) else uploadHttp
            uploadMedia(wav.toRequestBody("audio/wav".toMediaType()), "dictation.wav", RouteChoice.base(siteRoot + "/", way.relay).trimEnd('/'), client)
        }
        // 16 kHz mono, 2 bytes a sample. Asked twice, the same attempt is still charged once.
        val uid = overWays(listOf(used) + (sides - used), poor) { way, _ ->
            used = way
            createTranscribe(url, audio.size / (MicRecorder.SAMPLE_RATE * 2.0), attemptId = attemptId, base = base(way.relay))
        }
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (true) {
            // One question with no answer does not lose a text the server is already writing.
            val s = try {
                transcribeStatus(uid, base(used.relay))
            } catch (e: Exception) {
                if (!routing || Thread.currentThread().isInterrupted || !RouteChoice.otherMayHelp(e, used) || System.currentTimeMillis() > deadline) throw e
                used = RouteChoice.other(sides, used)
                Thread.sleep(1_500)
                continue
            }
            when (s.state) {
                TranscribeStatus.State.DONE -> return s.text.orEmpty()
                TranscribeStatus.State.FAILED -> throw ApiException(0, s.error ?: tr("رونویسی ناموفق بود", "Transcription failed"))
                TranscribeStatus.State.RUNNING ->
                    if (System.currentTimeMillis() > deadline) throw ApiException(408, tr("رونویسی طول کشید؛ دوباره تلاش کنید", "Transcription took too long; try again"))
            }
            Thread.sleep(1_500)
        }
    }

    /**
     * Blocking. The whole sound of a dictation after its live links gave out: as packets, straight and then through Iran;
     * then [onPhone] (the phone's own engine, null when it has none); last as one file. Without the other ways, the file.
     * The phone's engine starts beside the packets after [PHONE_BESIDE_MS], and its text is taken once the packets have
     * had [PACKETS_FAIR_MS]: the person waited 19 to 31 s and cancelled (owner, 28 Dec 2026).
     */
    fun transcribeWhole(audio: ByteArray, maxWaitMs: Long = 180_000, attemptId: String? = null, warmMs: Long = 0L, onPhone: (own: ByteArray) -> String? = { null }): String {
        // The phone and the file say no times, so they get only what was not heard before.
        val own = if (warmMs <= 0) audio else audio.copyOfRange((warmMs * 32).toInt().coerceAtMost(audio.size), audio.size)
        val packets = ways().filter { it.packets }
        if (packets.isEmpty()) return transcribeBatch(own, maxWaitMs, attemptId)
        try {
            return besidePhone(PHONE_BESIDE_MS, PACKETS_FAIR_MS, { onPhone(own) }, taken = { DictationEngines.wroteOnPhone(online = true) }) {
                overWays(packets, { way, e -> poorWay(way, "whole_${e.javaClass.simpleName}") }) { way, _ ->
                    packetText(audio, way, attemptId, warmMs) ?: packetText(own, way, attemptId, 0L).orEmpty()
                }
            }
        } catch (e: Exception) {
            if (e is InterruptedException || Thread.currentThread().isInterrupted || (e is ApiException && e.code in listOf(401, 402, 403))) throw e
            AppLog.d("route", "no packets way took the whole sound: ${e.javaClass.simpleName}")
        }
        return transcribeBatch(own, maxWaitMs, attemptId)
    }

    /** Null: the recogniser told no times, so the warm-up could not be left out ([TranscriptAccumulator.untimed]). */
    private fun packetText(audio: ByteArray, way: Way, attemptId: String?, warmMs: Long): String? {
        lastWay = way
        val text = TranscriptAccumulator().apply { startFrom("", warmMs) }
        val result = java.util.concurrent.CompletableFuture<String?>()
        val listener = object : RealtimeListener {
            override fun onOpen() = Unit
            override fun onMessage(message: ServerMessage) {
                text.apply(message)
                if (text.untimed) result.complete(null)
                if (message is ServerMessage.Finished) result.complete(text.liveText)
                if (message is ServerMessage.Error) result.completeExceptionally(ApiException(if (message.noCredit) 402 else 0, message.detail))
            }
            override fun onFailure(error: Throwable) { result.completeExceptionally(error) }
            override fun onClosed() { result.completeExceptionally(IOException("closed before the end")) }
        }
        val link = PacketLink(listener, { realtimeConfigJson(MicRecorder.SAMPLE_RATE, emptyList(), attemptId, purpose = PURPOSE_DICTATION) }, HttpPackets(way.relay))
        val start = PacketLink.nowMs()
        val limitMs = PACKETS_LIMIT_MS + audio.size / 64 // and half the length of the recording
        try {
            link.sendAudio(audio, audio.size)
            link.start().end()
            while (true) {
                try {
                    return result.get(250, TimeUnit.MILLISECONDS).also { if (it == null) link.cancel() }
                } catch (e: java.util.concurrent.TimeoutException) {
                    val now = PacketLink.nowMs()
                    if (now - link.answeredAtMs > PACKETS_SILENT_MS || now - start > limitMs) throw java.net.SocketTimeoutException("packets got no answer")
                } catch (e: java.util.concurrent.ExecutionException) {
                    throw (e.cause as? Exception) ?: e
                }
            }
        } catch (e: Exception) {
            link.cancel()
            if (e is InterruptedException) Thread.currentThread().interrupt()
            throw e
        }
    }

    /** Blocking. Uploads [file] to the media service (as the signed-in user); returns its URL. */
    fun uploadMediaFile(file: java.io.File, mime: String): String {
        val type = mime.toMediaType()
        return uploadMedia(object : okhttp3.RequestBody() {
            override fun contentType() = type
            override fun contentLength() = file.length()
            override fun writeTo(sink: okio.BufferedSink) {
                file.source().use { sink.writeAll(it) }
            }
        }, file.name)
    }

    /** Blocking. Uploads a stream of known [length] (e.g. a MediaStore recording) without copying it to a temp file. */
    fun uploadMediaStream(
        open: () -> java.io.InputStream,
        length: Long,
        mime: String,
        filename: String,
        onSent: (Long) -> Unit = {},
    ): String {
        val type = mime.toMediaType()
        return uploadMedia(object : okhttp3.RequestBody() {
            override fun contentType() = type
            override fun contentLength() = length
            override fun writeTo(sink: okio.BufferedSink) {
                // Copied in pieces so [onSent] can tell how much has gone (the upload percent).
                open().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var sent = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        sink.write(buffer, 0, n)
                        sent += n
                        onSent(sent)
                    }
                }
            }
        }, filename)
    }

    private fun uploadMedia(body: okhttp3.RequestBody, filename: String, root: String = siteRoot, client: OkHttpClient = uploadHttp): String {
        val form = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", MediaNames.uploadName(filename), body)
            .build()
        val req = Request.Builder()
            .url("$root/api/media/v1/f/upload")
            .header("Authorization", "Bearer ${auth.accessToken()}")
            .post(form)
            .build()
        client.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            val out = JSONObject(raw)
            return out.optString("url").ifEmpty { null }
                ?: "$siteRoot/api/media/v1/f/${out.getString("uid")}"
        }
    }

    /** Blocking. Starts a server-side transcription of [fileUrl]; returns the task uid. */
    fun createTranscribe(
        fileUrl: String,
        durationSeconds: Double?,
        clientRef: String? = null,
        processOnly: Boolean = false,
        attemptId: String? = null,
        /** The live links of this recording ([MediaNames.compose]), so the server transcribes only what they missed. */
        compose: JSONObject? = null,
        base: String = prefs.apiBase,
    ): String {
        val body = JSONObject().apply {
            put("file_url", MediaNames.safeUrl(fileUrl))
            if (durationSeconds != null && durationSeconds > 0) put("audio_duration_seconds", durationSeconds)
            put("meta_data", MediaNames.taskMeta(clientRef, processOnly, attemptId).apply { compose?.let { put("compose", it) } })
        }
        val req = request("/transcribes", base = base).post(body.toString().toRequestBody(json)).build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return JSONObject(raw).getString("uid")
        }
    }

    /** Blocking. */
    fun transcribeStatus(uid: String, base: String = prefs.apiBase): TranscribeStatus {
        http.newCall(request("/transcribes/$uid", base = base).get().build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            val o = JSONObject(raw)
            return TranscribeStatus.parse(
                o.optString("task_status").ifEmpty { null },
                if (o.isNull("result")) null else o.optString("result"),
                o.optString("failure_detail").ifEmpty { null },
            )
        }
    }

    /**
     * Blocking. Starts a server task that reads a source into text: `/ocrs` (a document or picture, `file_url`),
     * `/webpages` (a page, `url`), `/youtube` (a video's subtitles, `video_id`), `/transcribes` (a social video,
     * `file_url`). Returns the task uid.
     */
    fun createSourceTask(path: String, body: JSONObject, clientRef: String? = null, processOnly: Boolean = false): String {
        body.put("meta_data", MediaNames.taskMeta(clientRef, processOnly))
        val req = request(path).post(body.toString().toRequestBody(json)).build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            return JSONObject(raw).getString("uid")
        }
    }

    /** Blocking. Where a source task stands; [SourceTask.title] is the page's or video's own title when the server has one. */
    fun sourceTaskStatus(path: String, uid: String): SourceTask {
        http.newCall(request("$path/$uid").get().build()).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw ApiException(res.code, errorMessage(res.code, raw))
            val o = JSONObject(raw)
            val status = TranscribeStatus.parse(
                o.optString("task_status").ifEmpty { null },
                if (o.isNull("result")) null else o.optString("result"),
                o.optString("failure_detail").ifEmpty { o.optString("error").ifEmpty { null } },
            )
            val title = o.optJSONObject("provider_meta")?.let { serverTitle(it) }
            return SourceTask(status, title)
        }
    }

    /** Blocking. Sends a support message to the Mirza team (admin chat on Bale). */
    fun sendSupport(text: String, contact: String?, device: String) {
        val body = JSONObject().apply {
            put("text", text)
            if (!contact.isNullOrBlank()) put("contact", contact.trim())
            put("app", AppIdentity.source)
            put("app_version", "${AppIdentity.versionName} (${AppIdentity.versionCode})")
            put("device", device)
        }
        val req = Request.Builder()
            .url("$siteRoot/api/bot/v1/support/message")
            .header("Authorization", "Bearer ${auth.accessToken()}")
            .post(body.toString().toRequestBody(json))
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                val raw = res.body?.string().orEmpty()
                throw ApiException(
                    res.code,
                    if (res.code == 429) tr("چند دقیقه دیگر دوباره بفرستید", "Send it again in a few minutes") else errorMessage(res.code, raw),
                )
            }
        }
    }

    /**
     * Non-blocking: returns at once; the token refresh and socket open run on
     * a background thread so the IME main thread never touches the network.
     */
    fun openRealtime(
        sampleRate: Int,
        listener: RealtimeListener,
        languageHints: List<String> = emptyList(),
        attemptId: String? = null,
        attemptMode: String? = null,
        purpose: String? = null,
        /** Read when the link opens and its first message is written, not before (spec ص۸). */
        terms: () -> List<String> = { emptyList() },
        /** Asks the server to clean the dictation itself (toolkit 0.1.184); see [realtimeConfigJson]. */
        cleanup: Boolean = false,
        /** See [realtimeConfigJson]; meetings only. */
        linkId: String? = null,
    ): RealtimeSession {
        val way = ways().firstOrNull { !it.packets || purpose == PURPOSE_DICTATION } ?: Way.DIRECT_LIVE
        liveWay = way
        lastWay = way
        if (way.packets) {
            val marking = object : RealtimeListener by listener {
                override fun onFailure(error: Throwable) {
                    if (RouteChoice.otherMayHelp(error, way)) poorWay(way, "link_${error.javaClass.simpleName}")
                    listener.onFailure(error)
                }
                override fun onClosed() = listener.onClosed()
            }
            val config = { realtimeConfigJson(sampleRate, languageHints, attemptId, attemptMode, purpose, terms(), cleanup = cleanup, linkId = linkId) }
            warmer.warm()
            return PacketLink(marking, config, HttpPackets(way.relay)).start().also { it.onEnd = { warmer.warm() } }
        }
        val session = RealtimeSession()
        connector.execute {
            // Any exception here would otherwise end the process on this thread.
            connectGuarded(listener) {
                val token = auth.accessToken()
                val req = Request.Builder()
                    .url(realtimeUrl(base(way.relay)))
                    .header("Authorization", "Bearer $token")
                    .build()
                session.attach(http.newWebSocket(req, socketListener(way, session, sampleRate, listener, languageHints, attemptId, attemptMode, purpose, terms, cleanup, linkId)))
            }
            warmer.warm()
        }
        session.onEnd = { warmer.warm() }
        return session
    }

    private fun socketListener(
        way: Way,
        session: RealtimeSession,
        sampleRate: Int,
        listener: RealtimeListener,
        languageHints: List<String>,
        attemptId: String?,
        attemptMode: String?,
        purpose: String?,
        terms: () -> List<String>,
        cleanup: Boolean,
        linkId: String?,
    ) =
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                connectGuarded(listener) {
                    session.ready(webSocket, realtimeConfigJson(sampleRate, languageHints, attemptId, attemptMode, purpose, terms(), cleanup = cleanup, linkId = linkId))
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
                else listener.onClosed()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                // A link the app itself ended, or one the server refused, says nothing about the way.
                if (!session.givenUp && response?.code !in listOf(401, 402, 403)) {
                    poorWay(way, "link_${t.javaClass.simpleName}")
                }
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
        // Only a plain-Persian message from the server reaches the user; anything else becomes a sentence about the
        // case (UserErrors), never "خطای سرور (۴۰۳)".
        return UserErrors.serverText(fromBody) ?: UserErrors.text(ApiException(code, ""))
    }

    private companion object {
        /** The server keeps an idle connection about a minute; once in 30 s keeps one ready without load. */
        const val PREPARE_EVERY_MS = 30_000L
        /** A new connection that takes longer than this will not carry live speech well. */
        const val SLOW_OPEN_MS = 3_000L
        /** No byte moved for this long: the file goes the other way; with no other way left, it is given longer. */
        /** Packets with no answer for this long: the next way. */
        val PHONE_BESIDE_MS: Long get() = RemoteFlags.number(RemoteFlags.PHONE_BESIDE_MS).toLong()
        val PACKETS_FAIR_MS: Long get() = RemoteFlags.number(RemoteFlags.PACKETS_FAIR_MS).toLong()
        val PACKETS_SILENT_MS: Long get() = RemoteFlags.number(RemoteFlags.PACKETS_SILENT_MS).toLong()
        val PACKETS_LIMIT_MS: Long get() = RemoteFlags.number(RemoteFlags.PACKETS_LIMIT_MS).toLong()
        const val STALL_S = 12L
        const val LAST_STALL_S = 45L
        /** The server reads only the opening of a text for its title; no need to send more. */
        const val TITLE_INPUT_CHARS = 3000
    }
}

interface RealtimeListener {
    fun onOpen()
    fun onMessage(message: ServerMessage)
    fun onFailure(error: Throwable)

    /** The server closed the connection normally (a time limit, a restart). Most listeners do not need to know. */
    fun onClosed() {}
}

/**
 * Runs [open] on [executor] to open a pooled connection ahead of need. A call while one is running is dropped,
 * and a failure is ignored: the real request opens its own connection then.
 */
class ConnectionWarmer(private val executor: java.util.concurrent.Executor, private val open: () -> Unit) {
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)

    fun warm() {
        if (!running.compareAndSet(false, true)) return
        try {
            executor.execute {
                try {
                    open()
                } catch (_: Exception) {
                } finally {
                    running.set(false)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            running.set(false)
        }
    }
}

open class RealtimeSession {
    @Volatile private var socket: WebSocket? = null
    @Volatile private var cancelled = false

    /** The app gave this link up; what the socket says after is not news. */
    val givenUp: Boolean get() = cancelled

    /**
     * True once the config is on the wire. Audio goes straight to the socket only then: before it, OkHttp would write
     * it ahead of the config and the server drops audio that comes before the config (the lost first seconds).
     */
    @Volatile private var live = false
    private val sendLock = Any()

    /** Runs when the user stops; the client readies the rewrite connection while the server finishes the text. */
    @Volatile var onEnd: (() -> Unit)? = null
    private val pendingAudio = java.util.concurrent.ConcurrentLinkedQueue<ByteString>()

    /** Called from the connector thread; honours a cancel that came first. */
    fun attach(ws: WebSocket) {
        socket = ws
        if (cancelled) {
            ws.cancel()
        }
    }

    /** Called when the link opens: the config first, then the audio held so far, then live audio. */
    fun ready(ws: WebSocket, config: String) = synchronized(sendLock) {
        if (cancelled) return
        ws.send(config)
        while (true) {
            val chunk = pendingAudio.poll() ?: break
            ws.send(chunk)
        }
        live = true
        if (endHeld) ws.send(END)
    }

    /** How long, after the user stops, to wait for the last words before inserting what is already there. */
    open val finishGraceMs: Long get() = 1500

    /** Silence of the server for this long while the person speaks: the link has stalled. */
    open val stallMs: Long get() = DictationController.STALL_MS

    /** True when the words come from recognition on the phone, not over the network. */
    open val onDevice: Boolean get() = false

    /** The phone's words are there at the stop and the server's text may take their place ([PhoneFirstSession]). */
    open val betterTextFollows: Boolean get() = false

    /** The person waits with nothing in the field: a better text that is not here soon is not worth it. */
    open fun hurry() = Unit

    /**
     * The phone's speech model that decoded every text of this session so far ([onDevice]); null for the server, and
     * when it is not known or more than one model decoded.
     */
    open val model: OfflineModelInfo? get() = null

    /** Hears every piece of audio this link sends ([OnlineVoiceFilter]). */
    @Volatile var onAudio: ((ByteArray, Int) -> Unit)? = null

    open fun sendAudio(buffer: ByteArray, length: Int) {
        onAudio?.invoke(buffer, length)
        val bytes = buffer.toByteString(0, length)
        synchronized(sendLock) {
            val ws = socket
            if (live && ws != null) ws.send(bytes) else if (!cancelled) pendingAudio.add(bytes)
        }
    }

    /** Bytes accepted but not yet written to the network; used for file-upload backpressure. */
    open fun queuedBytes(): Long = (socket?.takeIf { live }?.queueSize() ?: 0L) + pendingAudio.sumOf { it.size.toLong() }

    /** The end came before the link was open: it goes after the config and the audio held so far ([ready]). */
    private var endHeld = false

    open fun end() {
        synchronized(sendLock) {
            val ws = socket
            if (live && ws != null) ws.send(END) else endHeld = true
        }
        onEnd?.invoke()
    }

    open fun cancel() {
        synchronized(sendLock) {
            cancelled = true
            pendingAudio.clear()
        }
        socket?.cancel()
    }

    private companion object { const val END = """{"type":"end"}""" }
}

/**
 * Names and links of uploaded recordings. A recording is called e.g. "ضبط 2026-10-30 13.12.ogg"; the server puts
 * that name into the file's link as it is, and the transcription service rejects a link with a space in it.
 * So the upload goes without spaces, and a link saved earlier (with spaces) is fixed before it is used.
 */
object MediaNames {
    /**
     * `meta_data` of a transcription or reading task. [clientRef] is the library's fixed id for the file, so the server
     * joins the task to the file's library entry (and a resend joins the same one). [processOnly]: the user wants
     * the text but not the entry in the library list; nothing is deleted either way.
     */
    fun taskMeta(clientRef: String?, processOnly: Boolean, attemptId: String? = null): JSONObject = JSONObject()
        .put("source", AppIdentity.source).put("app_version", AppIdentity.versionName).apply {
            if (clientRef != null) put("client_ref", clientRef)
            if (processOnly) put("mode", "process_only")
            // One dictation is charged once across its live link and batch fallback.
            if (attemptId != null) put("attempt_id", attemptId)
        }

    /**
     * `meta_data.compose` of a recording's file task: its length and where in it each live link began. Null (send
     * nothing, the server transcribes the whole file as before) without a length or a link.
     */
    fun compose(durationMs: Long, links: List<Pair<String, Long>>): JSONObject? {
        if (durationMs <= 0 || links.isEmpty()) return null
        return JSONObject().put("duration_ms", durationMs).put(
            "links",
            org.json.JSONArray(links.map { (id, startMs) -> JSONObject().put("id", id).put("start_ms", startMs) }),
        )
    }

    fun uploadName(name: String): String = name.trim().replace(Regex("\\s+"), "_").ifEmpty { "recording" }

    fun safeUrl(url: String): String = url.trim().replace(Regex("\\s"), "%20")
}

/**
 * Blocking. [server]'s text. When it takes longer than [besideMs], or fails, [phone] works too, and its text (null: it
 * has none) is the answer when the server's has not come within [fairMs]; [taken] is told then. The one not taken is
 * interrupted. A server that says who may not dictate (401, 402, 403) is the answer at once.
 */
internal fun besidePhone(besideMs: Long, fairMs: Long, phone: () -> String?, taken: () -> Unit = {}, server: () -> String): String {
    val pool = java.util.concurrent.Executors.newFixedThreadPool(2) { r -> Thread(r, "mirza-whole").apply { isDaemon = true } }
    try {
        val start = System.nanoTime()
        var failed: Exception? = null
        val online = pool.submit(java.util.concurrent.Callable { server() })
        /** The server's text once it is there, waiting till [untilMs]; null: not yet, or it [failed]. */
        fun answer(untilMs: Long): String? {
            if (failed != null) return null
            return try {
                online.get((untilMs - (System.nanoTime() - start) / 1_000_000).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            } catch (e: java.util.concurrent.TimeoutException) {
                null
            } catch (e: java.util.concurrent.ExecutionException) {
                val cause = (e.cause as? Exception) ?: e
                if (cause is ApiException && cause.code in listOf(401, 402, 403)) throw cause
                failed = cause
                null
            }
        }
        answer(besideMs)?.let { return it }
        val own = pool.submit(java.util.concurrent.Callable { runCatching(phone).getOrNull() })
        answer(fairMs)?.let { return it }
        while (!own.isDone && failed == null) answer((System.nanoTime() - start) / 1_000_000 + 200)?.let { return it }
        own.get()?.takeIf { it.isNotBlank() }?.let { taken(); return it }
        return answer(Long.MAX_VALUE / 2) ?: throw failed!!
    } finally {
        pool.shutdownNow()
    }
}
