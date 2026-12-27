package app.getmirza.qalam

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * An output asked for and not saved yet. [error] set: it stopped, and the page shows why with a retry. [asked]: when
 * it was asked for, so an older run never clears or fails a newer ask. [notBefore] («از نو»): the server must not hand
 * back a result it made before this time. [waitingText]: asked before the file had its text; it starts once the text
 * arrives ([WaitForText]). [task]: the server's task for it; from then on the app only asks how that one stands.
 */
data class PendingOutput(
    val key: String,
    val error: String? = null,
    val asked: Long = 0,
    val notBefore: Long = 0,
    val waitingText: Boolean = false,
    val task: String? = null,
)

/**
 * The rule for an output asked for before its file's text exists: it waits, and starts when the text is there.
 * Plain functions, so the rule is tested without Android.
 */
object WaitForText {
    /** An ask made now waits when the file has no text yet. */
    fun waits(hasText: Boolean): Boolean = !hasText

    /** The asks that wait for their text and have not stopped; they start once the text arrives. */
    fun waiting(pending: List<PendingOutput>): List<PendingOutput> = pending.filter { it.waitingText && it.error == null }
}

/** The outputs still to come, one small JSON file per recording, written atomically. */
class OutputJobStore(private val dir: File) {
    @Synchronized fun load(id: Long): List<PendingOutput> = runCatching {
        val o = JSONObject(file(id).readText())
        o.keys().asSequence().map { k ->
            val p = o.optJSONObject(k)
            PendingOutput(
                k, p?.optString("error")?.ifEmpty { null }, p?.optLong("asked") ?: 0, p?.optLong("not_before") ?: 0,
                waitingText = p?.optBoolean("wait_text", false) ?: false,
                task = p?.optString("task")?.ifEmpty { null },
            )
        }.toList()
    }.getOrDefault(emptyList())

    @Synchronized fun put(id: Long, pending: PendingOutput) = save(id, load(id).filterNot { it.key == pending.key } + pending)

    @Synchronized fun remove(id: Long, key: String) = save(id, load(id).filterNot { it.key == key })

    /** Removes [key] only while it is still the ask made at [asked]; a newer ask stays. */
    @Synchronized fun removeIfAsked(id: Long, key: String, asked: Long) =
        save(id, load(id).filterNot { it.key == key && it.asked == asked })

    /** Keeps the server's [task] for [key] (null: forgets it), only while it is still the ask made at [asked]. */
    @Synchronized fun setTask(id: Long, key: String, asked: Long, task: String?) =
        save(id, load(id).map { if (it.key == key && it.asked == asked) it.copy(task = task) else it })

    /** Marks [key] stopped with [error], only while it is still the ask made at [asked]. */
    @Synchronized fun failIfAsked(id: Long, key: String, asked: Long, error: String) =
        save(id, load(id).map { if (it.key == key && it.asked == asked) it.copy(error = error) else it })

    @Synchronized fun forget(id: Long) {
        file(id).delete()
    }

    /** The asks of file [from] are now asks of file [to] (the same text under a new id); an ask [to] already has stays. */
    @Synchronized fun move(from: Long, to: Long): List<PendingOutput> {
        val moved = load(from)
        val kept = load(to)
        save(to, kept + moved.filterNot { m -> kept.any { it.key == m.key } })
        forget(from)
        return moved
    }

    /** Recording ids with outputs still waiting (not stopped, and not waiting for their text). */
    @Synchronized fun waiting(): List<Pair<Long, String>> =
        ids().flatMap { id -> load(id).filter { it.error == null && !it.waitingText }.map { id to it.key } }

    /** Of [waiting], those not in [running] (`id/key`): the ones to try again when the user comes back to the app. */
    fun idle(running: Set<String>): List<Pair<Long, String>> = waiting().filter { (id, key) -> "$id/$key" !in running }

    /** File ids with asks waiting for their text. */
    @Synchronized fun waitingForText(): List<Long> = ids().filter { id -> WaitForText.waiting(load(id)).isNotEmpty() }

    private fun ids(): List<Long> =
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { it.nameWithoutExtension.toLongOrNull() }

    private fun save(id: Long, list: List<PendingOutput>) {
        if (list.isEmpty()) { file(id).delete(); return }
        dir.mkdirs()
        val o = JSONObject()
        list.forEach { p ->
            o.put(p.key, JSONObject().apply {
                p.error?.let { put("error", it) }
                put("asked", p.asked)
                if (p.notBefore > 0) put("not_before", p.notBefore)
                if (p.waitingText) put("wait_text", true)
                p.task?.let { put("task", it) }
            })
        }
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

    // A file is a recording (MediaStore id) or a source ([Sources], ids far above those); both have a text file.

    fun pending(id: Long): List<PendingOutput> = store.load(id)

    /** Being made right now (not only waiting for the internet). */
    fun isWorking(id: Long, key: String) = "$id/$key" in running

    /**
     * Asks for [request] on file [id] now, or, while its text has not arrived, keeps the ask until it does
     * ([textArrived]). The ask is saved, so it survives a closed page or a restart. Returns true when it started now.
     */
    fun requestOrWait(id: Long, request: OutputRequest): Boolean {
        if (!WaitForText.waits(hasText(id))) {
            request(id, request)
            return true
        }
        store.put(id, PendingOutput(request.key, asked = System.currentTimeMillis(), waitingText = true))
        Monitoring.event("output_requested", mapOf("kind" to request.kind.id, "target" to (request.target?.code ?: ""), "waiting" to true))
        notifyChanged()
        return false
    }

    /** The file's text is there (it just arrived, or after a restart): the asks waiting for it start now. */
    fun textArrived(id: Long) {
        if (!hasText(id)) return
        val waiting = WaitForText.waiting(store.load(id))
        if (waiting.isEmpty()) return
        waiting.forEach { p ->
            store.put(id, p.copy(waitingText = false))
            OutputWorker.enqueue(app, id, p.key, afterRunning = true)
        }
        notifyChanged()
    }

    private fun hasText(id: Long) = textUri(id) != null

    /**
     * Queues [request] for file [id]. [fresh] («از نو»): a new version, not the one the server already made. The job
     * runs after any run of the same output still going, so a new ask is never dropped.
     */
    fun request(id: Long, request: OutputRequest, fresh: Boolean = false) {
        val now = System.currentTimeMillis()
        store.put(id, PendingOutput(request.key, asked = now, notBefore = if (fresh) now else 0))
        OutputWorker.enqueue(app, id, request.key, afterRunning = true)
        Monitoring.event("output_requested", mapOf("kind" to request.kind.id, "target" to (request.target?.code ?: "")))
        notifyChanged()
    }

    /** Removes a stopped output from the page («بستن» on its row). */
    fun dismiss(id: Long, key: String) {
        store.remove(id, key)
        notifyChanged()
    }

    fun forget(id: Long) = store.forget(id)

    /**
     * File [from] became file [to] (an entry of the account downloaded to the phone): what was asked for it and is
     * not made yet is asked for the new file, so no ask is lost with the old id.
     */
    fun move(from: Long, to: Long) {
        val moved = store.move(from, to)
        if (moved.isEmpty()) return
        moved.filter { it.error == null && !it.waitingText }.forEach { OutputWorker.enqueue(app, to, it.key, afterRunning = true) }
        textArrived(to)
        notifyChanged()
    }

    /** The text file of file [id] (a recording's or a source's), or null when it has none (yet) or is gone. */
    fun textUri(id: Long): Uri? {
        if (RemoteDocs.isRemote(id)) return RemoteDocs.uri(app, id)
        library.get(id)?.let { return LibraryTranscriber.get(app).job(it).mdUri?.let(Uri::parse) }
        return Sources.get(app).get(id)?.mdUri?.let(Uri::parse)
    }

    private fun exists(id: Long) =
        if (RemoteDocs.isRemote(id)) RemoteDocs.uri(app, id) != null else library.get(id) != null || Sources.get(app).get(id) != null

    /** After a restart: queued outputs go back to the scheduler (asking twice is harmless). */
    fun resumeUnfinished() {
        store.waiting().forEach { (id, key) -> OutputWorker.enqueue(app, id, key) }
        store.waitingForText().forEach { textArrived(it) }
    }

    /**
     * The user is back in the app: an output whose connection was cut is tried now, not at its next turn (the server
     * keeps a finished one and hands it back, so it is not paid for twice). One being made is left alone.
     */
    fun appOpened() {
        store.idle(running).forEach { (id, key) -> OutputWorker.enqueue(app, id, key, now = true) }
    }

    /** One attempt at output [key] of recording [id]; called by [OutputWorker]. */
    fun work(id: Long, key: String, isStopped: () -> Boolean = { false }): LibraryTranscriber.Outcome {
        if (!exists(id)) { store.forget(id); return LibraryTranscriber.Outcome.STOPPED }
        val request = OutputRequest.fromKey(key) ?: run { store.remove(id, key); return LibraryTranscriber.Outcome.STOPPED }
        // Dismissed or already made meanwhile.
        val pending = store.load(id).firstOrNull { it.key == key && it.error == null } ?: return LibraryTranscriber.Outcome.STOPPED
        val tag = "$id/$key"
        running.add(tag)
        notifyChanged()
        return try {
            make(id, request, pending, isStopped)
        } catch (e: Exception) {
            Report.problem("output_failed", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to tag, "kind" to request.kind.id))
            stop(id, request, pending, tr("ساخته نشد. دوباره امتحان کنید.", "Not made. Try again."), "crash")
        } finally {
            running.remove(tag)
            notifyChanged()
        }
    }

    /** The scheduler tried many times without success. */
    fun giveUp(id: Long, key: String) {
        val request = OutputRequest.fromKey(key) ?: return
        val pending = store.load(id).firstOrNull { it.key == key && it.error == null } ?: return
        stop(id, request, pending, tr("ساخته نشد؛ اتصال را بررسی کنید و دوباره بزنید.", "Not made; check the connection and tap again."), "gave_up")
    }

    private fun make(id: Long, request: OutputRequest, pending: PendingOutput, isStopped: () -> Boolean): LibraryTranscriber.Outcome {
        val api = MirzaApi(Prefs(app))
        if (!api.auth.isSignedIn) return stop(id, request, pending, LibraryTranscriber.SIGN_IN_ERROR, "signed_out")
        val uri = textUri(id) ?: return stop(id, request, pending, tr("این فایل هنوز متن ندارد.", "This file has no text yet."), "no_text")
        val markdown = TextFiles.read(app, uri) ?: return stop(id, request, pending, tr("فایل متن پیدا نشد.", "The text file was not found."), "no_file")
        val text = TranscriptDoc.body(markdown)
        if (text.isBlank()) return stop(id, request, pending, tr("متن این فایل خالی است.", "This file's text is empty."), "empty")
        // Marks and notes exist only for recordings; a source has none.
        val notes = if (request.kind.usesNotes) ProcessNotes.format(reviews.load(id)) else null
        // Replaced by a newer run: that one asks, so the same thing is not asked (and paid) for twice.
        if (isStopped()) return LibraryTranscriber.Outcome.LATER
        val started = System.currentTimeMillis()
        val task = try {
            val first = pending.task?.let { api.meetingTask(it) }
                ?: api.startMeeting(text, request.kind.template, request.target?.server, notes, pending.notBefore.takeIf { it > 0 })
                    .also { store.setTask(id, request.key, pending.asked, it.uid) }
            MeetingWait.forEnd(first, isStopped) { api.meetingTask(it) }
        } catch (e: ApiException) {
            // The server no longer has that task: the next try asks for a new one.
            if (e.code == 404) store.setTask(id, request.key, pending.asked, null)
            return when (e.code) {
                401, 403 -> stop(id, request, pending, LibraryTranscriber.SIGN_IN_ERROR, e.code)
                402 -> stop(id, request, pending, tr("اعتبار کافی نیست", "Not enough credit"), e.code)
                // Busy, restarting, not updated yet, or the same request still running there: later. A run that
                // failed for good is 422 (below): it is not retried by itself, so it is never paid for twice.
                404, 408, 429, in 500..504 -> LibraryTranscriber.Outcome.LATER
                else -> stop(id, request, pending, tr("ساخته نشد", "Not made"), e.code)
            }
        } catch (e: IOException) {
            return LibraryTranscriber.Outcome.LATER
        }
        if (task.state == MeetingTask.State.RUNNING) return LibraryTranscriber.Outcome.LATER
        if (task.state == MeetingTask.State.FAILED) {
            store.setTask(id, request.key, pending.asked, null)
            if (task.lost) return LibraryTranscriber.Outcome.LATER
            val why = if (task.error == "insufficient_quota") tr("اعتبار کافی نیست", "Not enough credit") else tr("ساخته نشد", "Not made")
            return stop(id, request, pending, why, task.error ?: "failed")
        }
        val result = task.result.orEmpty()
        // Into the file as it is now: the user may have edited the text meanwhile.
        TextFiles.update(app, uri) { doc ->
            if (request.kind == OutputKind.SUMMARY) TranscriptDoc.withSummary(doc, result)
            else TranscriptDoc.withOutput(doc, request.key, request.label, result)
        }
        // A newer ask made while this one ran (say «از نو») stays and runs next.
        store.removeIfAsked(id, request.key, pending.asked)
        Monitoring.event("output_ready", mapOf(
            "kind" to request.kind.id, "target" to (request.target?.code ?: ""), "chars" to text.length,
            "notes" to (notes?.lines()?.size ?: 0), "ms" to (System.currentTimeMillis() - started),
        ))
        return LibraryTranscriber.Outcome.DONE
    }

    private fun stop(id: Long, request: OutputRequest, pending: PendingOutput, message: String, reason: Any): LibraryTranscriber.Outcome {
        store.failIfAsked(id, request.key, pending.asked, message)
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
