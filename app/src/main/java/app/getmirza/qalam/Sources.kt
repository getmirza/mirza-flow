package app.getmirza.qalam

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit

/** What a non-audio source is: a link, or a file from the phone (a document or picture, or a plain text). */
enum class SourceKind { LINK, DOCUMENT, TEXT }

/**
 * A link or a file the user added (step ۲ج, plan §5.5). Its text, once read, is a Markdown file in
 * `Documents/میرزا قلم` like a recording's, so summary, outputs and other apps all work the same way.
 * A file from the phone is first copied into the app ([file]), so it does not matter if the original goes away.
 */
data class SourceItem(
    val id: Long,
    val kind: SourceKind,
    val title: String,
    val createdSec: Long,
    val url: String? = null,
    val file: String? = null,
    val mime: String? = null,
    val fileName: String? = null,
    /** The user named it: a title from the content never replaces it. */
    val userTitle: Boolean = false,
    val mediaUrl: String? = null,
    val taskPath: String? = null,
    val taskUid: String? = null,
    val mdUri: String? = null,
    val error: String? = null,
    val queued: Boolean = false,
    /** A scanned document (step 10): its PDF and its flat page pictures in `Documents/میرزا قلم`. */
    val pdfUri: String? = null,
    val pageUris: List<String> = emptyList(),
) {
    val done get() = mdUri != null

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("kind", kind.name); put("title", title); put("created", createdSec)
        url?.let { put("url", it) }; file?.let { put("file", it) }; mime?.let { put("mime", it) }
        fileName?.let { put("file_name", it) }; if (userTitle) put("user_title", true)
        mediaUrl?.let { put("media_url", it) }; taskPath?.let { put("task_path", it) }; taskUid?.let { put("task_uid", it) }
        mdUri?.let { put("md_uri", it) }; error?.let { put("error", it) }; if (queued) put("queued", true)
        pdfUri?.let { put("pdf_uri", it) }; if (pageUris.isNotEmpty()) put("page_uris", org.json.JSONArray(pageUris))
    }

    companion object {
        fun fromJson(o: JSONObject) = SourceItem(
            id = o.getLong("id"),
            kind = runCatching { SourceKind.valueOf(o.getString("kind")) }.getOrDefault(SourceKind.LINK),
            title = o.optString("title"),
            createdSec = o.optLong("created"),
            url = o.optString("url").ifEmpty { null },
            file = o.optString("file").ifEmpty { null },
            mime = o.optString("mime").ifEmpty { null },
            fileName = o.optString("file_name").ifEmpty { null },
            userTitle = o.optBoolean("user_title"),
            mediaUrl = o.optString("media_url").ifEmpty { null },
            taskPath = o.optString("task_path").ifEmpty { null },
            taskUid = o.optString("task_uid").ifEmpty { null },
            mdUri = o.optString("md_uri").ifEmpty { null },
            error = o.optString("error").ifEmpty { null },
            queued = o.optBoolean("queued"),
            pdfUri = o.optString("pdf_uri").ifEmpty { null },
            pageUris = o.optJSONArray("page_uris")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty(),
        )
    }
}

/** One small JSON file per source, written atomically. */
class SourceStore(private val dir: File) {
    @Synchronized fun get(id: Long): SourceItem? = runCatching { SourceItem.fromJson(JSONObject(file(id).readText())) }.getOrNull()

    @Synchronized fun all(): List<SourceItem> =
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { f -> f.nameWithoutExtension.toLongOrNull()?.let { get(it) } }

    @Synchronized fun save(item: SourceItem) {
        dir.mkdirs()
        val tmp = File(dir, "${item.id}.json.tmp")
        tmp.writeText(item.toJson().toString())
        if (!tmp.renameTo(file(item.id))) {
            file(item.id).delete()
            tmp.renameTo(file(item.id))
        }
    }

    /** Changes the saved item as it is now (another thread may have saved it meanwhile). */
    @Synchronized fun update(id: Long, change: (SourceItem) -> SourceItem): SourceItem? = get(id)?.let(change)?.also { save(it) }

    @Synchronized fun delete(id: Long) {
        file(id).delete()
    }

    private fun file(id: Long) = File(dir, "$id.json")
}

/**
 * Adds links and files and turns them into text, through Android's job scheduler ([SourceWorker]) like a recording:
 * only with internet, kept after the app closes, tried again later. Each step is saved, so a new attempt continues
 * from where the last stopped (upload → server task → text file). The text then gets a summary like a meeting.
 */
class Sources private constructor(context: Context) {
    private val app = context.applicationContext
    private val store = SourceStore(File(app.filesDir, "sources"))
    private val files = File(app.filesDir, "source-files")
    private val running = ConcurrentHashMap.newKeySet<Long>()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    fun all(): List<SourceItem> = store.all()
    fun get(id: Long): SourceItem? = store.get(id)
    fun isWorking(id: Long) = id in running

    /** A pasted or shared link. Null when there is no web address in [text]. */
    fun addLink(text: String): SourceItem? {
        val link = SourceLinks.firstUrl(text) ?: return null
        val item = SourceItem(newId(), SourceKind.LINK, SourceLinks.host(link), nowSec(), url = link)
        store.save(item)
        Monitoring.event("source_added", mapOf("kind" to "link", "reader" to SourceLinks.reader(link).name.lowercase()))
        start(item.id)
        return item
    }

    /**
     * A file from the phone (picked or shared): copied into the app first. Blocks: call off the main thread.
     * Pictures, PDF and Office files are read by the server; a plain text is read here.
     */
    fun addFile(uri: Uri, typeHint: String? = null): SourceItem {
        val resolver = app.contentResolver
        val mime = resolver.getType(uri) ?: typeHint ?: "application/octet-stream"
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "file"
        val kind = if (mime.startsWith("text/")) SourceKind.TEXT else SourceKind.DOCUMENT
        val limit = if (kind == SourceKind.TEXT) MAX_TEXT_BYTES else MAX_FILE_BYTES
        val id = newId()
        files.mkdirs()
        // Short private name (a long Persian name can pass the file system's limit); the real name is kept in the record.
        val ext = name.substringAfterLast('.', "").take(8).filter { it.isLetterOrDigit() }
        val copy = File(files, if (ext.isEmpty()) "$id" else "$id.$ext")
        try {
            val input = resolver.openInputStream(uri) ?: throw IOException("could not read the file")
            input.use { src ->
                copy.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = src.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > limit) throw TooLarge()
                        out.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            copy.delete() // nothing half-copied stays behind
            throw e
        }
        val item = SourceItem(id, kind, FileMeta.baseName(name).ifBlank { name }, nowSec(), file = copy.path, mime = mime, fileName = name, queued = true)
        store.save(item)
        Monitoring.event("source_added", mapOf("kind" to kind.name.lowercase(), "mime" to mime, "bytes" to copy.length()))
        // A plain text needs no server: it is ready at once. It is saved as queued first, so a crash mid-way resumes it.
        if (kind == SourceKind.TEXT) work(item.id) else start(item.id)
        return store.get(id) ?: item
    }

    /**
     * A scanned document (step 10): [readFile] (in the app, the colour pages) goes to the server for its text
     * exactly like a picked PDF; [pdfUri] and [pageUris] are what the user keeps in `Documents/میرزا قلم`.
     */
    fun addScan(title: String, readFile: File, mime: String, pdfUri: String, pageUris: List<String>, pages: Int): SourceItem {
        val item = SourceItem(newId(), SourceKind.DOCUMENT, title, nowSec(), file = readFile.path, mime = mime,
            fileName = "$title.pdf", queued = true, pdfUri = pdfUri, pageUris = pageUris)
        store.save(item)
        Monitoring.event("source_added", mapOf("kind" to "scan", "mime" to mime, "pages" to pages, "bytes" to readFile.length()))
        start(item.id)
        return item
    }

    /** Where a scan's file for reading goes: the same private folder as picked files. */
    fun scanReadFile(ext: String): File = File(files.apply { mkdirs() }, "${newId()}.$ext")

    /** A file over [MAX_FILE_BYTES] (or a text over [MAX_TEXT_BYTES]): not copied, so it never fills the phone. */
    class TooLarge : IOException("file too large")

    /** Starts (or retries) reading a source; a second call while it waits or runs does nothing. */
    fun start(id: Long) {
        val item = store.get(id) ?: return
        if (item.done) return
        // A retry after a stop starts a fresh server task (the user asked); waiting or running ones keep theirs.
        store.save(item.copy(queued = true, error = null, taskUid = if (item.error != null) null else item.taskUid))
        SourceWorker.enqueue(app, id)
        notifyChanged()
    }

    /** After sign-in or a restart: sources that waited for an account, or were queued, continue. */
    fun resumeUnfinished() {
        val signedIn = MirzaApi(Prefs(app)).auth.isSignedIn
        store.all().filter { !it.done && (it.queued || (signedIn && it.error == LibraryTranscriber.SIGN_IN_ERROR)) }.forEach { start(it.id) }
    }

    fun rename(id: Long, title: String) {
        val clean = TranscriptDoc.safeName(title).ifBlank { return }
        val item = store.update(id) { it.copy(title = clean, userTitle = true) } ?: return
        item.mdUri?.let { runCatching { TextFiles.update(app, Uri.parse(it)) { doc -> TranscriptDoc.withTitle(doc, clean) } } }
        notifyChanged()
    }

    /** Removes the source, its copy of the file and its text file. Blocks. */
    fun delete(id: Long) {
        val item = store.get(id) ?: return
        // Stop its reading first, so a running attempt cannot save it back.
        WorkManager.getInstance(app).cancelUniqueWork("source-$id")
        item.file?.let { File(it).delete() }
        item.mdUri?.let { runCatching { app.contentResolver.delete(Uri.parse(it), null, null) } }
        (listOfNotNull(item.pdfUri) + item.pageUris).forEach { runCatching { app.contentResolver.delete(Uri.parse(it), null, null) } }
        runCatching { LibraryDb.get(app).forgetKey("source:$id") }
        store.delete(id)
        FileOutputs.get(app).forget(id)
        Monitoring.event("source_deleted", mapOf("kind" to item.kind.name.lowercase()))
        notifyChanged()
    }

    /** One attempt; called by [SourceWorker]. */
    fun work(id: Long): LibraryTranscriber.Outcome {
        val item = store.get(id) ?: return LibraryTranscriber.Outcome.STOPPED
        if (item.done) return LibraryTranscriber.Outcome.DONE
        running.add(id)
        notifyChanged()
        return try {
            read(item)
        } catch (e: Exception) {
            Report.problem("source_failed", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to id.toString(), "kind" to item.kind.name))
            fail(id, tr("خوانده نشد. دوباره امتحان کنید.", "Couldn't be read. Try again."), "crash")
        } finally {
            running.remove(id)
            notifyChanged()
        }
    }

    fun giveUp(id: Long) {
        fail(id, tr("خوانده نشد؛ اتصال را بررسی کنید و دوباره بزنید.", "Couldn't be read; check the connection and tap again."), "gave_up")
        notifyChanged()
    }

    private fun read(start: SourceItem): LibraryTranscriber.Outcome {
        if (start.kind == SourceKind.TEXT) {
            val text = start.file?.let { File(it).readText() }.orEmpty()
            return if (text.isBlank()) fail(start.id, tr("این فایل متنی خالی است.", "This text file is empty."), "empty") else finish(start, text, null, MirzaApi(Prefs(app)))
        }
        val api = MirzaApi(Prefs(app))
        if (!api.auth.isSignedIn) return fail(start.id, LibraryTranscriber.SIGN_IN_ERROR, "signed_out")
        var item = start
        val deadline = System.currentTimeMillis() + MAX_RUN_MS
        while (true) {
            try {
                when {
                    item.kind == SourceKind.DOCUMENT && item.mediaUrl == null -> {
                        val f = File(item.file ?: return fail(item.id, tr("فایل پیدا نشد.", "File not found."), "no_file"))
                        val url = api.uploadMediaFile(f, item.mime ?: "application/octet-stream")
                        // Into the record as it is now; gone means it was deleted meanwhile.
                        item = store.update(item.id) { it.copy(mediaUrl = url) } ?: return LibraryTranscriber.Outcome.STOPPED
                    }
                    item.taskUid == null -> {
                        val (path, body) = taskFor(item)
                        val key = "source:${item.id}"
                        val kind = when (item.kind) { SourceKind.LINK -> "link"; SourceKind.DOCUMENT -> "document"; SourceKind.TEXT -> "text" }
                        // The library's fixed id for this file goes with the task, so the server joins the text to the same entry.
                        val ref = LibraryDb.get(app).refForTask(key, kind, item.title, item.createdSec * 1000)
                        val uid = api.createSourceTask(path, body, ref, LibrarySyncing.isProcessOnly(app, key))
                        item = store.update(item.id) { it.copy(taskPath = path, taskUid = uid) } ?: return LibraryTranscriber.Outcome.STOPPED
                        notifyChanged()
                    }
                    else -> {
                        val task = api.sourceTaskStatus(item.taskPath!!, item.taskUid!!)
                        when (task.status.state) {
                            TranscribeStatus.State.DONE -> {
                                val text = task.status.text.orEmpty().trim()
                                return if (text.isBlank()) fail(item.id, tr("متنی در آن پیدا نشد.", "No text was found in it."), "empty") else finish(item, text, task.title, api)
                            }
                            // The upload stays; a retry makes a new task from it.
                            TranscribeStatus.State.FAILED -> {
                                store.update(item.id) { it.copy(taskUid = null) }
                                return fail(item.id, tr("خوانده نشد. دوباره امتحان کنید.", "Couldn't be read. Try again."), "server_failed")
                            }
                            TranscribeStatus.State.RUNNING -> {
                                if (System.currentTimeMillis() > deadline) return LibraryTranscriber.Outcome.LATER
                                Thread.sleep(POLL_MS)
                                if (store.get(item.id) == null) return LibraryTranscriber.Outcome.STOPPED // deleted meanwhile
                            }
                        }
                    }
                }
            } catch (e: ApiException) {
                return when (e.code) {
                    401, 403 -> fail(item.id, LibraryTranscriber.SIGN_IN_ERROR, e.code)
                    402 -> fail(item.id, tr("اعتبار کافی نیست.", "Not enough credit."), e.code)
                    // A restarting or not-updated server can answer 404 for a task that exists: try later with the
                    // same task, never start a second (paid) one by itself. «دوباره امتحان کنید» starts afresh.
                    // The server cannot read this link or file: say so, without trying again (and paying) by itself.
                    400, 413, 415, 422 -> fail(item.id, tr("این را نمی‌شود خواند.", "This can't be read."), e.code)
                    else -> LibraryTranscriber.Outcome.LATER
                }
            } catch (e: IOException) {
                return LibraryTranscriber.Outcome.LATER
            }
        }
    }

    private fun taskFor(item: SourceItem): Pair<String, JSONObject> {
        if (item.kind == SourceKind.DOCUMENT) return "/ocrs" to JSONObject().put("file_url", MediaNames.safeUrl(item.mediaUrl!!))
        val link = item.url!!
        return when (val reader = SourceLinks.reader(link)) {
            SourceLinks.Reader.YOUTUBE -> reader.path to JSONObject().put("video_id", link)
            SourceLinks.Reader.SOCIAL -> reader.path to JSONObject().put("file_url", link)
            SourceLinks.Reader.PAGE -> reader.path to JSONObject().put("url", link)
        }
    }

    /** Writes the text file: its title, where it came from, when it was added, then the text. A long one gets a summary. */
    private fun finish(old: SourceItem, text: String, serverTitle: String?, api: MirzaApi): LibraryTranscriber.Outcome {
        // The record as it is now: the user may have renamed it (their name stays) or deleted it meanwhile.
        val item = store.get(old.id) ?: return LibraryTranscriber.Outcome.STOPPED
        val title = when {
            item.userTitle -> item.title
            serverTitle != null -> TranscriptDoc.safeName(serverTitle).take(80)
            else -> runCatching { api.title(text) }.getOrNull()?.let { TranscriptDoc.safeName(it) }?.takeIf { FileNames.isMeaningful(it) }
        }?.ifBlank { null } ?: item.title
        val at = java.time.Instant.ofEpochSecond(item.createdSec).atZone(java.time.ZoneId.systemDefault())
        val added = Dates.fullDate(at.toLocalDate(), Prefs(app).usesJalali()) + tr("، ", ", ") + Dates.time(at)
        val origin = item.url ?: item.fileName.orEmpty()
        val markdown = buildString {
            append("# ").append(title).append("\n\n")
            if (origin.isNotBlank()) append("> منبع: ").append(origin).append('\n')
            append("> افزوده‌شده: ").append(added).append("\n\n")
            append(text).append('\n')
        }
        val (uri, _) = TextFiles.create(app, title, markdown)
        val done = store.update(item.id) {
            it.copy(title = if (it.userTitle) it.title else title, mdUri = uri.toString(), taskUid = null, error = null, queued = false)
        } ?: run {
            // Deleted while its text was being written: the new text file goes too.
            runCatching { app.contentResolver.delete(uri, null, null) }
            return LibraryTranscriber.Outcome.STOPPED
        }
        Monitoring.event("source_ready", mapOf("kind" to item.kind.name.lowercase(), "chars" to text.length, "titled" to (title != item.title)))
        if (text.length >= LibraryTranscriber.SUMMARY_MIN_CHARS && api.auth.isSignedIn) {
            FileOutputs.get(app).request(done.id, OutputRequest(OutputKind.SUMMARY))
        }
        // Outputs asked for before the text (minutes, study notes) start now.
        FileOutputs.get(app).textArrived(done.id)
        notifyChanged()
        return LibraryTranscriber.Outcome.DONE
    }

    private fun fail(id: Long, message: String, reason: Any): LibraryTranscriber.Outcome {
        store.update(id) { it.copy(error = message, queued = false) }
        Monitoring.event("source_stopped", mapOf("reason" to reason))
        return LibraryTranscriber.Outcome.STOPPED
    }

    private fun notifyChanged() {
        listeners.forEach { runCatching { it() } }
        LibrarySyncing.kick(app)
    }

    companion object {
        private const val POLL_MS = 3_000L
        private const val MAX_RUN_MS = 8 * 60_000L

        /** A picture or document larger than this is not copied (it would fill the phone and the reader limits pages). */
        const val MAX_FILE_BYTES = 50L * 1024 * 1024
        const val MAX_TEXT_BYTES = 2L * 1024 * 1024

        private val lastId = java.util.concurrent.atomic.AtomicLong(0)

        /**
         * Far above MediaStore ids (recordings), so a source and a recording never share an id; always larger than the
         * last one, so files added in the same millisecond never collide.
         */
        private fun newId(): Long = lastId.updateAndGet { prev -> maxOf(prev + 1, System.currentTimeMillis() * 10) }
        private fun nowSec() = System.currentTimeMillis() / 1000

        @Volatile private var instance: Sources? = null

        fun get(context: Context): Sources =
            instance ?: synchronized(this) { instance ?: Sources(context).also { instance = it } }
    }
}

/** One source's reading, run by Android's job scheduler like [TextWorker]. */
class SourceWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, -1)
        if (id < 0) return Result.success()
        val sources = Sources.get(applicationContext)
        return when (sources.work(id)) {
            LibraryTranscriber.Outcome.DONE, LibraryTranscriber.Outcome.STOPPED -> Result.success()
            LibraryTranscriber.Outcome.LATER ->
                if (runAttemptCount + 1 >= MAX_ATTEMPTS) { sources.giveUp(id); Result.success() } else Result.retry()
        }
    }

    companion object {
        private const val KEY_ID = "source_id"
        private const val MAX_ATTEMPTS = 10

        fun enqueue(context: Context, id: Long) {
            val request = OneTimeWorkRequest.Builder(SourceWorker::class.java)
                .setInputData(Data.Builder().putLong(KEY_ID, id).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("source-$id", ExistingWorkPolicy.KEEP, request)
        }
    }
}
