package app.getmirza.qalam

import android.content.Context
import app.getmirza.library.DownloadResult
import app.getmirza.library.LibraryText
import app.getmirza.library.TextOutcome
import java.util.concurrent.Executors

/**
 * «دانلود روی گوشی», the parts that are plain rules (nothing here touches Android or the network, so the unit tests
 * cover them). The account hands back a file's text and its entry (title, kind, time); it has no way to hand back the
 * original audio, picture or PDF. So what comes to the phone is the text and the title, as a text file like any other
 * in `Documents/میرزا قلم`; the original stays in the account, and nothing in the account is changed or deleted.
 */
object RemoteDownload {
    /** What to do for one entry. */
    sealed interface Plan {
        /** The entry left the library, or the user removed it here: there is nothing to download. */
        object Gone : Plan
        /** It already is a file of this phone, with this key: nothing is fetched or written again. */
        data class Already(val key: String) : Plan
        data class Fetch(val serverId: String) : Plan
    }

    /** [here]: whether the file with that key exists on this phone now. */
    fun plan(row: SyncRow?, here: (String) -> Boolean): Plan = when {
        row == null || row.tombstone || row.remoteDeleted -> Plan.Gone
        row.localKey != null && here(row.localKey) -> Plan.Already(row.localKey)
        row.serverId == null -> Plan.Gone
        else -> Plan.Fetch(row.serverId)
    }

    /** The entries that are only in the account: what the lists show as «فقط روی سرور». [here]: the keys of the files on this phone. */
    fun onlyInAccount(rows: List<SyncRow>, here: Set<String>): List<SyncRow> =
        rows.filter { !it.tombstone && it.serverId != null && !it.remoteDeleted && (it.localKey == null || it.localKey !in here) }

    /** A first line that is a quote would read as part of the file's header; an invisible mark keeps it text. */
    fun body(spoken: String): String = spoken.trim().let { if (it.startsWith(">")) "‏$it" else it }

    /** A text file for a text that came from the account. */
    fun fresh(title: String, body: String) = "# $title\n\n> ${tr("از حساب میرزا", "From your Mirza account")}\n\n$body\n"

    /**
     * The downloaded file. [kept] is the copy the app made while the entry was only in the account ([RemoteDocs]):
     * its summary and outputs stay, under the text as the account has it now. Null when there is no text to save.
     */
    fun markdown(title: String, spoken: String, kept: String?): String? {
        val body = body(spoken)
        if (body.isBlank()) return null
        return if (kept == null) fresh(title, body) else TranscriptDoc.withBody(TranscriptDoc.withTitle(kept, title), body)
    }

    /** The downloaded file's record: a text that is ready at once. It remembers what the account calls it ([SourceItem.accountKind]). */
    fun source(id: Long, row: SyncRow, title: String, mdUri: String) =
        SourceItem(id, SourceKind.TEXT, title, row.createdMs / 1000, mdUri = mdUri, accountKind = row.kind)

    /**
     * What was last sent for [row], once [item] is its file here: exactly what the account already has. So the
     * download itself sends nothing; only a later change on the phone (a new name) is sent, like for any file.
     */
    fun sentSignature(row: SyncRow, item: SourceItem): String = Payload.of(SyncRules.local(item), row.remoteState).signature

    /** What «دانلود همه» came to: [done] of [total] entries are on the phone; [stopped]: the account stopped answering. */
    data class BulkResult(val done: Int, val total: Int, val stopped: Boolean)

    /**
     * «دانلود همه‌ی فایل‌های فقط روی سرور»: one after another. An entry whose text the account has not finished is
     * skipped without asking. The first one the account cannot be reached for ends the run (the rest would fail the
     * same way); what is left is still «فقط روی سرور», so asking again goes on from there.
     */
    fun bulk(rows: List<SyncRow>, here: Set<String>, download: (SyncRow) -> DownloadResult): BulkResult {
        val targets = onlyInAccount(rows, here)
        var done = 0
        for (row in targets) {
            if (row.remoteState != SyncState.TEXT_READY) continue
            when (download(row)) {
                is DownloadResult.Done -> done++
                DownloadResult.NoText -> Unit
                DownloadResult.SignedOut, DownloadResult.Failed -> return BulkResult(done, targets.size, stopped = true)
            }
        }
        return BulkResult(done, targets.size, stopped = false)
    }
}

/**
 * Does the download ([RemoteDownload] has the rules). Blocking calls: off the main thread. One download at a time in
 * the app, so two taps, or a tap during «دانلود همه», never make two files for one entry.
 */
class RemoteDownloads private constructor(context: Context) {
    private val app = context.applicationContext
    private val db get() = LibraryDb.get(app)
    private val sources get() = Sources.get(app)
    private val lock = Any()
    private val all = Executors.newSingleThreadExecutor()

    /** True while «دانلود همه» runs. */
    @Volatile var allRunning = false
        private set

    private fun here(key: String): Boolean {
        val id = AppLibraryHost.localId(key) ?: return false
        return if (key.startsWith("source:")) sources.get(id) != null else RecordingLibrary(app).get(id) != null
    }

    private fun row(uid: String) = db.syncRows().firstOrNull { it.uid == uid }

    /** Saves the text and the title of the entry [uid] as a file of this phone. See [DownloadResult]. */
    fun download(uid: String, api: MirzaApi): DownloadResult = synchronized(lock) {
        val row = row(uid)
        val serverId = when (val plan = RemoteDownload.plan(row, ::here)) {
            RemoteDownload.Plan.Gone -> return DownloadResult.NoText
            is RemoteDownload.Plan.Already -> return DownloadResult.Done(plan.key)
            is RemoteDownload.Plan.Fetch -> plan.serverId
        }
        val spoken = when (val outcome = LibraryText(app, api).read(serverId)) {
            is TextOutcome.Found -> outcome.text.spoken
            TextOutcome.SignedOut -> return DownloadResult.SignedOut
            TextOutcome.Unreachable -> return DownloadResult.Failed
            else -> return DownloadResult.NoText
        }
        val title = AppLibraryHost.remoteTitle(row!!, Prefs(app).usesJalali())
        val remoteId = RemoteDocs.id(uid)
        val kept = RemoteDocs.read(app, remoteId)
        val markdown = RemoteDownload.markdown(title, spoken, kept) ?: return DownloadResult.NoText
        // Under the sync's lock: a run in progress holds its own copy of the row and would write the old one back.
        val key = synchronized(LibrarySync.LOCK) {
            val now = row(uid)
            when (val plan = RemoteDownload.plan(now, ::here)) {
                RemoteDownload.Plan.Gone -> return DownloadResult.NoText
                is RemoteDownload.Plan.Already -> return DownloadResult.Done(plan.key)
                is RemoteDownload.Plan.Fetch -> Unit
            }
            val uri = runCatching { TextFiles.create(app, TranscriptDoc.safeName(title).ifBlank { tr("متن", "Text") }, markdown).first }.getOrElse {
                Report.problem("remote_download_failed", it.message ?: it::class.java.simpleName, it)
                return DownloadResult.Failed
            }
            val item = RemoteDownload.source(sources.newSourceId(), now!!, title, uri.toString())
            // The entry gets its file before the file is listed: the list never shows the two as separate files.
            if (!db.attachLocal(uid, "source:${item.id}", RemoteDownload.sentSignature(now, item))) {
                runCatching { app.contentResolver.delete(uri, null, null) }
                return DownloadResult.NoText
            }
            sources.addDownloaded(item)
            "source:${item.id}"
        }
        // The text file is the user's now; the private copy (it leaves at sign-out) and asks tied to it are not needed.
        FileOutputs.get(app).forget(remoteId)
        RemoteDocs.delete(app, remoteId)
        Monitoring.event("remote_downloaded", mapOf("kind" to row.kind, "chars" to spoken.length, "kept_outputs" to (kept != null)))
        DownloadResult.Done(key)
    }

    /**
     * «دانلود همه»: in the background, one after another ([RemoteDownload.bulk]). It goes on when the page closes;
     * if the app is closed, what is left is still «فقط روی سرور» and asking again goes on. False when one is running.
     */
    fun downloadAll(api: MirzaApi, done: (RemoteDownload.BulkResult) -> Unit): Boolean {
        synchronized(this) {
            if (allRunning) return false
            allRunning = true
        }
        all.execute {
            val result = try {
                val here = (RecordingLibrary(app).list().map { "media:${it.id}" } + sources.all().map { "source:${it.id}" }).toHashSet()
                RemoteDownload.bulk(db.syncRows(), here) { download(it.uid, api) }
            } catch (e: Exception) {
                Report.problem("remote_download_failed", e.message ?: e::class.java.simpleName, e)
                RemoteDownload.BulkResult(0, 0, stopped = true)
            } finally {
                allRunning = false
            }
            Monitoring.event("remote_download_all", mapOf("done" to result.done, "total" to result.total, "stopped" to result.stopped))
            done(result)
        }
        return true
    }

    companion object {
        @Volatile private var instance: RemoteDownloads? = null

        fun get(context: Context): RemoteDownloads =
            instance ?: synchronized(this) { instance ?: RemoteDownloads(context).also { instance = it } }
    }
}
