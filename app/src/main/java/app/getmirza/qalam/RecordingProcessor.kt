package app.getmirza.qalam

import android.media.MediaMetadataRetriever
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Takes finished recordings through compress → upload → server transcription, one at a time,
 * saving progress in each recording's metadata after every step so it resumes after a crash,
 * a closed app or a dropped network. Network errors are retried with backoff; the audio is never
 * deleted here (raw PCM only after a verified compressed copy exists).
 */
class RecordingProcessor(
    private val api: MirzaApi,
    private val onChange: (Recording) -> Unit,
) {
    private val io = Executors.newSingleThreadExecutor()
    private val queued = ConcurrentHashMap.newKeySet<String>()

    /** [force] retries a FAILED recording from where it stopped. */
    fun enqueue(rec: Recording, force: Boolean = false) {
        if (!queued.add(rec.id)) return
        io.execute {
            try {
                run(rec, force)
            } catch (e: Exception) {
                rec.update { it.copy(state = RecordingState.FAILED, error = e.message ?: "خطای ناشناخته") }
                onChange(rec)
            } finally {
                queued.remove(rec.id)
            }
        }
    }

    fun isBusy(rec: Recording) = rec.id in queued

    /** Compresses now if needed (for sharing), then calls [then] with the file or the error. */
    fun withCompressedAudio(rec: Recording, then: (Result<java.io.File>) -> Unit) {
        io.execute { then(runCatching { ensureCompressed(rec); rec.audioFile }) }
    }

    private fun run(rec: Recording, force: Boolean) {
        if (rec.meta.state == RecordingState.FAILED) {
            if (!force) return
            rec.update { it.copy(state = RecordingState.SAVED, error = null, attempts = 0) }
            onChange(rec)
        }
        while (true) {
            val m = rec.meta
            val step = nextRecordingStep(m, rec.audioFile.length() > 0, rec.pcmBytes() > 0)
            try {
                when (step) {
                    RecordingStep.NONE -> return
                    RecordingStep.COMPRESS -> try {
                        ensureCompressed(rec)
                    } catch (e: Exception) {
                        // The raw audio stays; a transcribed recording keeps its text and state.
                        if (m.state != RecordingState.DONE) fail(rec, "آماده‌سازی صدا ناموفق بود؛ صدای اصلی روی گوشی ذخیره است.")
                        return
                    }
                    RecordingStep.UPLOAD -> {
                        if (!api.auth.isSignedIn) {
                            rec.update { it.copy(error = SIGN_IN_NEEDED) }
                            onChange(rec)
                            return
                        }
                        rec.update { it.copy(state = RecordingState.UPLOADING, error = null) }
                        onChange(rec)
                        val url = api.uploadMediaFile(rec.audioFile, "audio/mp4")
                        rec.update { it.copy(mediaUrl = url, attempts = 0) }
                    }
                    RecordingStep.CREATE_TASK -> {
                        val seconds = (m.durationMs.takeIf { it > 0 } ?: rec.pcmDurationMs()) / 1000.0
                        val uid = api.createTranscribe(m.mediaUrl!!, seconds.takeIf { it > 0 })
                        rec.update { it.copy(taskUid = uid, state = RecordingState.TRANSCRIBING, attempts = 0) }
                    }
                    RecordingStep.POLL -> {
                        val s = api.transcribeStatus(m.taskUid!!)
                        when (s.state) {
                            TranscribeStatus.State.DONE -> rec.update {
                                it.copy(
                                    state = RecordingState.DONE,
                                    transcript = cleanTranscript(s.text.orEmpty()).ifBlank { it.transcript },
                                    error = null,
                                    attempts = 0,
                                )
                            }
                            TranscribeStatus.State.FAILED -> {
                                // Keep the uploaded file; a retry starts a fresh task from it.
                                rec.update { it.copy(state = RecordingState.FAILED, taskUid = null, error = s.error) }
                                onChange(rec)
                                return
                            }
                            TranscribeStatus.State.RUNNING -> Thread.sleep(POLL_MS)
                        }
                    }
                }
                onChange(rec)
            } catch (e: ApiException) {
                when (e.code) {
                    401, 403 -> { rec.update { it.copy(error = SIGN_IN_NEEDED) }; onChange(rec); return }
                    402 -> { fail(rec, "اعتبار کافی نیست"); return }
                    404 -> if (step == RecordingStep.POLL) rec.update { it.copy(taskUid = null) } else backoff(rec, e) ?: return
                    else -> backoff(rec, e) ?: return
                }
            } catch (e: java.io.IOException) {
                backoff(rec, e) ?: return
            }
        }
    }

    /** Sleeps before the next try; returns null (stop) once retries are used up. */
    private fun backoff(rec: Recording, e: Exception): Unit? {
        val m = rec.update { it.copy(attempts = it.attempts + 1, error = NETWORK_RETRY) }
        onChange(rec)
        if (m.attempts > MAX_ATTEMPTS) {
            fail(rec, "ارسال نشد (${e.message ?: "اتصال برقرار نشد"}). صدا روی گوشی ذخیره است؛ «دوباره» را بزنید.")
            return null
        }
        Thread.sleep(minOf(BASE_BACKOFF_MS shl (m.attempts - 1).coerceAtMost(5), MAX_BACKOFF_MS))
        return Unit
    }

    private fun fail(rec: Recording, message: String) {
        Report.problem("recording_processing_failed", message, tags = mapOf("operation_id" to rec.id))
        rec.update { it.copy(state = RecordingState.FAILED, error = message) }
        onChange(rec)
    }

    private fun ensureCompressed(rec: Recording) {
        if (rec.audioFile.length() > 0) return
        val segments = rec.segments().filter { it.length() > 0 }
        AudioCompressor.compress(segments, rec.audioFile)
        val expected = rec.pcmDurationMs()
        val actual = durationMs(rec.audioFile)
        // Drop the raw copy only when the compressed one is verifiably the whole recording.
        if (actual > 0 && abs(actual - expected) <= maxOf(2_000L, expected / 50)) rec.dropPcmIfCompressed()
        if (rec.meta.durationMs <= 0) rec.update { it.copy(durationMs = maxOf(actual, expected)) }
    }

    private fun durationMs(file: java.io.File): Long = runCatching {
        MediaMetadataRetriever().run {
            try {
                setDataSource(file.path)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L
            } finally {
                release()
            }
        }
    }.getOrDefault(0L)

    companion object {
        const val SIGN_IN_NEEDED = "برای رونویسی وارد حساب میرزا شوید؛ صدا روی گوشی ذخیره است."
        const val NETWORK_RETRY = "اینترنت در دسترس نیست؛ دوباره تلاش می‌شود…"
        private const val POLL_MS = 10_000L
        private const val BASE_BACKOFF_MS = 15_000L
        private const val MAX_BACKOFF_MS = 5 * 60_000L
        private const val MAX_ATTEMPTS = 8
    }
}

/** Process-wide recordings store and worker, so uploads outlive any one screen. */
object RecordingsHub {
    @Volatile private var store: RecordingStore? = null
    @Volatile private var processor: RecordingProcessor? = null

    /** The recording being made right now; never treated as interrupted. */
    @Volatile var activeId: String? = null

    private val listeners = java.util.concurrent.CopyOnWriteArraySet<(Recording) -> Unit>()

    fun store(context: android.content.Context): RecordingStore = store ?: synchronized(this) {
        store ?: RecordingStore(java.io.File(context.applicationContext.filesDir, "recordings")).also { store = it }
    }

    fun processor(context: android.content.Context): RecordingProcessor = processor ?: synchronized(this) {
        processor ?: RecordingProcessor(MirzaApi(Prefs(context.applicationContext))) { rec ->
            listeners.forEach { it(rec) }
        }.also { processor = it }
    }

    fun addListener(l: (Recording) -> Unit) = listeners.add(l)
    fun removeListener(l: (Recording) -> Unit) = listeners.remove(l)

    /** Recovers recordings cut off by a crash and resumes every unfinished one. */
    fun resumeAll(context: android.content.Context) {
        val s = store(context)
        s.recoverInterrupted(activeId)
        val p = processor(context)
        s.list().forEach { r ->
            val m = r.meta
            val unfinished = m.state == RecordingState.SAVED || m.state == RecordingState.UPLOADING ||
                m.state == RecordingState.TRANSCRIBING
            val rawOnly = m.state == RecordingState.DONE && r.pcmBytes() > 0 && r.audioFile.length() == 0L
            if (unfinished || rawOnly) p.enqueue(r)
        }
    }
}
