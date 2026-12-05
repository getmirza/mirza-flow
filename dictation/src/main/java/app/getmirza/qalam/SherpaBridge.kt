package app.getmirza.qalam

import android.content.res.AssetManager

/**
 * Talks to the engine's classes by name, because they are not part of the app: they come from the
 * downloaded pack through [loader]. Only the handful of calls dictation needs. Config objects are built
 * through their empty constructors and setters, so nothing here depends on the engine's argument order.
 */
/** One loaded model: decodes a whole utterance of 16 kHz samples to text. */
interface SpeechBridge : AutoCloseable {
    fun decode(samples: FloatArray): String
}

/**
 * Live decoding with a streaming model: each piece of audio is decoded once, as it arrives, and the text so far can
 * be read at any time. Used by one thread at a time.
 */
interface LiveStream : AutoCloseable {
    /** The model this stream is bound to for its whole life, taken when the stream was opened; null: not known. */
    val model: OfflineModelInfo? get() = null

    /** Feeds 16 kHz samples and decodes what they complete. */
    fun accept(samples: FloatArray)

    /** The text so far. */
    fun text(): String

    /** Decodes the rest (adds the silence the model needs to finish its last words) and returns the whole text. */
    fun finish(): String
}

/** NeMo CTC models ([ModelRuntime.NEMO_CTC]). */
class SherpaBridge(private val loader: ClassLoader, modelPath: String, tokensPath: String) : SpeechBridge {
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

    override fun decode(samples: FloatArray): String {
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

/**
 * Cache-aware streaming transducers ([ModelRuntime.STREAMING_TRANSDUCER], e.g. Nemotron 3.5 and its per-language
 * fine-tunes). The calls mirror the run measured on uln (benchmarks/persian-asr-2026-09-21/run_streaming_local.py):
 * set the language prompt, prime with 0.5 s of silence (else the first word can drop), feed the audio in 100 ms
 * steps, add 2 s of silence and mark the input finished so the last chunk is decoded.
 */
class SherpaStreamingBridge(
    private val loader: ClassLoader,
    encoder: String,
    decoder: String,
    joiner: String,
    tokens: String,
    private val languagePrompt: String?,
) : SpeechBridge, LiveBridge {
    private fun type(name: String): Class<*> = Class.forName("com.k2fsa.sherpa.onnx.$name", true, loader)
    private fun make(name: String): Any = type(name).getDeclaredConstructor().newInstance()
    private fun Any.set(setter: String, argType: Class<*>, value: Any?) {
        javaClass.getMethod(setter, argType).invoke(this, value)
    }

    private val recognizer: Any
    private val recognizerType = type("OnlineRecognizer")
    private val streamType = type("OnlineStream")
    private val int = Int::class.javaPrimitiveType!!

    init {
        val transducer = make("OnlineTransducerModelConfig").also {
            it.set("setEncoder", String::class.java, encoder)
            it.set("setDecoder", String::class.java, decoder)
            it.set("setJoiner", String::class.java, joiner)
        }
        val model = make("OnlineModelConfig").also {
            it.set("setTransducer", transducer.javaClass, transducer)
            it.set("setTokens", String::class.java, tokens)
            it.set("setNumThreads", int, THREADS)
            it.set("setDebug", Boolean::class.javaPrimitiveType!!, false)
            it.set("setProvider", String::class.java, "cpu")
        }
        val features = make("FeatureConfig").also {
            it.set("setSampleRate", int, MicRecorder.SAMPLE_RATE)
            it.set("setFeatureDim", int, 80)
        }
        val config = make("OnlineRecognizerConfig").also {
            it.set("setFeatConfig", features.javaClass, features)
            it.set("setModelConfig", model.javaClass, model)
            it.set("setEnableEndpoint", Boolean::class.javaPrimitiveType!!, false)
            it.set("setDecodingMethod", String::class.java, "greedy_search")
        }
        recognizer = recognizerType.getConstructor(AssetManager::class.java, config.javaClass).newInstance(null, config)
    }

    /** A new live stream on this model. Close it when done. */
    override fun openStream(): LiveStream = Live()

    override fun decode(samples: FloatArray): String = Live().use { live ->
        val step = MicRecorder.SAMPLE_RATE / 10
        var i = 0
        while (i < samples.size) {
            live.accept(samples.copyOfRange(i, minOf(i + step, samples.size)))
            i += step
        }
        live.finish()
    }

    private inner class Live : LiveStream {
        private val stream = recognizerType.getMethod("createStream", String::class.java).invoke(recognizer, "")!!
        private val acceptWaveform = streamType.getMethod("acceptWaveform", FloatArray::class.java, int)
        private val isReady = recognizerType.getMethod("isReady", streamType)
        private val decodeStep = recognizerType.getMethod("decode", streamType)
        private val getResult = recognizerType.getMethod("getResult", streamType)
        private val rate = MicRecorder.SAMPLE_RATE

        init {
            if (languagePrompt != null) streamType.getMethod("setOption", String::class.java, String::class.java).invoke(stream, "language", languagePrompt)
            // 0.5 s of silence first, else the first word can drop.
            acceptWaveform.invoke(stream, FloatArray(rate / 2), rate)
        }

        private fun drain() {
            while (isReady.invoke(recognizer, stream) as Boolean) decodeStep.invoke(recognizer, stream)
        }

        override fun accept(samples: FloatArray) {
            acceptWaveform.invoke(stream, samples, rate)
            drain()
        }

        override fun text(): String {
            val result = getResult.invoke(recognizer, stream)!!
            return (result.javaClass.getMethod("getText").invoke(result) as String).trim()
        }

        override fun finish(): String {
            // 2 s of silence and the end mark, so the model's look-ahead reaches the last words.
            acceptWaveform.invoke(stream, FloatArray(rate * 2), rate)
            streamType.getMethod("inputFinished").invoke(stream)
            drain()
            return text()
        }

        override fun close() {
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

/**
 * The voice model of «صدای من» ([OwnVoiceStore]): sherpa-onnx's SpeakerEmbeddingExtractor, with the calls of the run
 * that chose the model (scratch/spkver/run.py, 4 Dec): one stream per piece of audio, the whole piece, then compute.
 * One thread: it runs beside the speech model, inside other apps. Used by one thread at a time.
 */
class SherpaSpeakerBridge(private val loader: ClassLoader, modelPath: String) : VoiceEmbedder, AutoCloseable {
    private fun type(name: String): Class<*> = Class.forName("com.k2fsa.sherpa.onnx.$name", true, loader)

    private val extractorType = type("SpeakerEmbeddingExtractor")
    private val streamType = type("OnlineStream")
    private val extractor: Any

    init {
        // This config's model path has no setter (checked with `javap` on 2.0.1), so it goes through the constructor:
        // model, threads, debug, provider.
        val config = type("SpeakerEmbeddingExtractorConfig")
            .getConstructor(String::class.java, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType, String::class.java)
            .newInstance(modelPath, 1, false, "cpu")
        // A null AssetManager means "read the model from the file path".
        extractor = extractorType.getConstructor(AssetManager::class.java, config.javaClass).newInstance(null, config)
    }

    override fun embed(samples: FloatArray): FloatArray {
        val stream = extractorType.getMethod("createStream").invoke(extractor)!!
        try {
            streamType.getMethod("acceptWaveform", FloatArray::class.java, Int::class.javaPrimitiveType).invoke(stream, samples, MicRecorder.SAMPLE_RATE)
            streamType.getMethod("inputFinished").invoke(stream)
            // Too little audio for the model: no print, and the phrase is kept.
            if (extractorType.getMethod("isReady", streamType).invoke(extractor, stream) != true) return FloatArray(0)
            return extractorType.getMethod("compute", streamType).invoke(extractor, stream) as FloatArray
        } finally {
            streamType.getMethod("release").invoke(stream)
        }
    }

    override fun close() {
        extractorType.getMethod("release").invoke(extractor)
    }
}
