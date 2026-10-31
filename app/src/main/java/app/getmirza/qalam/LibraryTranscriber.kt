package app.getmirza.qalam

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The text of a saved recording, without a tap (plan step 2): upload → server transcription → a Markdown file in
 * `Documents/میرزا قلم`, and a title from the content when the file has no real title yet (§4.3).
 *
 * Android's job scheduler ([TextWorker]) runs the work, so it continues after the app is closed or the phone
 * restarts, and waits for the internet when there is none. Each step is saved as soon as it is done
 * ([TextJob]), so a new attempt continues from the last step. The audio is never touched.
 */
class LibraryTranscriber private constructor(context: Context) {
    private val app = context.applicationContext
    private val library = RecordingLibrary(app)
    private val jobs = TextJobStore(File(app.filesDir, "library-text"))
    private val titles = TitleSources(app)
    /** Recordings whose work is running right now, in this app. */
    private val running = ConcurrentHashMap.newKeySet<Long>()
    /** How much of each upload has gone, in percent. */
    private val uploaded = ConcurrentHashMap<Long, Int>()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    enum class Outcome {
        /** The text is ready. */
        DONE,
        /** Not now (no internet, server busy, still transcribing): try again later from where it stopped. */
        LATER,
        /** Stopped for a reason a new try cannot fix by itself (signed out, no credit, no speech). */
        STOPPED,
    }

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    fun job(item: LibraryItem): TextJob = jobs.load(item.id)

    /** Waiting for its turn or the internet, or running now. */
    fun isRunning(item: LibraryItem) = item.id in running || jobs.load(item.id).queued

    /** Running right now (not only waiting). */
    fun isWorking(item: LibraryItem) = item.id in running

    /** Upload percent while the recording is being sent; null otherwise. */
    fun uploadPercent(item: LibraryItem): Int? = uploaded[item.id]

    fun forget(item: LibraryItem) {
        jobs.delete(item.id)
        titles.forget(item.id)
    }

    /** A new recording or a shared file: its text comes by itself when the user is signed in. */
    fun auto(item: LibraryItem) {
        if (!MirzaApi(Prefs(app)).auth.isSignedIn) return
        start(item)
    }

    /**
     * Just signed in: recordings made since automatic text began (this version), still without text, get it.
     * Older recordings keep their «گرفتن متن» button: their text costs credit the user never asked to spend.
     * Texts that stopped only because the user was signed out continue too, whatever their age.
     */
    fun catchUp() {
        val since = Prefs(app).autoTextSinceSec
        library.list().forEach { item ->
            val job = jobs.load(item.id)
            if (job.done || job.queued) return@forEach
            val newAndWaiting = item.createdSec >= since && job.error == null
            if (newAndWaiting || job.error == SIGN_IN_ERROR) start(item)
        }
    }

    /** Work an older version left half done (it had no job scheduler) continues. */
    fun resumeUnfinished() {
        jobs.unfinished().forEach { id ->
            val job = jobs.load(id)
            if (job.error == null && (job.queued || job.mediaUrl != null)) library.get(id)?.let { start(it) }
        }
    }

    /** Starts (or retries) the text for [item]; nothing happens when it is already waiting, running or done. */
    fun start(item: LibraryItem) {
        val job = jobs.load(item.id)
        if (job.done) return
        jobs.save(item.id, job.copy(queued = true, error = null))
        TextWorker.enqueue(app, item.id)
        notifyChanged()
    }

    /** Puts the recording's previous name back after an automatic title. From then on the app leaves the name alone. */
    fun undoTitle(item: LibraryItem) {
        val job = jobs.load(item.id)
        val from = job.renamedFrom ?: return
        runCatching { library.rename(item, from) }
        titles.markUser(item.id)
        jobs.save(item.id, job.copy(renamedFrom = null))
        notifyChanged()
    }

    /** The user closed the «عنوان از متن گذاشته شد» row: the title stays, and the row does not come back. */
    fun keepTitle(item: LibraryItem) {
        val job = jobs.load(item.id)
        if (job.renamedFrom != null) jobs.save(item.id, job.copy(renamedFrom = null))
    }

    /** The user typed a new name: the app never changes it again. */
    fun userRenamed(item: LibraryItem) {
        titles.markUser(item.id)
        val job = jobs.load(item.id)
        if (job.renamedFrom != null) jobs.save(item.id, job.copy(renamedFrom = null))
    }

    /** One attempt at the text of recording [id]; called by [TextWorker]. [onPercent] gets the upload progress. */
    fun work(id: Long, onPercent: (Int) -> Unit): Outcome {
        val item = library.get(id) ?: run {
            // The recording was deleted meanwhile: nothing to do.
            jobs.delete(id)
            return Outcome.STOPPED
        }
        running.add(id)
        notifyChanged()
        return try {
            run(item, onPercent)
        } catch (e: Exception) {
            Report.problem("library_text_failed", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to id.toString()))
            fail(item, "رونویسی ناموفق بود. صدا روی گوشی سالم است؛ دوباره امتحان کنید.")
            Outcome.STOPPED
        } finally {
            running.remove(id)
            uploaded.remove(id)
            notifyChanged()
        }
    }

    /** The scheduler tried many times without success: show the error and a «دوباره امتحان کنید» button. */
    fun giveUp(id: Long) {
        library.get(id)?.let { fail(it, "ارسال نشد؛ اتصال را بررسی کنید و دوباره بزنید. صدا روی گوشی سالم است.") }
        notifyChanged()
    }

    private fun run(item: LibraryItem, onPercent: (Int) -> Unit): Outcome {
        val api = MirzaApi(Prefs(app))
        if (!api.auth.isSignedIn) return stop(item, SIGN_IN_ERROR)
        var job = jobs.load(item.id)
        // The scheduler gives one attempt about ten minutes; leave before that and continue in the next one.
        val deadline = System.currentTimeMillis() + MAX_RUN_MS
        while (true) {
            try {
                when {
                    job.mediaUrl == null -> {
                        val url = api.uploadMediaStream(
                            { app.contentResolver.openInputStream(item.uri) ?: throw IOException("could not read the recording") },
                            item.sizeBytes, item.mime, item.name,
                        ) { sent -> reportUpload(item, sent, onPercent) }
                        uploaded.remove(item.id)
                        job = job.copy(mediaUrl = url).also { jobs.save(item.id, it) }
                    }
                    job.taskUid == null -> {
                        val seconds = library.durationMs(item) / 1000.0
                        val uid = api.createTranscribe(job.mediaUrl!!, seconds.takeIf { it > 0 })
                        job = job.copy(taskUid = uid).also { jobs.save(item.id, it) }
                        notifyChanged()
                    }
                    else -> {
                        val status = api.transcribeStatus(job.taskUid!!)
                        when (status.state) {
                            TranscribeStatus.State.DONE -> return finish(item, job, cleanTranscript(status.text.orEmpty()))
                            // The uploaded file stays; a retry creates a fresh task from it.
                            TranscribeStatus.State.FAILED -> return stop(item, status.error ?: "رونویسی ناموفق بود", job.copy(taskUid = null))
                            TranscribeStatus.State.RUNNING -> {
                                if (System.currentTimeMillis() > deadline) return Outcome.LATER
                                Thread.sleep(POLL_MS)
                            }
                        }
                    }
                }
            } catch (e: ApiException) {
                when (e.code) {
                    401, 403 -> return stop(item, SIGN_IN_ERROR, job)
                    402 -> return stop(item, "اعتبار کافی نیست.", job)
                    // The server forgot the task: make a new one from the same upload.
                    404 -> if (job.taskUid != null) job = job.copy(taskUid = null).also { jobs.save(item.id, it) } else return Outcome.LATER
                    else -> return Outcome.LATER
                }
            } catch (e: IOException) {
                return Outcome.LATER
            }
        }
    }

    private fun reportUpload(item: LibraryItem, sent: Long, onPercent: (Int) -> Unit) {
        if (item.sizeBytes <= 0) return
        val percent = (sent * 100 / item.sizeBytes).toInt().coerceIn(0, 100)
        if (uploaded.put(item.id, percent) == percent) return
        onPercent(percent)
        notifyChanged()
    }

    private fun stop(item: LibraryItem, message: String, keep: TextJob? = null): Outcome {
        fail(item, message, keep)
        return Outcome.STOPPED
    }

    private fun fail(item: LibraryItem, message: String, keep: TextJob? = null) {
        jobs.save(item.id, (keep ?: jobs.load(item.id)).copy(error = message, queued = false))
    }

    private fun finish(item: LibraryItem, job: TextJob, transcript: String): Outcome {
        if (transcript.isBlank()) return stop(item, "در این صدا گفتاری پیدا نشد.", job.copy(taskUid = null))
        val baseName = FileMeta.baseName(item.name)
        // A title from the content, only when nobody chose a real one (§4.3). Quick and on the phone for now;
        // the model's title replaces it in step 2b, as long as it is still the app's title.
        val suggested = TranscriptDoc.suggestTitle(transcript)?.takeIf { titles.mayRetitle(item.id, item.name) }
        val finalBase = suggested ?: baseName
        val title = suggested ?: FileMeta.title(item.name, Prefs(app).usesJalali(), madeSec = item.createdSec)
        val saved = writeMarkdown(finalBase, markdownFor(item, title, transcript))
        // Save the text's location first: from here on the job is done, whatever the rename does.
        val renamed = finalBase != baseName
        val done = job.copy(mdUri = saved.first.toString(), mdName = saved.second, taskUid = null, error = null, queued = false, renamedFrom = if (renamed) baseName else null)
        jobs.save(item.id, done)
        if (renamed) {
            runCatching { library.rename(item, finalBase) }
                .onSuccess { titles.markAuto(item.id) }
                .onFailure {
                    jobs.save(item.id, done.copy(renamedFrom = null))
                    Report.problem("library_rename_failed", it.message ?: it::class.java.simpleName, it)
                }
        }
        Monitoring.event("text_ready", mapOf("titled" to renamed))
        return Outcome.DONE
    }

    /** The text file of a recording: its title, when it was recorded and how long, then the words. */
    private fun markdownFor(item: LibraryItem, title: String, transcript: String): String {
        val at = java.time.Instant.ofEpochSecond(FileMeta.madeSec(item.name, item.createdSec)).atZone(java.time.ZoneId.systemDefault())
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
        val saved = writeMarkdown(base, markdownFor(item, FileMeta.title(item.name, Prefs(app).usesJalali(), madeSec = item.createdSec), transcript))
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
        /** Shown when the text needs a signed-in account; signing in starts these texts again ([catchUp]). */
        const val SIGN_IN_ERROR = "برای گرفتن متن وارد حساب میرزا شوید."

        private const val POLL_MS = 3_000L
        /** Below the scheduler's ten minutes for one attempt. */
        private const val MAX_RUN_MS = 8 * 60_000L

        @Volatile private var instance: LibraryTranscriber? = null

        fun get(context: Context): LibraryTranscriber =
            instance ?: synchronized(this) { instance ?: LibraryTranscriber(context).also { instance = it } }
    }
}
