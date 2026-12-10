package app.getmirza.qalam

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * One voice recording: microphone → Opus → Ogg file in the visible folder. Pausing keeps the file
 * open and continues the same stream. Everything that touches the disk runs on a single thread,
 * so a slow write never blocks the microphone thread.
 */
class RecorderSession(
    private val library: RecordingLibrary,
    private val onProgress: (elapsedMs: Long, level: Float) -> Unit,
    private val onFailed: (String) -> Unit,
) {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-recorder-io") }
    /** Called with every block of microphone audio (a copy), e.g. to feed a live draft. Must be quick; failures are ignored. */
    @Volatile var onAudio: ((ByteArray, Int, startMs: Long) -> Unit)? = null
    /** The meeting's sound (online meetings); mixed into every microphone block when set. */
    @Volatile var system: OnlineSource? = null
    /** Called with the loudness of the microphone and of the meeting's sound for every block. */
    @Volatile var onSources: ((mic: Float, system: Float) -> Unit)? = null
    /** Called for every block with where it starts in the recording and its 50 ms levels ([Loudness]). */
    @Volatile var onLevels: ((startMs: Long, levels: List<Loudness.Level>) -> Unit)? = null
    /** Told when Android takes the microphone away (a meeting or call holds it) and when it gives it back. */
    @Volatile var onMicSilenced: ((Boolean) -> Unit)? = null
    private val silenceWatch = SilenceWatch { silenced -> onMicSilenced?.let { runCatching { it(silenced) } } }
    private var open: OpenRecording? = null
    private var writer: OggOpusWriter? = null
    private var encoder: OpusEncoder? = null
    private var mic: MicRecorder? = null

    /** Android's id for the microphone capture (0 when not recording), to ask whether Android silences it. */
    val micSessionId: Int get() = mic?.sessionId ?: 0
    @Volatile private var samples = 0L
    @Volatile private var failed = false
    @Volatile private var note: NoteSink? = null

    val item: LibraryItem? get() = open?.item
    val elapsedMs: Long get() = samples * 1000 / MicRecorder.SAMPLE_RATE

    /**
     * A voice note is a second copy of the same microphone stream, written to its own small file while
     * the main recording carries on untouched: holding the note button never costs a second of the meeting.
     */
    private class NoteSink(val file: File, val startMs: Long) {
        val out = FileOutputStream(file)
        val writer = OggOpusWriter(out)
        val encoder = OpusEncoder(onHeader = { writer.writeHeaders(it) }, onPacket = { p, n -> writer.addPacket(p, n) })
        @Volatile var samples = 0L
    }

    /** Starts copying the microphone into [file]; false when a note is already running or the file cannot be made. */
    fun startNote(file: File): Boolean {
        if (note != null || mic == null) return false
        return try {
            note = NoteSink(file, elapsedMs)
            true
        } catch (e: Exception) {
            runCatching { file.delete() }
            false
        }
    }

    /** Ends the running note; returns where it started and how long it lasted, or null when none was running. */
    fun stopNote(): Pair<Long, Long>? {
        val n = note ?: return null
        note = null
        runCatching {
            io.submit {
                runCatching { n.encoder.finish() }
                runCatching { n.writer.finish() }
                runCatching { n.out.close() }
            }.get(5, TimeUnit.SECONDS)
        }
        return n.startMs to n.samples * 1000 / MicRecorder.SAMPLE_RATE
    }

    /** Creates the file and starts the microphone; throws when either cannot start. */
    fun start(folder: String = library.defaultFolder): LibraryItem {
        val file = library.create(folder = folder)
        try {
            val w = OggOpusWriter(file.out)
            encoder = OpusEncoder(
                onHeader = { w.writeHeaders(it) },
                onPacket = { p, n -> w.addPacket(p, n) },
            )
            writer = w
            open = file
            if (!startMic()) throw IOException("microphone is busy")
        } catch (e: Exception) {
            runCatching { encoder?.finish() }
            file.close()
            runCatching { library.delete(file.item) }
            open = null; writer = null; encoder = null
            throw e
        }
        return file.item
    }

    fun pause() {
        mic?.stop()
        mic = null
    }

    /** Returns false when the microphone is taken by another app; the recording stays paused. */
    fun resume(): Boolean = mic != null || startMic()

    /** Ends the recording and returns the saved file, or null when nothing was recorded. */
    fun stop(): LibraryItem? {
        mic?.stop()
        mic = null
        stopNote()
        val file = open ?: return null
        val result = io.submit<Boolean> {
            try {
                runCatching { encoder?.finish() }
                runCatching { writer?.finish() }
            } finally {
                file.close()
            }
            samples > 0
        }.let { runCatching { it.get(10, TimeUnit.SECONDS) }.getOrDefault(true) }
        io.shutdown()
        open = null; writer = null; encoder = null
        return if (result) file.item else null.also { runCatching { library.delete(file.item) } }
    }

    private fun startMic(): Boolean {
        val recorder = MicRecorder(onError = { fail(tr("میکروفون قطع شد؛ ضبط تا همین‌جا ذخیره شد.", "The microphone was cut off; the recording is saved up to here.")) }) { frame, size ->
            // The frame buffer is reused by the capture loop, so it is copied before it is queued.
            val micCopy = frame.copyOf(size)
            // With an online meeting the file gets both voices; a failure in the mix falls back to the microphone alone.
            val source = system
            val copy = if (source != null) runCatching { source.mix(micCopy, size) }.getOrDefault(micCopy) else micCopy
            val blockStartMs = elapsedMs
            samples += size / 2
            note?.let { n ->
                n.samples += size / 2
                io.execute { runCatching { n.encoder.encode(micCopy) } } // a voice note is always the microphone only
            }
            io.execute {
                if (failed) return@execute
                try {
                    encoder?.encode(copy)
                } catch (e: Exception) {
                    fail(tr("نوشتن فایل ناموفق بود؛ ضبط تا همین‌جا ذخیره شد.", "Writing the file failed; the recording is saved up to here."))
                }
            }
            onAudio?.let { send -> runCatching { send(copy, size, blockStartMs) } }
            onSources?.let { report -> runCatching { report(peak(micCopy), source?.systemPeak ?: 0f) } }
            onLevels?.let { report -> runCatching { report(blockStartMs, Loudness.slices(copy, size)) } }
            runCatching { silenceWatch.frame(micCopy, size) }
            onProgress(elapsedMs, peak(copy))
        }
        if (!recorder.start()) return false
        mic = recorder
        return true
    }

    private fun fail(message: String) {
        if (failed) return
        failed = true
        onFailed(message)
    }

    private fun peak(pcm: ByteArray): Float {
        var max = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
            max = maxOf(max, abs(s.toShort().toInt()))
            i += 2
        }
        return max / 32768f
    }
}

/**
 * Notices when Android has taken the microphone away. During a meeting or a call (Meet, WhatsApp, a phone call)
 * Android gives the microphone to that app and hands every ordinary app exact zeros. A real room, however quiet,
 * is never exactly zero, so [SILENCED_AFTER_MS] of zeros means "silenced". [onChange] is told once per change.
 * (Android's own signal for this, AudioRecordingConfiguration.isClientSilenced, is not on every phone; zeros are.)
 */
class SilenceWatch(private val onChange: (Boolean) -> Unit) {
    private var zeroMs = 0L
    private var silenced = false

    /** One block of 16 kHz mono 16-bit audio: [size] bytes of [pcm]. */
    fun frame(pcm: ByteArray, size: Int) {
        var allZero = true
        for (i in 0 until size) if (pcm[i].toInt() != 0) { allZero = false; break }
        if (allZero) {
            zeroMs += size / 2 * 1000L / MicRecorder.SAMPLE_RATE
            if (!silenced && zeroMs >= SILENCED_AFTER_MS) { silenced = true; onChange(true) }
        } else {
            zeroMs = 0
            if (silenced) { silenced = false; onChange(false) }
        }
    }

    companion object {
        const val SILENCED_AFTER_MS = 2_000L
    }
}
