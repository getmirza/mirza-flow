package app.getmirza.qalam

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 44-byte RIFF/WAVE header for PCM16 audio, so raw PCM can be uploaded as a normal audio file. */
fun wavHeader(pcmBytes: Long, sampleRate: Int = MicRecorder.SAMPLE_RATE, channels: Int = 1): ByteArray {
    val byteRate = sampleRate * channels * 2
    val data = pcmBytes.coerceAtMost(0xFFFF_FFFFL - 36).toInt()
    return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray()); putInt(36 + data); put("WAVE".toByteArray())
        put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort())
        putInt(sampleRate); putInt(byteRate); putShort((channels * 2).toShort()); putShort(16)
        put("data".toByteArray()); putInt(data)
    }.array()
}

/** State of a server transcription task (`GET /transcribes/{uid}`). */
data class TranscribeStatus(val state: State, val text: String?, val error: String?) {
    enum class State { RUNNING, DONE, FAILED }

    companion object {
        fun parse(taskStatus: String?, result: String?, failure: String?): TranscribeStatus =
            when (taskStatus?.lowercase()) {
                "completed", "done" -> TranscribeStatus(State.DONE, result.orEmpty(), null)
                "error", "failed", "cancelled", "canceled" ->
                    TranscribeStatus(State.FAILED, null, failure?.ifBlank { null } ?: tr("رونویسی روی سرور ناموفق بود", "Transcription failed on the server"))
                else -> TranscribeStatus(State.RUNNING, null, null)
            }
    }
}
