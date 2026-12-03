package app.getmirza.qalam

/**
 * The tinyasr engine (GPL-3.0-or-later) through its JNI shim, built into `libqalam_tinyasr.so` inside the app
 * (native/tinyasr/build.sh). It runs Shenava Rizeh v1.5. Unlike the sherpa-onnx engine it is small (~1 MB), so it
 * ships in the APK and needs no engine pack.
 */
object TinyAsr {
    init {
        System.loadLibrary("qalam_tinyasr")
    }

    /** Loads the model (`model.tzf`) and `silero_vad.onnx`; throws [IllegalStateException] with the reason on failure. */
    @JvmStatic external fun load(model: String, vad: String, threads: Int): Long
    @JvmStatic external fun free(models: Long)

    /** A live session on the loaded models (Persian). Beam 1 is greedy and light enough for live text on a phone. */
    @JvmStatic external fun sessionNew(models: Long, beam: Int): Long
    @JvmStatic external fun sessionFree(session: Long)

    /** Feeds 16 kHz mono samples in [-1, 1]; returns the events (JSON array) they produced. */
    @JvmStatic external fun push(session: Long, pcm: FloatArray): String

    /** Ends the audio; returns the last events, with every word final. */
    @JvmStatic external fun finish(session: Long): String
}
