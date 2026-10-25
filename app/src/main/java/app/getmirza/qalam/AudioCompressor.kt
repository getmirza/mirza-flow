package app.getmirza.qalam

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.IOException

/**
 * Compresses recorded 16 kHz mono PCM16 segments into one AAC-LC `.m4a` (~14 MB per hour at 32 kbit/s).
 * Writes to a temp file and renames it into place only when the encoder finished, so a crash never
 * leaves a truncated `audio.m4a` that would look valid.
 */
object AudioCompressor {
    private const val MIME = MediaFormat.MIMETYPE_AUDIO_AAC
    private const val BIT_RATE = 32_000
    private const val TIMEOUT_US = 10_000L
    private const val CHUNK = 4096

    /** Blocking; run off the main thread. */
    fun compress(segments: List<File>, out: File) {
        if (segments.isEmpty()) throw IOException("no audio to compress")
        val rate = MicRecorder.SAMPLE_RATE
        val tmp = File(out.parentFile, out.name + ".tmp")
        tmp.delete()
        val format = MediaFormat.createAudioFormat(MIME, rate, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK)
        }
        val codec = MediaCodec.createEncoderByType(MIME)
        val muxer = MediaMuxer(tmp.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var muxing = false
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            val info = MediaCodec.BufferInfo()
            val inputs = segments.iterator()
            var stream = inputs.next().inputStream().buffered()
            var inputDone = false
            var samplesIn = 0L
            val buf = ByteArray(CHUNK)
            var outputDone = false
            while (!outputDone) {
                if (!inputDone) {
                    val idx = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (idx >= 0) {
                        var n = stream.read(buf)
                        while (n <= 0 && inputs.hasNext()) {
                            stream.close()
                            stream = inputs.next().inputStream().buffered()
                            n = stream.read(buf)
                        }
                        val pts = samplesIn * 1_000_000L / rate
                        if (n <= 0) {
                            codec.queueInputBuffer(idx, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                            stream.close()
                        } else {
                            val even = n - (n % 2)
                            codec.getInputBuffer(idx)!!.apply { clear(); put(buf, 0, even) }
                            codec.queueInputBuffer(idx, 0, even, pts, 0)
                            samplesIn += even / 2
                        }
                    }
                }
                when (val out = codec.dequeueOutputBuffer(info, TIMEOUT_US)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxing = true
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                    else -> if (out >= 0) {
                        val data = codec.getOutputBuffer(out)!!
                        val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                        if (info.size > 0 && muxing && !config) {
                            data.position(info.offset).limit(info.offset + info.size)
                            muxer.writeSampleData(track, data, info)
                        }
                        codec.releaseOutputBuffer(out, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            runCatching { codec.stop() }
            codec.release()
            runCatching { if (muxing) muxer.stop() }
            muxer.release()
        }
        if (!muxing || tmp.length() == 0L) {
            tmp.delete()
            throw IOException("compression produced no audio")
        }
        if (!tmp.renameTo(out)) throw IOException("could not save compressed audio")
    }
}
