package app.getmirza.qalam

/**
 * The tinyasr engine (Apache-2.0) through its JNI shim, built into `libqalam_tinyasr.so` inside the app
 * (native/tinyasr/build.sh). It runs the TinyASR language packs and Shenava Rizeh v1.5. Unlike the sherpa-onnx engine it is small (~1 MB), so it
 * ships in the APK and needs no engine pack.
 */
object TinyAsr {
    init {
        System.loadLibrary("qalam_tinyasr")
    }

    /** Loads the model (`model.tzf`) and `silero_vad.onnx`; throws [IllegalStateException] with the reason on failure. */
    @JvmStatic external fun load(model: String, vad: String, threads: Int): Long
    @JvmStatic external fun free(models: Long)

    /**
     * A live session in [language], a code the loaded model has; throws [IllegalStateException] when it has not.
     * Beam 1 is greedy and light enough for live text on a phone.
     */
    @JvmStatic external fun sessionNew(models: Long, language: String, beam: Int): Long
    @JvmStatic external fun sessionFree(session: Long)

    /** Feeds 16 kHz mono samples in [-1, 1]; returns the events (JSON array) they produced. */
    @JvmStatic external fun push(session: Long, pcm: FloatArray): String

    /** Ends the audio; returns the last events, with every word final. */
    @JvmStatic external fun finish(session: Long): String
}
