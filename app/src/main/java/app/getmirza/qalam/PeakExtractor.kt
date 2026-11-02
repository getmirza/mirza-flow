package app.getmirza.qalam

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder

/** Decodes a recording once to learn how loud it is over time; the result is cached next to the app's other temporary files. */
object PeakExtractor {
    private const val TIMEOUT_US = 10_000L

    private fun cacheFile(context: Context, item: LibraryItem) =
        File(File(context.cacheDir, "peaks").also { it.mkdirs() }, "${item.id}-${item.sizeBytes}.bin")

    /** Keeps loudness measured while recording, so the file never has to be decoded again. */
    fun store(context: Context, item: LibraryItem, peaks: Peaks) {
        if (peaks.values.isNotEmpty()) cacheFile(context, item).writeBytes(peaks.toBytes())
    }

    /** The cached loudness if there is one; cheap enough for a list. */
    fun cached(context: Context, item: LibraryItem): Peaks? =
        cacheFile(context, item).takeIf { it.isFile }?.let { runCatching { Peaks.fromBytes(it.readBytes()) }.getOrNull() }

    /** Blocking; run off the main thread. Returns null when the file cannot be decoded. */
    fun load(context: Context, item: LibraryItem): Peaks? {
        val cache = cacheFile(context, item)
        if (cache.isFile) Peaks.fromBytes(cache.readBytes())?.let { return it }
        val started = System.currentTimeMillis()
        val result = runCatching { decode(context, item) }
        val peaks = result.getOrNull()
        // Counted both ways, so a file without a wave can be explained (1 Nov: a shared file showed none).
        if (peaks == null) {
            val why = result.exceptionOrNull()?.let { it.message ?: it::class.java.simpleName } ?: "no audio track"
            AppLog.e("peaks", "decoding ${item.id} failed: $why", result.exceptionOrNull())
            Monitoring.event("wave_failed", mapOf("mime" to item.mime, "mb" to item.sizeBytes / 1_000_000, "reason" to why.take(120)))
            Report.problem("wave_failed", "${item.mime}: $why", result.exceptionOrNull())
            return null
        }
        Monitoring.event("wave_made", mapOf("mime" to item.mime, "mb" to item.sizeBytes / 1_000_000, "seconds" to peaks.durationMs / 1000, "ms" to (System.currentTimeMillis() - started)))
        runCatching { cache.writeBytes(peaks.toBytes()) }
        cache.parentFile?.listFiles()?.filter { it.name.startsWith("${item.id}-") && it != cache }?.forEach { it.delete() }
        return peaks
    }

    private fun decode(context: Context, item: LibraryItem): Peaks? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, item.uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: return null
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            var builder = PeakBuilder(
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                runCatching { format.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(1),
            )
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var scratch = ShortArray(8192)
            while (!outputDone) {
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
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        builder = PeakBuilder(
                            f.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                            runCatching { f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(1),
                        )
                    }
                    o >= 0 -> {
                        val buf = codec.getOutputBuffer(o)
                        if (buf != null && info.size > 0) {
                            buf.position(info.offset).limit(info.offset + info.size)
                            val shorts = buf.order(ByteOrder.nativeOrder()).asShortBuffer()
                            val count = shorts.remaining()
                            if (scratch.size < count) scratch = ShortArray(count)
                            shorts.get(scratch, 0, count)
                            builder.add(scratch, count)
                        }
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
            return builder.build().takeIf { it.values.isNotEmpty() }
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
