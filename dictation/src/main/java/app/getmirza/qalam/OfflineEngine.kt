package app.getmirza.qalam

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.File

/** Which speech engine a dictation uses. */
enum class Engine { ONLINE, OFFLINE }

/**
 * The offline engine is always one tap away, even with a paid plan: [preferOffline] is the user's
 * choice. When the chosen engine cannot work (no model yet, signed out, no network) the other one
 * takes over, so dictation never just fails because of a setting.
 */
fun chooseEngine(preferOffline: Boolean, modelReady: Boolean, signedIn: Boolean, online: Boolean): Engine = when {
    preferOffline && modelReady -> Engine.OFFLINE
    signedIn && online -> Engine.ONLINE
    modelReady -> Engine.OFFLINE
    else -> Engine.ONLINE // nothing better: the usual retry and error path explains what is wrong
}

/**
 * Loads the downloaded speech model once and decodes utterances with the engine pack (see
 * [EnginePack]); one decode at a time. The engine's classes come from the pack, not from the app.
 */
class OfflineEngine private constructor(private val context: Context) : OfflineDecoder, LiveDecoder {
    @Volatile private var bridge: SpeechBridge? = null
    /** The model file [bridge] was loaded from; another choice means loading again. */
    private var loadedPath: String? = null
    /** The model [bridge] was loaded from. Read and written only under this engine's lock, with [bridge]. */
    private var loaded: OfflineModelInfo? = null

    @Synchronized
    override fun prepare() {
        val spec = OfflineModels.current(context)
        val dir = OfflineModel.find(context, spec) ?: throw IllegalStateException(tr("مدل آفلاین دانلود نشده است", "The offline model isn't downloaded"))
        // The model too, not only its folder: languages of one pack share the folder, and the bridge hears one of them.
        if (bridge != null && loadedPath == dir.absolutePath && loaded?.id == spec.id) return
        release()
        fun path(name: String) = File(dir, name).absolutePath
        val started = System.currentTimeMillis()
        AppLog.d("engine", "loading offline engine (${spec.runtime}) and model ${spec.id} (${spec.language}, ${spec.runtime})")
        try {
            bridge = when (spec.runtime) {
                ModelRuntime.NEMO_CTC -> SherpaBridge(EnginePack.classLoader(context), path(OfflineModel.MODEL_ONNX), path(OfflineModel.TOKENS_TXT))
                ModelRuntime.STREAMING_TRANSDUCER -> SherpaStreamingBridge(
                    EnginePack.classLoader(context), path("encoder.onnx"), path("decoder.onnx"), path("joiner.onnx"), path(OfflineModel.TOKENS_TXT), spec.languagePrompt,
                )
                ModelRuntime.TINYASR -> TinyAsrBridge(path(OfflineModel.MODEL_TZF), path(OfflineModel.VAD_ONNX), spec.languagePrompt ?: spec.language)
            }
            loadedPath = dir.absolutePath
            loaded = OfflineModelInfo(spec.id, spec.language)
        } catch (e: Throwable) {
            // Reflection wraps the real cause; the log should show it.
            val real = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            AppLog.e("engine", "loading the offline engine failed", real)
            Report.problem("offline_engine_load_failed", "model=${spec.id}: ${real.message ?: real::class.java.simpleName}", real)
            throw real
        }
        AppLog.d("engine", "offline engine ready in ${System.currentTimeMillis() - started} ms")
    }

    @Synchronized
    override fun decode(samples: FloatArray): String {
        prepare()
        val b = bridge!!
        val started = System.currentTimeMillis()
        val text = b.decode(samples)
        AppLog.d("engine", "decoded ${samples.size / 16} ms of audio in ${System.currentTimeMillis() - started} ms -> ${text.length} characters")
        return text
    }

    /** The decode and the model it ran on, in one hold of the lock: a reload cannot come between them. */
    @Synchronized
    override fun decodeTagged(samples: FloatArray): Decoded = Decoded(decode(samples), loaded)

    /** True when the chosen model decodes live ([ModelRuntime.isLive]); then [openLive] works. */
    override fun isLive(): Boolean = OfflineModels.current(context).runtime.isLive

    /**
     * A live stream on the loaded model. Every call on it holds this engine's lock and fails cleanly when the model
     * was released or replaced meanwhile (the user switched models during a dictation), never on freed memory.
     */
    @Synchronized
    override fun openLive(): LiveStream {
        prepare()
        val owner = bridge as? LiveBridge ?: throw IllegalStateException("the chosen model is not a streaming model")
        val live = owner.openStream()
        val info = loaded
        val engine = this
        return object : LiveStream {
            override val model: OfflineModelInfo? = info
            private fun <T> guarded(block: () -> T): T = synchronized(engine) {
                check(bridge === owner) { "the offline model changed during the dictation" }
                block()
            }
            override fun accept(samples: FloatArray) = guarded { live.accept(samples) }
            override fun text(): String = guarded { live.text() }
            override fun finish(): String = guarded { live.finish() }
            override fun close() = synchronized(engine) { if (bridge === owner) live.close() }
        }
    }

    /** Frees the model's memory (e.g. after the user deletes it). */
    @Synchronized
    fun release() {
        runCatching { bridge?.close() }
        bridge = null
        loadedPath = null
        loaded = null
    }

    /** Frees the memory only when [model] is the loaded one. */
    @Synchronized
    fun release(model: OfflineModelSpec) { if (loaded?.id == model.id) release() }

    companion object {
        @Volatile private var instance: OfflineEngine? = null

        fun get(context: Context): OfflineEngine =
            instance ?: synchronized(this) { instance ?: OfflineEngine(context.applicationContext).also { instance = it } }

        /** True unless the phone says it has no working network; unknown counts as online. */
        fun isOnline(context: Context): Boolean = runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }.getOrDefault(true)
    }
}

/** The panel's lines when there is no internet (owner, 4 Dec). */
object NoInternet {
    /** No internet and the offline model is on the phone: the dictation is written on the phone. */
    fun offlineWritten(): String = tr("اینترنت نیست؛ آفلاین نوشته شد.", "No internet; written offline.")

    /** No internet and no offline model: say clearly what is missing without detouring to Settings. */
    fun needsModel(): String =
        tr("اینترنت نیست؛ پشتیبان آفلاین روی گوشی نیست.", "No internet; the offline backup isn't on the phone.")

    /** Internet is there but the server link failed, and the offline model on the phone writes the dictation (owner, 13 Dec). */
    fun serverFailedOffline(): String =
        tr("اتصال به سرور خطا خورد؛ از مدل آفلاین استفاده می‌کنیم.", "The server connection failed; using the offline model.")

    /** Under the microphone while idle and signed out (owner, 13 Dec). */
    fun signedOut(): String = tr("signed_out", "وارد حساب نشده‌اید.", "You are not signed in.")

    /** Under the microphone while idle and no offline model is on the phone, in every case (owner, 13 Dec). */
    fun suggestDownload(): String =
        tr("suggest_download", "مدل آفلاین را دانلود کنید تا هنگام قطعی اینترنت هم بنویسید.", "Download the offline model to keep dictating when the internet is down.")

    /**
     * The one line under the idle microphone, or null. Signed out comes first (nothing online works), then the
     * download suggestion when no offline model is on the phone.
     */
    fun idleHint(signedIn: Boolean, modelReady: Boolean): String? = when {
        !signedIn -> signedOut()
        !modelReady -> suggestDownload()
        else -> null
    }
}

/** Picks the engine for each dictation and opens its session; remembers what it picked for the text cleanup step. */
object DictationEngines {
    private val ahead = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "mirza-model-ahead").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    }
    private val aheadBusy = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * Owner, 14 Dec 2026 (fast model loading): when the next dictation will use the phone's engine, its model loads
     * now, when the keyboard opens, instead of after the mic is pressed (the first words waited for the load). The
     * choice and the load run off the main thread; a loaded model returns at once ([OfflineEngine.prepare]).
     */
    fun prepareAhead(context: Context, prefs: Prefs, signedIn: Boolean, phoneFirst: Boolean = false) {
        if (!aheadBusy.compareAndSet(false, true)) return
        val app = context.applicationContext
        try {
            ahead.execute {
                try {
                    val engine = chooseEngine(prefs.useOfflineModel, prefs.isOfflineModelDownloaded(), signedIn, serverUsable(app))
                    if (engine == Engine.OFFLINE || (phoneFirst && phoneFirstReady(app))) {
                        runCatching { OfflineEngine.get(app).prepare() }
                        runCatching { OwnVoiceStore.prepare(app) }
                    }
                } finally {
                    aheadBusy.set(false)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            aheadBusy.set(false)
        }
    }

    /**
     * The server can take a dictation now: the phone is online and the server's switch for online dictation is on
     * ([RemoteFlags.DICTATION_ONLINE]). Off, the phone's engine is chosen as with no internet.
     */
    fun serverUsable(context: Context): Boolean = RemoteFlags.on(RemoteFlags.DICTATION_ONLINE) && OfflineEngine.isOnline(context)

    /** The model whose live decoding failed in this run of the app: online dictation goes on without it. */
    @Volatile private var failedLive: String? = null

    /** The phone can write beside the server ([PhoneFirstSession]): a live model is on it, and it has the memory. */
    private fun phoneFirstReady(context: Context): Boolean = RemoteFlags.on(RemoteFlags.DICTATION_PHONE_FIRST) &&
        OfflineSetup.isReady(context) && OfflineEngine.get(context).isLive() && OfflineModels.current(context).id != failedLive &&
        context.getSystemService(android.app.ActivityManager::class.java)?.isLowRamDevice != true

    /** Cleanup is a server call, so a dictation that ran offline skips it. */
    @Volatile var lastWasOffline = false
        private set

    /** The last dictation started with no internet, as the phone reported it when the recording started (the panel says so). */
    @Volatile var lastNoInternet = false
        private set

    /** The last dictation moved to the phone's model because the server link failed while the internet was there. */
    @Volatile var lastServerFallback = false
        private set

    /**
     * The phone's own engine for a recording whose link did not open ([DictationPorts.openOnPhone]); null when no model is
     * on the phone.
     */
    fun openOnPhone(context: Context, listener: RealtimeListener): RealtimeSession? {
        if (!OfflineSetup.isReady(context)) return null
        wroteOnPhone(OfflineEngine.isOnline(context))
        return phoneSession(context, listener)
    }

    /** The text of this dictation is the phone's own; [online]: only because no server way took it. */
    fun wroteOnPhone(online: Boolean) {
        lastWasOffline = true
        lastServerFallback = online
    }

    private fun phoneSession(context: Context, listener: RealtimeListener): RealtimeSession {
        val offline = OfflineEngine.get(context)
        val gate = OwnVoiceStore.gate(context)
        return if (offline.isLive()) LiveOfflineSession(offline, listener, gate = gate) else OfflineSession(offline, listener, gate = gate)
    }

    /**
     * Blocking. A whole recording read by the phone's own engine, with its model's language; null when the phone has no
     * model or it wrote nothing. The last way of a dictation no server way took (owner, 28 Dec 2026). It may work beside a
     * server way, so whoever takes its text says so ([wroteOnPhone]).
     */
    fun phoneText(context: Context, audio: ByteArray, waitMs: Long = 30_000 + audio.size / 32L): Pair<String, String?>? {
        val text = TranscriptAccumulator()
        val done = java.util.concurrent.CountDownLatch(1)
        if (!OfflineSetup.isReady(context)) return null
        val session = phoneSession(context, object : RealtimeListener {
            override fun onOpen() = Unit
            override fun onMessage(message: ServerMessage) {
                synchronized(text) { text.apply(message) }
                if (message is ServerMessage.Finished) done.countDown()
            }
            override fun onFailure(error: Throwable) = done.countDown()
        })
        for (at in audio.indices step PHONE_PIECE) {
            val piece = audio.copyOfRange(at, minOf(at + PHONE_PIECE, audio.size))
            session.sendAudio(piece, piece.size)
        }
        session.end()
        val ended = try { done.await(waitMs, java.util.concurrent.TimeUnit.MILLISECONDS) } finally { if (done.count > 0) session.cancel() }
        val words = synchronized(text) { text.liveText.trim() }
        if (!ended || words.isEmpty()) return null
        return words to session.model?.language
    }
    private const val PHONE_PIECE = 6_400

    fun open(
        context: Context,
        prefs: Prefs,
        api: MirzaApi,
        listener: RealtimeListener,
        sampleRate: Int,
        languageHints: List<String>,
        attemptId: String? = null,
        /** Words for the recogniser to expect (spec ص۸); online only, read when the link opens. */
        terms: () -> List<String> = { emptyList() },
        /** The person's cleanup is on for this dictation: the server cleans it (toolkit 0.1.184). */
        cleanup: Boolean = false,
        /** The phone's live words first and the server's text when it comes in time ([PhoneFirstSession]); the full keyboard. */
        phoneFirst: Boolean = false,
        /** How a [phoneFirst] dictation ended, on a thread of its own: the event's numbers, and whether no credit was left. */
        onPhoneFirst: (event: Map<String, Any?>, noCredit: Boolean) -> Unit = { _, _ -> },
    ): RealtimeSession {
        val online = OfflineEngine.isOnline(context)
        val engine = chooseEngine(
            preferOffline = prefs.useOfflineModel,
            modelReady = prefs.isOfflineModelDownloaded(),
            signedIn = api.auth.isSignedIn,
            online = online && RemoteFlags.on(RemoteFlags.DICTATION_ONLINE),
        )
        lastWasOffline = engine == Engine.OFFLINE
        lastNoInternet = !online
        lastServerFallback = false
        AppLog.d(
            "engine",
            "dictation uses $engine (preferOffline=${prefs.useOfflineModel}, modelReady=${prefs.isOfflineModelDownloaded()}, " +
                "packInstalled=${EnginePack.isInstalled(context)}, signedIn=${api.auth.isSignedIn}, online=$online)",
        )
        val offline = OfflineEngine.get(context)
        // «صدای من» gates offline and, since 15 Dec 2026, online dictation (owner: «هم رو آنلاین اعمال شه و هم رو آفلاین»).
        val gate = OwnVoiceStore.gate(context)
        fun link(to: RealtimeListener, words: () -> List<String>) =
            if (gate == null) api.openRealtime(sampleRate, to, languageHints, attemptId, purpose = PURPOSE_DICTATION, terms = words, cleanup = cleanup)
            else openGated(context, api, to, gate, sampleRate, languageHints, attemptId, words, cleanup)
        if (engine == Engine.ONLINE && phoneFirst && phoneFirstReady(context)) {
            val model = OfflineModels.current(context)
            fun event(end: PhoneFirstSession.Outcome, from: String) = mapOf(
                "operation_id" to attemptId, "text_from" to from, "why" to end.why,
                "waited_ms" to end.waitedMs, "phone_ms" to end.phoneMs, "server_ms" to end.serverMs,
                "phone_words" to end.phoneWords, "server_words" to end.serverWords, "links" to end.links,
                "model" to model.id, "language" to model.language,
            )
            return PhoneFirstSession(
                openPhone = { phoneSession(context, it) },
                // Too many hints are one reason the server refuses a session: a second link sends none.
                openServer = { to, again -> link(to, if (again) ({ emptyList() }) else terms) },
                listener = listener,
                later = { ms, run -> voiceTimer.schedule({ run() }, ms, java.util.concurrent.TimeUnit.MILLISECONDS) },
                serverPoor = api::livePoor,
                phoneFailed = { failedLive = model.id },
                settled = { end ->
                    lastWasOffline = !end.server
                    onPhoneFirst(event(end, if (end.server) "server" else "phone"), end.noCredit)
                },
                abandoned = { end -> onPhoneFirst(event(end, "none"), false) },
            )
        }
        return if (engine == Engine.OFFLINE && offline.isLive()) LiveOfflineSession(offline, listener, gate = gate)
        else if (engine == Engine.OFFLINE) OfflineSession(offline, listener, gate = gate)
        else link(listener, terms)
    }

    /** An online link whose final text leaves out someone else's words ([OnlineVoiceFilter]). */
    private fun openGated(
        context: Context, api: MirzaApi, listener: RealtimeListener, gate: VoiceGate, sampleRate: Int,
        languageHints: List<String>, attemptId: String?, terms: () -> List<String>, cleanup: Boolean,
    ): RealtimeSession {
        val app = context.applicationContext
        // The model is loaded before the first phrase closes.
        voiceJudge.execute { runCatching { OwnVoiceStore.prepare(app) } }
        lateinit var filter: OnlineVoiceFilter
        filter = OnlineVoiceFilter(gate, voiceJudge, out = { message ->
            listener.onMessage(message)
            if (message is ServerMessage.Finished) Monitoring.event("own_voice_online", mapOf(
                "phrases" to filter.judged, "dropped_phrases" to filter.droppedPhrases, "dropped_words" to filter.droppedWords))
        }, later = { ms, run -> voiceTimer.schedule({ run() }, ms, java.util.concurrent.TimeUnit.MILLISECONDS) }, sampleRate = sampleRate)
        val gated = object : RealtimeListener {
            override fun onOpen() = listener.onOpen()
            override fun onMessage(message: ServerMessage) = filter.onMessage(message)
            override fun onFailure(error: Throwable) { filter.release(); listener.onFailure(error) }
            // The server closes right after its end: the last phrase's answer is waited for, briefly.
            override fun onClosed() = filter.closeAfter { listener.onClosed() }
        }
        return api.openRealtime(sampleRate, gated, languageHints, attemptId, purpose = PURPOSE_DICTATION, terms = terms, cleanup = cleanup)
            .also { it.onAudio = filter::feed }
    }

    /** One thread for the voice answers of online dictation, and one for its waits. */
    private val voiceJudge: java.util.concurrent.Executor by lazy {
        java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mirza-own-voice-online").apply { isDaemon = true } }
    }
    private val voiceTimer by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "mirza-own-voice-wait").apply { isDaemon = true } }
    }
}
