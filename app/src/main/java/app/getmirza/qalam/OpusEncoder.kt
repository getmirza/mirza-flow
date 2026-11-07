package app.getmirza.qalam

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import java.io.IOException

/**
 * Streaming Opus encoder (Android's `audio/opus` MediaCodec, API 29+) for 16 kHz mono PCM16.
 * Opus at 24 kbit/s is transparent for speech and about 10 MB per hour. Packets are handed out as
 * they are produced so [OggOpusWriter] can put them on disk right away.
 */
class OpusEncoder(
    private val onHeader: (ByteArray) -> Unit,
    private val onPacket: (ByteArray, Int) -> Unit,
    private val bitRate: Int = BIT_RATE,
) {
    private val codec: MediaCodec
    private val info = MediaCodec.BufferInfo()
    private var samplesIn = 0L
    private var headerSent = false

    init {
        val format = MediaFormat.createAudioFormat(MIME, MicRecorder.SAMPLE_RATE, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
        }
        codec = MediaCodec.createEncoderByType(MIME)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
        } catch (e: Exception) {
            codec.release()
            throw IOException("Opus encoder could not start: ${e.message}", e)
        }
    }

    /** Queues PCM16 little-endian samples and writes out whatever packets are ready. */
    fun encode(pcm: ByteArray, length: Int = pcm.size) {
        var offset = 0
        val usable = length - (length % 2)
        while (offset < usable) {
            val idx = codec.dequeueInputBuffer(TIMEOUT_US)
            if (idx < 0) { drain(); continue }
            val buf = codec.getInputBuffer(idx)!!
            val n = minOf(buf.capacity(), usable - offset)
            buf.clear(); buf.put(pcm, offset, n)
            codec.queueInputBuffer(idx, 0, n, samplesIn * 1_000_000L / MicRecorder.SAMPLE_RATE, 0)
            samplesIn += n / 2
            offset += n
            drain()
        }
    }

    /** Flushes the last packets and releases the codec. */
    fun finish() {
        try {
            var queued = false
            var spins = 0
            while (!queued && spins++ < 100) {
                val idx = codec.dequeueInputBuffer(TIMEOUT_US)
                if (idx >= 0) {
                    codec.queueInputBuffer(idx, 0, 0, samplesIn * 1_000_000L / MicRecorder.SAMPLE_RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    queued = true
                } else drain()
            }
            var done = false
            spins = 0
            while (!done && spins++ < 200) done = drain()
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
    }

    /** Returns true once the end-of-stream buffer came out. */
    private fun drain(): Boolean {
        while (true) {
            val out = codec.dequeueOutputBuffer(info, 0)
            when {
                out == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!headerSent) codec.outputFormat.getByteBuffer("csd-0")?.let { sendHeader(it.toBytes()) }
                }
                out >= 0 -> {
                    val data = codec.getOutputBuffer(out)!!
                    data.position(info.offset).limit(info.offset + info.size)
                    val bytes = ByteArray(info.size).also { data.get(it) }
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        if (!headerSent) sendHeader(bytes)
                    } else if (bytes.isNotEmpty()) {
                        if (!headerSent) throw IOException("Opus encoder produced audio before its header")
                        onPacket(bytes, opusPacketSamples(bytes))
                    }
                    val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(out, false)
                    if (eos) return true
                }
            }
        }
    }

    private fun sendHeader(bytes: ByteArray) {
        // The codec config can carry extra delay/pre-roll blocks after the 19-byte OpusHead.
        val at = bytes.indexOfHead()
        if (at < 0 || bytes.size - at < OggOpusWriter.HEAD_SIZE) return
        headerSent = true
        onHeader(bytes.copyOfRange(at, at + OggOpusWriter.HEAD_SIZE))
    }

    private fun ByteArray.indexOfHead(): Int {
        val tag = "OpusHead".toByteArray()
        for (i in 0..size - tag.size) if (tag.indices.all { this[i + it] == tag[it] }) return i
        return -1
    }

    private fun java.nio.ByteBuffer.toBytes() = ByteArray(remaining()).also { duplicate().get(it) }

    companion object {
        private const val MIME = MediaFormat.MIMETYPE_AUDIO_OPUS
        private const val BIT_RATE = 24_000
        private const val TIMEOUT_US = 10_000L

        /** Opus encoding needs API 29 and an encoder on the device; older phones keep the old recorder. */
        val isSupported: Boolean by lazy {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && runCatching {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
                    c.isEncoder && c.supportedTypes.any { it.equals(MIME, ignoreCase = true) }
                }
            }.getOrDefault(false)
        }
    }
}
