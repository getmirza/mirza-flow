package app.getmirza.qalam

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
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

/** Loads the downloaded model once and decodes utterances with sherpa-onnx; one decode at a time. */
class OfflineEngine private constructor(private val context: Context) : OfflineDecoder {
    @Volatile private var recognizer: OfflineRecognizer? = null

    @Synchronized
    override fun prepare() {
        if (recognizer != null) return
        val model = OfflineModel.find(context) ?: throw IllegalStateException("مدل آفلاین دانلود نشده است")
        val tokens = File(model.parentFile, OfflineModel.TOKENS_TXT)
        val config = OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = MicRecorder.SAMPLE_RATE, featureDim = 80),
            modelConfig = OfflineModelConfig(
                nemo = OfflineNemoEncDecCtcModelConfig(model = model.absolutePath),
                tokens = tokens.absolutePath,
                numThreads = THREADS,
                debug = false,
                provider = "cpu",
            ),
            decodingMethod = "greedy_search",
        )
        recognizer = OfflineRecognizer(null, config)
    }

    @Synchronized
    override fun decode(samples: FloatArray): String {
        val r = recognizer ?: run { prepare(); recognizer!! }
        val stream = r.createStream()
        try {
            stream.acceptWaveform(samples, MicRecorder.SAMPLE_RATE)
            r.decode(stream)
            return r.getResult(stream).text
        } finally {
            stream.release()
        }
    }

    /** Frees the model's memory (e.g. after the user deletes it). */
    @Synchronized
    fun release() {
        recognizer?.release()
        recognizer = null
    }

    companion object {
        private const val THREADS = 2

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

/** Picks the engine for each dictation and opens its session; remembers what it picked for the text cleanup step. */
object DictationEngines {
    /** Cleanup is a server call, so a dictation that ran offline skips it. */
    @Volatile var lastWasOffline = false
        private set

    fun open(
        context: Context,
        prefs: Prefs,
        api: MirzaApi,
        listener: RealtimeListener,
        sampleRate: Int,
        languageHints: List<String>,
    ): RealtimeSession {
        val engine = chooseEngine(
            preferOffline = prefs.useOfflineModel,
            modelReady = prefs.isOfflineModelDownloaded(),
            signedIn = api.auth.isSignedIn,
            online = OfflineEngine.isOnline(context),
        )
        lastWasOffline = engine == Engine.OFFLINE
        return if (engine == Engine.OFFLINE) OfflineSession(OfflineEngine.get(context), listener)
        else api.openRealtime(sampleRate, listener, languageHints)
    }
}
