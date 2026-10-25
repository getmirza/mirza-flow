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
 * Live text of one recorded segment. [complete] is false when the live socket was lost or not used
 * (offline, signed out): the audio is on disk and the whole recording is transcribed in the background.
 */
data class SegmentResult(val text: String, val complete: Boolean, val error: String? = null)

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
    private var pendingDone: ((SegmentResult) -> Unit)? = null
    private var segmentError: String? = null

    @Volatile private var cancelled = false

    private var playback: PlaybackCapture? = null

    /** Main thread. Called when the live socket is given up while recording; audio keeps being saved locally. */
    var onConnectionLost: ((micLost: Boolean) -> Unit)? = null

    /** True while the running segment mixes captured playback with the microphone. */
    @Volatile var systemAudioActive = false
        private set

    /**
     * Main thread. Records into [file] (appending; the caller owns it and it is never deleted here).
     * Returns false if the microphone cannot start. With a [projection], also captures other apps'
     * playback; check [systemAudioActive] to see whether that worked.
     *
     * With [live], frames also stream to the realtime socket for live text. If the socket fails it
     * is retried (three connection failures in total, replaying the file); after that recording just
     * continues to disk. Without [live] (offline, signed out) the segment is recorded only.
     */
    fun startSegment(file: java.io.File, live: Boolean, projection: MediaProjection? = null): Boolean {
        cancelled = false
        segment = TranscriptAccumulator()
        segmentError = null
        ++generation
        val sp = FileSpool(file)
        spool = sp
        val l = if (!live) null else SegmentLink(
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
            onLocalOnly = { if (pendingDone != null) deliverLocal() else onConnectionLost?.invoke(false) },
        )
        link = l
        l?.start()
        // The microphone clock drives the mix; captured playback is folded into each mic frame.
        // Playback is optional: if it cannot start, the segment runs on the microphone alone.
        val playbackBuffer = PlaybackBuffer(PLAYBACK_BUFFER_SAMPLES)
        val capture = projection?.let { PlaybackCapture(it) { samples -> playbackBuffer.write(samples) } }
        val withPlayback = capture?.start() == true
        playback = if (withPlayback) capture else null
        systemAudioActive = withPlayback
        val gen = generation
        val recorder = MicRecorder(onError = { main.post { onMicLost(gen) } }) { buf, len ->
            val frame = if (withPlayback) {
                val micSamples = pcm16ToShorts(buf, len)
                shortsToPcm16(mixPcm16(micSamples, playbackBuffer.read(micSamples.size)))
            } else {
                buf.copyOf(len)
            }
            onLevel(pcmLevel(frame, frame.size))
            if (l != null) l.send(frame, frame.size) else sp.append(frame, frame.size)
        }
        mic = recorder
        if (!recorder.start()) {
            stopPlayback()
            l?.cancel()
            link = null
            sp.close()
            spool = null
            mic = null
            return false
        }
        return true
    }

    /** The microphone died mid-segment (taken by a call, revoked): keep what was recorded. */
    private fun onMicLost(gen: Int) {
        if (gen != generation) return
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

    /** Main thread. Stops capture and reports this segment's live text; the audio stays on disk. */
    fun stopSegment(done: (SegmentResult) -> Unit) {
        mic?.stop()
        mic = null
        stopPlayback()
        val l = link
        pendingDone = done
        if (l == null || l.localOnly) { deliverLocal(); return }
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
        spool?.close()
        spool = null
        val text = cleanTranscript(segment.finalText.ifBlank { segment.liveText })
        val err = segmentError
        done(SegmentResult(text, complete = err == null && text.isNotEmpty(), error = err))
    }

    /** No live text for (all of) this segment: report what arrived; the recording is transcribed later. */
    private fun deliverLocal() {
        val done = pendingDone ?: return
        pendingDone = null
        generation++
        link?.cancel()
        link = null
        spool?.close()
        spool = null
        val text = cleanTranscript(segment.finalText.ifBlank { segment.liveText })
        done(SegmentResult(text, complete = false, error = segmentError))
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
        spool?.close() // never delete recorded audio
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
        const val END_WAIT_MS = 4_000L
        const val FILE_FINISH_WAIT_S = 180L
        const val TIMEOUT_US = 10_000L
        const val CHUNK_BYTES = MicRecorder.SAMPLE_RATE / 10 * 2 // 100 ms
        const val MAX_QUEUE_BYTES = 512L * 1024
    }
}
