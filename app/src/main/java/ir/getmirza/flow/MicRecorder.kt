package ir.getmirza.flow

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread

/** Streams 16 kHz mono PCM16 frames from the microphone on a background thread. */
class MicRecorder(private val onFrame: (ByteArray, Int) -> Unit) {
    @Volatile private var running = false
    private var worker: Thread? = null

    /** Caller must hold RECORD_AUDIO. Returns false if the mic cannot start. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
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
        running = true
        activeRecord.startRecording()
        worker = thread(name = "mirza-mic") {
            val buffer = ByteArray(FRAME_BYTES)
            try {
                while (running) {
                    val read = activeRecord.read(buffer, 0, buffer.size)
                    if (read > 0) onFrame(buffer, read)
                }
            } finally {
                try {
                    activeRecord.stop()
                } catch (_: Exception) {}
                activeRecord.release()
            }
        }
        return true
    }

    /** Stops capture and waits for the last frame to be delivered. */
    fun stop() {
        running = false
        worker?.join(500)
        worker = null
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT

        // 100 ms of 16-bit mono audio.
        private const val FRAME_BYTES = SAMPLE_RATE / 10 * 2
    }
}
