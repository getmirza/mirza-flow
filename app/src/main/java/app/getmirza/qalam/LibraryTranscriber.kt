package app.getmirza.qalam

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

/**
 * "Get the text" for a saved recording: upload → server transcription → a Markdown file in
 * `Documents/میرزا قلم` named after the recording, and the recording itself renamed with a
 * suggested title (only when the user never renamed it). Progress is saved after every step, so a
 * closed app or a dropped connection resumes from the last step; the audio is never touched.
 */
class LibraryTranscriber private constructor(context: Context) {
    private val app = context.applicationContext
    private val library = RecordingLibrary(app)
    private val jobs = TextJobStore(File(app.filesDir, "library-text"))
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-library-text") }
    private val running = ConcurrentHashMap.newKeySet<Long>()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    fun job(item: LibraryItem): TextJob = jobs.load(item.id)
    fun isRunning(item: LibraryItem) = item.id in running

    /** Picks up jobs left unfinished by a closed app. */
    fun resumePending() {
        jobs.unfinished().forEach { id -> library.get(id)?.let { start(it) } }
    }

    fun forget(item: LibraryItem) = jobs.delete(item.id)

    /** Puts the recording's previous name back after an automatic title; the text file keeps its own name. */
    fun undoTitle(item: LibraryItem) {
        val job = jobs.load(item.id)
        val from = job.renamedFrom ?: return
        runCatching { library.rename(item, from) }
        jobs.save(item.id, job.copy(renamedFrom = null))
        notifyChanged()
    }

    /** Starts (or retries) the text for [item]; does nothing when it is already running or done. */
    fun start(item: LibraryItem) {
        if (jobs.load(item.id).done || !running.add(item.id)) return
        notifyChanged()
        io.execute {
            try {
                run(item)
            } catch (e: Exception) {
                Report.problem("library_text_failed", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to item.id.toString()))
                fail(item, "رونویسی ناموفق بود. صدا روی گوشی سالم است؛ دوباره امتحان کنید.")
            } finally {
                running.remove(item.id)
                notifyChanged()
            }
        }
    }

    private fun run(item: LibraryItem) {
        val api = MirzaApi(Prefs(app))
        if (!api.auth.isSignedIn) return fail(item, "برای گرفتن متن باید وارد حساب میرزا شوید.")
        var job = jobs.load(item.id).copy(error = null)
        val deadline = System.currentTimeMillis() + MAX_RUN_MS
        while (true) {
            try {
                when {
                    job.mediaUrl == null -> {
                        val url = api.uploadMediaStream(
                            { app.contentResolver.openInputStream(item.uri) ?: throw IOException("could not read the recording") },
                            item.sizeBytes, item.mime, item.name,
                        )
                        job = job.copy(mediaUrl = url, attempts = 0).also { jobs.save(item.id, it) }
                    }
                    job.taskUid == null -> {
                        val seconds = library.durationMs(item) / 1000.0
                        val uid = api.createTranscribe(job.mediaUrl!!, seconds.takeIf { it > 0 })
                        job = job.copy(taskUid = uid, attempts = 0).also { jobs.save(item.id, it) }
                    }
                    else -> {
                        val status = api.transcribeStatus(job.taskUid!!)
                        when (status.state) {
                            TranscribeStatus.State.DONE -> {
                                finish(item, job, cleanTranscript(status.text.orEmpty()))
                                return
                            }
                            TranscribeStatus.State.FAILED -> {
                                // The uploaded file stays; a retry creates a fresh task from it.
                                jobs.save(item.id, job.copy(taskUid = null, error = status.error ?: "رونویسی ناموفق بود"))
                                return
                            }
                            TranscribeStatus.State.RUNNING -> {
                                if (System.currentTimeMillis() > deadline) return fail(item, "رونویسی طول کشید؛ بعداً دوباره امتحان کنید.", keep = job)
                                Thread.sleep(POLL_MS)
                            }
                        }
                    }
                }
            } catch (e: ApiException) {
                when (e.code) {
                    401, 403 -> return fail(item, "برای گرفتن متن باید دوباره وارد حساب میرزا شوید.", keep = job)
                    402 -> return fail(item, "اعتبار کافی نیست.", keep = job)
                    404 -> if (job.taskUid != null) job = job.copy(taskUid = null).also { jobs.save(item.id, it) } else job = backoff(item, job, e) ?: return
                    else -> job = backoff(item, job, e) ?: return
                }
            } catch (e: IOException) {
                job = backoff(item, job, e) ?: return
            }
        }
    }

    /** Waits before the next try; returns null (stop) once the retries are used up. */
    private fun backoff(item: LibraryItem, job: TextJob, e: Exception): TextJob? {
        val next = job.copy(attempts = job.attempts + 1)
        jobs.save(item.id, next)
        if (next.attempts > MAX_ATTEMPTS) {
            Report.problem("library_text_network", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to item.id.toString()))
            fail(item, "ارسال نشد؛ اتصال را بررسی کنید و دوباره بزنید. صدا روی گوشی سالم است.", keep = next)
            return null
        }
        Thread.sleep(minOf(BASE_BACKOFF_MS shl (next.attempts - 1).coerceAtMost(5), MAX_BACKOFF_MS))
        return next
    }

    private fun fail(item: LibraryItem, message: String, keep: TextJob? = null) {
        jobs.save(item.id, (keep ?: jobs.load(item.id)).copy(error = message))
    }

    private fun finish(item: LibraryItem, job: TextJob, transcript: String) {
        if (transcript.isBlank()) return fail(item, "در این صدا گفتاری پیدا نشد.", keep = job.copy(taskUid = null))
        val baseName = FileMeta.baseName(item.name)
        val title = TranscriptDoc.suggestTitle(transcript)
        // Rename the recording only if the user never did; the text file gets the same name.
        val finalBase = if (title != null && TranscriptDoc.hasDefaultName(baseName)) title else baseName
        val md = markdownFor(item, title ?: FileMeta.title(item.name, Prefs(app).usesJalali()), transcript)
        val saved = writeMarkdown(finalBase, md)
        // Save the text's location first: from here on the job is done, whatever the rename does.
        val renamed = finalBase != baseName
        val done = job.copy(mdUri = saved.first.toString(), mdName = saved.second, taskUid = null, error = null, renamedFrom = if (renamed) baseName else null)
        jobs.save(item.id, done)
        if (renamed) {
            runCatching { library.rename(item, finalBase) }
                .onFailure {
                    jobs.save(item.id, done.copy(renamedFrom = null))
                    Report.problem("library_rename_failed", it.message ?: it::class.java.simpleName, it)
                }
        }
    }

    /** The text file of a recording: its title, when it was recorded and how long, then the words. */
    private fun markdownFor(item: LibraryItem, title: String, transcript: String): String {
        val at = java.time.Instant.ofEpochSecond(item.modifiedSec).atZone(java.time.ZoneId.systemDefault())
        val recordedAt = Dates.fullDate(at.toLocalDate(), Prefs(app).usesJalali()) + "، " + Dates.time(at)
        return TranscriptDoc.markdown(title, transcript, recordedAt, Dates.duration(library.durationMs(item)))
    }

    /**
     * Keeps a text that already exists for [item] (a recording moved over from the old recorder, which had its text
     * made back then): it is written as the recording's text file and the job is marked done, so it is never fetched again.
     */
    fun adopt(item: LibraryItem, transcript: String) {
        if (transcript.isBlank() || jobs.load(item.id).done) return
        val base = FileMeta.baseName(item.name)
        val saved = writeMarkdown(base, markdownFor(item, FileMeta.title(item.name, Prefs(app).usesJalali()), transcript))
        jobs.save(item.id, TextJob(mdUri = saved.first.toString(), mdName = saved.second))
        notifyChanged()
    }

    /** Creates `Documents/میرزا قلم/<name>.md` through MediaStore (no storage permission); returns its Uri and final name. */
    private fun writeMarkdown(base: String, content: String): Pair<Uri, String> {
        val resolver = app.contentResolver
        val collection = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val values = ContentValues().apply {
            put(MediaStore.Files.FileColumns.DISPLAY_NAME, "$base.md")
            put(MediaStore.Files.FileColumns.MIME_TYPE, "text/markdown")
            put(MediaStore.Files.FileColumns.RELATIVE_PATH, "Documents/${RecordingLibrary.APP_FOLDER}/")
        }
        val uri = resolver.insert(collection, values) ?: throw IOException("could not create the text file")
        try {
            resolver.openOutputStream(uri, "wt")!!.use { it.write(content.toByteArray(Charsets.UTF_8)) }
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw e
        }
        val name = resolver.query(uri, arrayOf(MediaStore.Files.FileColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "$base.md"
        return uri to name
    }

    private fun notifyChanged() = listeners.forEach { runCatching { it() } }

    companion object {
        private const val POLL_MS = 3_000L
        private const val MAX_RUN_MS = 20 * 60_000L
        private const val MAX_ATTEMPTS = 6
        private const val BASE_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 60_000L

        @Volatile private var instance: LibraryTranscriber? = null

        fun get(context: Context): LibraryTranscriber =
            instance ?: synchronized(this) { instance ?: LibraryTranscriber(context).also { instance = it } }
    }
}
