package app.getmirza.qalam

import android.content.res.AssetManager

/**
 * Talks to the engine's classes by name, because they are not part of the app: they come from the
 * downloaded pack through [loader]. Only the handful of calls dictation needs. Config objects are built
 * through their empty constructors and setters, so nothing here depends on the engine's argument order.
 */
class SherpaBridge(private val loader: ClassLoader, modelPath: String, tokensPath: String) : AutoCloseable {
    private fun type(name: String): Class<*> = Class.forName("com.k2fsa.sherpa.onnx.$name", true, loader)
    private fun make(name: String): Any = type(name).getDeclaredConstructor().newInstance()
    private fun Any.set(setter: String, argType: Class<*>, value: Any?) {
        javaClass.getMethod(setter, argType).invoke(this, value)
    }

    private val recognizer: Any
    private val recognizerType = type("OfflineRecognizer")
    private val streamType = type("OfflineStream")

    init {
        val nemo = make("OfflineNemoEncDecCtcModelConfig").also { it.set("setModel", String::class.java, modelPath) }
        val model = make("OfflineModelConfig").also {
            it.set("setNemo", nemo.javaClass, nemo)
            it.set("setTokens", String::class.java, tokensPath)
            it.set("setNumThreads", Int::class.javaPrimitiveType!!, THREADS)
            it.set("setDebug", Boolean::class.javaPrimitiveType!!, false)
            it.set("setProvider", String::class.java, "cpu")
        }
        val features = make("FeatureConfig").also {
            it.set("setSampleRate", Int::class.javaPrimitiveType!!, MicRecorder.SAMPLE_RATE)
            it.set("setFeatureDim", Int::class.javaPrimitiveType!!, 80)
        }
        val config = make("OfflineRecognizerConfig").also {
            it.set("setFeatConfig", features.javaClass, features)
            it.set("setModelConfig", model.javaClass, model)
            it.set("setDecodingMethod", String::class.java, "greedy_search")
        }
        // A null AssetManager means "read the model from the file path".
        recognizer = recognizerType.getConstructor(AssetManager::class.java, config.javaClass).newInstance(null, config)
    }

    fun decode(samples: FloatArray): String {
        val stream = recognizerType.getMethod("createStream").invoke(recognizer)!!
        try {
            streamType.getMethod("acceptWaveform", FloatArray::class.java, Int::class.javaPrimitiveType).invoke(stream, samples, MicRecorder.SAMPLE_RATE)
            recognizerType.getMethod("decode", streamType).invoke(recognizer, stream)
            val result = recognizerType.getMethod("getResult", streamType).invoke(recognizer, stream)!!
            return result.javaClass.getMethod("getText").invoke(result) as String
        } finally {
            streamType.getMethod("release").invoke(stream)
        }
    }

    override fun close() {
        recognizerType.getMethod("release").invoke(recognizer)
    }

    private companion object {
        const val THREADS = 2
    }
}
