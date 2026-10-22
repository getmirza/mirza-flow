package app.getmirza.qalam

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Handler
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Transcript of an audio file; [complete] is false when the stream broke before the engine finished. */
data class FileTranscript(val text: String, val complete: Boolean)

/**
 * Long-form transcription on top of the realtime socket.
 *
 * Recording is segmented: every pause/finish ends the current socket session and
 * returns its text, so a long pause never depends on an idle WebSocket staying open.
 * Files are decoded to 16 kHz mono PCM and streamed through the same endpoint.
 */
class MeetingTranscriber(
    private val context: Context,
    private val api: MirzaApi,
    private val main: Handler,
    private val onLevel: (Float) -> Unit,
) {
    private var mic: MicRecorder? = null
    private var session: RealtimeSession? = null // file transcription only
    private var link: SegmentLink? = null
    private var spool: FileSpool? = null
    private var segment = TranscriptAccumulator()
    private var generation = 0
    private var pendingDone: ((Result<String>) -> Unit)? = null
    private var segmentError: String? = null
    private val batchIo = java.util.concurrent.Executors.newSingleThreadExecutor()

    @Volatile private var cancelled = false

    private var playback: PlaybackCapture? = null

    /** Main thread. Called when the live socket is given up while recording; audio keeps being saved locally. */
    var onConnectionLost: ((micLost: Boolean) -> Unit)? = null

    /** True while the running segment mixes captured playback with the microphone. */
    @Volatile var systemAudioActive = false
        private set

    /**
     * Main thread. Returns false if the microphone cannot start. With a [projection], also
     * captures other apps' playback; check [systemAudioActive] to see whether that worked.
     *
     * Every frame is also written to a local file. If the socket fails, it is retried (three
     * connection failures in total, replaying the file); after that recording continues locally
     * and the file is sent for batch transcription when the segment ends.
     */
    fun startSegment(projection: MediaProjection? = null): Boolean {
        cancelled = false
        segment = TranscriptAccumulator()
        segmentError = null
        ++generation
        val sp = FileSpool(java.io.File(context.cacheDir, SPOOL_NAME)).also { it.clear() }
        spool = sp
        val l = SegmentLink(
            open = { listener -> api.openRealtime(MicRecorder.SAMPLE_RATE, listener, detectDeviceLanguageHints(context)) },
            spool = sp,
            post = { block -> main.post(block) },
            onMessage = { message ->
                segment.apply(message)
                when (message) {
                    is ServerMessage.Finished -> deliver()
                    is ServerMessage.Error -> { segmentError = message.detail; deliver() }
                    else -> Unit
                }
            },
            // The replay covers the whole segment, so text from the dead socket would be duplicated.
            onRestart = { segment = TranscriptAccumulator() },
            onLocalOnly = { if (pendingDone != null) deliverFromBatch() else onConnectionLost?.invoke(false) },
        )
        link = l
        l.start()
        // The microphone clock drives the mix; captured playback is folded into each mic frame.
        // Playback is optional: if it cannot start, the segment runs on the microphone alone.
        val playbackBuffer = PlaybackBuffer(PLAYBACK_BUFFER_SAMPLES)
        val capture = projection?.let { PlaybackCapture(it) { samples -> playbackBuffer.write(samples) } }
        val withPlayback = capture?.start() == true
        playback = if (withPlayback) capture else null
        systemAudioActive = withPlayback
        val recorder = MicRecorder(onError = { main.post { onMicLost(l) } }) { buf, len ->
            val frame = if (withPlayback) {
                val micSamples = pcm16ToShorts(buf, len)
                shortsToPcm16(mixPcm16(micSamples, playbackBuffer.read(micSamples.size)))
            } else {
                buf.copyOf(len)
            }
            onLevel(pcmLevel(frame, frame.size))
            l.send(frame, frame.size)
        }
        mic = recorder
        if (!recorder.start()) {
            stopPlayback()
            l.cancel()
            link = null
            sp.clear()
            spool = null
            mic = null
            return false
        }
        return true
    }

    /** The microphone died mid-segment (taken by a call, revoked): keep what was recorded. */
    private fun onMicLost(from: SegmentLink) {
        if (link !== from) return
        mic?.stop()
        mic = null
        stopPlayback()
        segmentError = "میکروفون قطع شد"
        onConnectionLost?.invoke(true)
    }

    private fun stopPlayback() {
        playback?.stop()
        playback = null
        systemAudioActive = false
    }

    /** Main thread. Stops capture and reports this segment's text; keeps partial text on error. */
    fun stopSegment(done: (Result<String>) -> Unit) {
        mic?.stop()
        mic = null
        stopPlayback()
        val l = link
        if (l == null) { done(Result.success("")); return }
        pendingDone = done
        if (l.localOnly) { deliverFromBatch(); return }
        l.end()
        // The server normally answers "finished"; never wait longer than this for the tail.
        val gen = generation
        main.postDelayed({ if (gen == generation) deliver() }, END_WAIT_MS)
    }

    private fun deliver() {
        val done = pendingDone ?: return
        pendingDone = null
        generation++
        link?.cancel()
        link = null
        spool?.clear()
        spool = null
        val text = cleanTranscript(segment.finalText.ifBlank { segment.liveText })
        val err = segmentError
        done(if (err != null && text.isEmpty()) Result.failure(ApiException(0, err)) else Result.success(text))
    }

    /** The live socket is gone: transcribe the locally saved audio in one batch request. */
    private fun deliverFromBatch() {
        val done = pendingDone ?: return
        pendingDone = null
        val gen = ++generation
        link?.cancel()
        link = null
        val sp = spool
        spool = null
        if (sp == null || sp.size == 0L) { sp?.clear(); done(Result.success("")); return }
        batchIo.execute {
            val result = runCatching { api.transcribeBatchFile(sp.file) }
            main.post {
                if (gen != generation) return@post
                result.onSuccess { sp.clear() }
                done(
                    result.fold(
                        onSuccess = { Result.success(cleanTranscript(it)) },
                        onFailure = { Result.failure(ApiException(0, "ارسال صدا ناموفق بود (${it.message ?: "اتصال برقرار نشد"})")) },
                    ),
                )
            }
        }
    }

    /** Blocking; run off the main thread. */
    fun transcribeFile(uri: Uri, onProgress: (Float) -> Unit): FileTranscript {
        cancelled = false
        val acc = TranscriptAccumulator()
        val finished = CountDownLatch(1)
        val failed = java.util.concurrent.atomic.AtomicBoolean(false)
        val s = api.openRealtime(MicRecorder.SAMPLE_RATE, object : RealtimeListener {
            override fun onOpen() = Unit
            override fun onMessage(message: ServerMessage) {
                synchronized(acc) { acc.apply(message) }
                if (message is ServerMessage.Finished) finished.countDown()
                if (message is ServerMessage.Error) { failed.set(true); finished.countDown() }
            }
            override fun onFailure(error: Throwable) { failed.set(true); finished.countDown() }
        }, detectDeviceLanguageHints(context))
        session = s
        try {
            decodeTo16kPcm(uri, onProgress) { bytes ->
                if (failed.get()) throw StreamBroken()
                var off = 0
                while (off < bytes.size) {
                    val n = minOf(CHUNK_BYTES, bytes.size - off)
                    s.sendAudio(bytes.copyOfRange(off, off + n), n)
                    off += n
                }
                while (s.queuedBytes() > MAX_QUEUE_BYTES && !cancelled && !failed.get()) Thread.sleep(20)
            }
            if (!cancelled && !failed.get()) {
                s.end()
                finished.await(FILE_FINISH_WAIT_S, TimeUnit.SECONDS)
            }
        } catch (_: StreamBroken) {
            failed.set(true)
        } finally {
            s.cancel()
            session = null
        }
        val text = synchronized(acc) { cleanTranscript(acc.finalText.ifBlank { acc.liveText }) }
        return FileTranscript(text, complete = !failed.get() && !cancelled)
    }

    fun cancel() {
        cancelled = true
        generation++
        pendingDone = null
        mic?.stop()
        mic = null
        stopPlayback()
        link?.cancel()
        link = null
        spool?.clear()
        spool = null
        session?.cancel()
        session = null
    }

    private class StreamBroken : RuntimeException()

    private fun decodeTo16kPcm(uri: Uri, onProgress: (Float) -> Unit, sink: (ByteArray) -> Unit) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw ApiException(0, "فایل صوتی معتبر نیست")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            val dec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
            codec = dec
            dec.configure(format, null, null, 0)
            dec.start()

            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            while (!outputDone && !cancelled) {
                if (!inputDone) {
                    val idx = dec.dequeueInputBuffer(TIMEOUT_US)
                    if (idx >= 0) {
                        val size = extractor.readSampleData(dec.getInputBuffer(idx)!!, 0)
                        if (size < 0) {
                            dec.queueInputBuffer(idx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            dec.queueInputBuffer(idx, 0, size, extractor.sampleTime, 0)
                            if (durationUs > 0) onProgress((extractor.sampleTime.toFloat() / durationUs).coerceIn(0f, 1f))
                            extractor.advance()
                        }
                    }
                }
                val out = dec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = dec.outputFormat
                        rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    out >= 0 -> {
                        if (info.size > 0) {
                            val buf = dec.getOutputBuffer(out)!!
                            buf.position(info.offset).limit(info.offset + info.size)
                            val shorts = ShortArray(info.size / 2)
                            buf.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(shorts)
                            sink(shortsToBytes(toMono16k(shorts, channels, rate)))
                        }
                        dec.releaseOutputBuffer(out, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                }
            }
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            codec?.release()
            extractor.release()
        }
    }

    private fun shortsToBytes(shorts: ShortArray): ByteArray {
        val bb = ByteBuffer.allocate(shorts.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bb.asShortBuffer().put(shorts)
        return bb.array()
    }

    private companion object {
        const val PLAYBACK_BUFFER_SAMPLES = MicRecorder.SAMPLE_RATE * 2 // 2 s; older playback is dropped
        const val SPOOL_NAME = "mirza-segment.pcm"
        const val END_WAIT_MS = 4_000L
        const val FILE_FINISH_WAIT_S = 180L
        const val TIMEOUT_US = 10_000L
        const val CHUNK_BYTES = MicRecorder.SAMPLE_RATE / 10 * 2 // 100 ms
        const val MAX_QUEUE_BYTES = 512L * 1024
    }
}
