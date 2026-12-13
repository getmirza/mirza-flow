package app.getmirza.qalam

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.IOException
import java.nio.ByteOrder

/**
 * A saved recording as 16 kHz mono audio for the on-phone speech model ([PhoneText.Pcm]), decoded as it is read: only
 * one decoder buffer is in memory at a time, however long the recording is. Starting in the middle (a text that goes
 * on after a stopped job) jumps there instead of decoding from the beginning.
 */
class RecordingPcm(private val context: Context, private val uri: Uri) : PhoneText.Pcm {
    override fun read(fromMs: Long, onSamples: (ShortArray, Int) -> Boolean) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("no audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val fromUs = fromMs * 1000
            if (fromUs > 0) extractor.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(format, null, null, 0)
            codec.start()

            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = runCatching { format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(1)
            var mono = Mono16k(rate, channels)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var scratch = ShortArray(8192)
            while (true) {
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (i >= 0) {
                        val n = extractor.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val f = codec.outputFormat
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = runCatching { f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(1)
                    mono = Mono16k(rate, channels)
                } else if (o >= 0) {
                    var go = true
                    val buf = codec.getOutputBuffer(o)
                    if (buf != null && info.size > 0) {
                        buf.position(info.offset).limit(info.offset + info.size)
                        val shorts = buf.order(ByteOrder.nativeOrder()).asShortBuffer()
                        // The jump lands a little before the place asked for: what is before it was written already.
                        val before = ((fromUs - info.presentationTimeUs) * rate / 1_000_000).coerceAtLeast(0) * channels
                        if (before < shorts.remaining()) {
                            shorts.position(shorts.position() + before.toInt())
                            val count = shorts.remaining()
                            if (scratch.size < count) scratch = ShortArray(count)
                            shorts.get(scratch, 0, count)
                            val out = mono.convert(scratch, count)
                            if (out.isNotEmpty()) go = onSamples(out, out.size)
                        }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (!go || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
    }
}
