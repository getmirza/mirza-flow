package app.getmirza.qalam

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/** An output asked for and not saved yet. [error] set: it stopped, and the page shows why with a retry. */
data class PendingOutput(val key: String, val error: String? = null)

/** The outputs still to come, one small JSON file per recording, written atomically. */
class OutputJobStore(private val dir: File) {
    @Synchronized fun load(id: Long): List<PendingOutput> = runCatching {
        val o = JSONObject(file(id).readText())
        o.keys().asSequence().map { k -> PendingOutput(k, o.optJSONObject(k)?.optString("error")?.ifEmpty { null }) }.toList()
    }.getOrDefault(emptyList())

    @Synchronized fun put(id: Long, pending: PendingOutput) = save(id, load(id).filterNot { it.key == pending.key } + pending)

    @Synchronized fun remove(id: Long, key: String) = save(id, load(id).filterNot { it.key == key })

    @Synchronized fun forget(id: Long) {
        file(id).delete()
    }

    /** Recording ids with outputs still waiting (not stopped). */
    @Synchronized fun waiting(): List<Pair<Long, String>> =
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().flatMap { f ->
            val id = f.nameWithoutExtension.toLongOrNull() ?: return@flatMap emptyList()
            load(id).filter { it.error == null }.map { id to it.key }
        }

    private fun save(id: Long, list: List<PendingOutput>) {
        if (list.isEmpty()) { file(id).delete(); return }
        dir.mkdirs()
        val o = JSONObject()
        list.forEach { p -> o.put(p.key, JSONObject().apply { p.error?.let { put("error", it) } }) }
        val tmp = File(dir, "$id.json.tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file(id))) {
            file(id).delete()
            tmp.renameTo(file(id))
        }
    }

    private fun file(id: Long) = File(dir, "$id.json")
}

/**
 * Minutes, booklet, summary and translations of a recording's text (plan §5.6, step ۲ج). Asking for one queues it
 * with Android's job scheduler ([OutputWorker]), so it is made even if the page or the app is closed, and waits for
 * the internet. The result is saved into the recording's own text file ([TranscriptDoc.withOutput]); the spoken
 * text is never changed. The user's marks, sections and voice notes go along, with their times.
 */
class FileOutputs private constructor(context: Context) {
    private val app = context.applicationContext
    private val library = RecordingLibrary(app)
    private val store = OutputJobStore(File(app.filesDir, "outputs"))
    private val reviews = ReviewStore(File(app.filesDir, "review"))
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)

    fun pending(item: LibraryItem): List<PendingOutput> = store.load(item.id)

    /** Being made right now (not only waiting for the internet). */
    fun isWorking(item: LibraryItem, key: String) = "${item.id}/$key" in running

    /** Queues [request] for [item]; asking again while it waits or runs does nothing more. */
    fun request(item: LibraryItem, request: OutputRequest) {
        store.put(item.id, PendingOutput(request.key))
        OutputWorker.enqueue(app, item.id, request.key)
        Monitoring.event("output_requested", mapOf("kind" to request.kind.id, "target" to (request.target?.code ?: "")))
        notifyChanged()
    }

    /** Removes a stopped output from the page («بستن» on its row). */
    fun dismiss(item: LibraryItem, key: String) {
        store.remove(item.id, key)
        notifyChanged()
    }

    fun forget(item: LibraryItem) = store.forget(item.id)

    /** After a restart: queued outputs go back to the scheduler (asking twice is harmless). */
    fun resumeUnfinished() = store.waiting().forEach { (id, key) -> OutputWorker.enqueue(app, id, key) }

    /** One attempt at output [key] of recording [id]; called by [OutputWorker]. */
    fun work(id: Long, key: String): LibraryTranscriber.Outcome {
        val item = library.get(id) ?: run { store.forget(id); return LibraryTranscriber.Outcome.STOPPED }
        val request = OutputRequest.fromKey(key) ?: run { store.remove(id, key); return LibraryTranscriber.Outcome.STOPPED }
        // Dismissed or already made meanwhile.
        if (store.load(id).none { it.key == key && it.error == null }) return LibraryTranscriber.Outcome.STOPPED
        val tag = "$id/$key"
        running.add(tag)
        notifyChanged()
        return try {
            make(item, request)
        } catch (e: Exception) {
            Report.problem("output_failed", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to tag, "kind" to request.kind.id))
            stop(item, request, "ساخته نشد. دوباره امتحان کنید.", "crash")
        } finally {
            running.remove(tag)
            notifyChanged()
        }
    }

    /** The scheduler tried many times without success. */
    fun giveUp(id: Long, key: String) {
        val item = library.get(id) ?: return
        val request = OutputRequest.fromKey(key) ?: return
        stop(item, request, "ساخته نشد؛ اتصال را بررسی کنید و دوباره بزنید.", "gave_up")
    }

    private fun make(item: LibraryItem, request: OutputRequest): LibraryTranscriber.Outcome {
        val api = MirzaApi(Prefs(app))
        if (!api.auth.isSignedIn) return stop(item, request, LibraryTranscriber.SIGN_IN_ERROR, "signed_out")
        val uri = LibraryTranscriber.get(app).job(item).mdUri?.let(Uri::parse)
            ?: return stop(item, request, "این ضبط هنوز متن ندارد.", "no_text")
        val markdown = TextFiles.read(app, uri) ?: return stop(item, request, "فایل متن پیدا نشد.", "no_file")
        val text = TranscriptDoc.body(markdown)
        if (text.isBlank()) return stop(item, request, "متن این ضبط خالی است.", "empty")
        val notes = if (request.kind.usesNotes) ProcessNotes.format(reviews.load(item.id)) else null
        val started = System.currentTimeMillis()
        val result = try {
            api.processMeeting(text, request.kind.template, request.target?.server, notes).first
        } catch (e: ApiException) {
            return when (e.code) {
                401, 403 -> stop(item, request, LibraryTranscriber.SIGN_IN_ERROR, e.code)
                402 -> stop(item, request, "اعتبار کافی نیست.", e.code)
                // Busy, restarting, not updated yet, or the same request still running there: later.
                404, 408, 429, in 500..504 -> LibraryTranscriber.Outcome.LATER
                else -> stop(item, request, "ساخته نشد. دوباره امتحان کنید.", e.code)
            }
        } catch (e: IOException) {
            return LibraryTranscriber.Outcome.LATER
        }
        // Into the file as it is now: the user may have edited the text meanwhile.
        TextFiles.update(app, uri) { doc ->
            if (request.kind == OutputKind.SUMMARY) TranscriptDoc.withSummary(doc, result)
            else TranscriptDoc.withOutput(doc, request.key, request.label, result)
        }
        store.remove(item.id, request.key)
        Monitoring.event("output_ready", mapOf(
            "kind" to request.kind.id, "target" to (request.target?.code ?: ""), "chars" to text.length,
            "notes" to (notes?.lines()?.size ?: 0), "ms" to (System.currentTimeMillis() - started),
        ))
        return LibraryTranscriber.Outcome.DONE
    }

    private fun stop(item: LibraryItem, request: OutputRequest, message: String, reason: Any): LibraryTranscriber.Outcome {
        store.put(item.id, PendingOutput(request.key, message))
        Monitoring.event("output_stopped", mapOf("kind" to request.kind.id, "reason" to reason))
        return LibraryTranscriber.Outcome.STOPPED
    }

    private fun notifyChanged() = listeners.forEach { runCatching { it() } }

    companion object {
        @Volatile private var instance: FileOutputs? = null

        fun get(context: Context): FileOutputs =
            instance ?: synchronized(this) { instance ?: FileOutputs(context).also { instance = it } }
    }
}
