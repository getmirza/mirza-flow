package app.getmirza.qalam

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread

/** Streams 16 kHz mono PCM16 frames from the microphone on a background thread. */
class MicRecorder(
    private val onError: (Throwable) -> Unit = {},
    private val onFrame: (ByteArray, Int) -> Unit,
) {
    @Volatile private var running = false
    /** Android's id for this capture, so the recorder can ask Android whether it is silencing us (0 when stopped). */
    @Volatile var sessionId = 0
        private set
    private var worker: Thread? = null

    /** Caller must hold RECORD_AUDIO. Returns false if the mic cannot start. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        testInput?.takeIf { it.exists() }?.let { return startFromFile(it) }
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING)
        if (minBuffer <= 0) return false
        val sources = listOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
        )
        var record: AudioRecord? = null
        for (source in sources) {
            try {
                val candidate = AudioRecord(
                    source,
                    SAMPLE_RATE,
                    CHANNEL,
                    ENCODING,
                    maxOf(minBuffer, FRAME_BYTES * 4),
                )
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    record = candidate
                    break
                }
                candidate.release()
            } catch (_: Exception) {
                // Try next source
            }
        }
        val activeRecord = record ?: return false
        // startRecording throws when another app (a call, a meeting) holds the microphone.
        try {
            activeRecord.startRecording()
        } catch (_: Exception) {
            activeRecord.release()
            return false
        }
        sessionId = activeRecord.audioSessionId
        running = true
        worker = thread(name = "mirza-mic") {
            val buffer = ByteArray(FRAME_BYTES)
            try {
                runCaptureLoop(
                    buffer, { running }, { activeRecord.read(it, 0, it.size) }, onFrame,
                    drain = { activeRecord.read(it, 0, it.size, AudioRecord.READ_NON_BLOCKING) },
                    onError = { error ->
                        // A stop() in progress is not an error.
                        if (running) {
                            running = false
                            onError(error)
                        }
                    },
                )
            } finally {
                try {
                    activeRecord.stop()
                } catch (_: Exception) {}
                activeRecord.release()
            }
        }
        return true
    }

    /** Test builds only ([testInput]): plays a PCM file as if spoken, at real-time pace, then silence until stopped. */
    private fun startFromFile(file: java.io.File): Boolean {
        running = true
        worker = thread(name = "mirza-mic-test") {
            file.inputStream().buffered().use { input ->
                val buffer = ByteArray(FRAME_BYTES)
                while (running) {
                    val n = input.read(buffer)
                    if (n <= 0) buffer.fill(0)
                    onFrame(buffer, if (n <= 0) buffer.size else n)
                    Thread.sleep(100)
                }
            }
        }
        return true
    }

    /** Stops capture and waits for the last frame to be delivered. */
    fun stop() {
        sessionId = 0
        running = false
        worker?.join(500)
        worker = null
    }

    companion object {
        const val SAMPLE_RATE = 16_000

        /**
         * Debug builds only (set by the app when BuildConfig.DEBUG): when this 16 kHz mono PCM16 file exists, it is
         * the microphone. Lets the emulator, which has no microphone, run real dictations in tests.
         */
        @Volatile var testInput: java.io.File? = null
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

        // 100 ms of 16-bit mono audio.
        private const val FRAME_BYTES = SAMPLE_RATE / 10 * 2
    }
}
