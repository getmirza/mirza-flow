package app.getmirza.qalam

import android.content.Context
import android.net.Uri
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

    /** Why «دانلود همه» ended before the last entry. */
    enum class Stop {
        SIGNED_OUT,
        /** The account did not answer, [MAX_FAILURES_IN_A_ROW] entries in a row. */
        UNREACHABLE,
        /** The phone could not save the files, [MAX_FAILURES_IN_A_ROW] entries in a row. */
        NOT_SAVED,
    }

    /**
     * What «دانلود همه» came to: [done] of [total] entries are on the phone now, [failed] were tried and did not
     * work, and [stop] says why the run ended early (null: it went through all of them).
     */
    data class BulkResult(val done: Int, val total: Int, val failed: Int = 0, val stop: Stop? = null)

    const val MAX_FAILURES_IN_A_ROW = 3

    /**
     * «دانلود همه‌ی فایل‌های فقط روی سرور»: one after another. An entry whose text the account has not finished is
     * skipped without asking. One entry that fails is passed over, so it never keeps the ones after it from being
     * downloaded; only several failures in a row (the account is unreachable, or the phone cannot save) or a
     * signed-out account end the run. What is left is still «فقط روی سرور», so asking again goes on from there.
     */
    fun bulk(rows: List<SyncRow>, here: Set<String>, later: Set<String> = emptySet(), download: (SyncRow) -> DownloadResult): BulkResult {
        // [later]: the entries that failed in the run before come last, so they cannot end this run before the others had their turn.
        val targets = onlyInAccount(rows, here).sortedBy { it.uid in later }
        var done = 0
        var failed = 0
        var inARow = 0
        for (row in targets) {
            if (row.remoteState != SyncState.TEXT_READY) continue
            val result = download(row)
            when (result) {
                is DownloadResult.Done -> { done++; inARow = 0 }
                DownloadResult.NoText -> inARow = 0
                DownloadResult.SignedOut -> return BulkResult(done, targets.size, failed, Stop.SIGNED_OUT)
                DownloadResult.Unreachable, DownloadResult.Failed -> {
                    failed++
                    if (++inARow >= MAX_FAILURES_IN_A_ROW) {
                        return BulkResult(done, targets.size, failed, if (result == DownloadResult.Failed) Stop.NOT_SAVED else Stop.UNREACHABLE)
                    }
                }
            }
        }
        return BulkResult(done, targets.size, failed)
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
    /** The text file of a download that is not finished, by entry: a run that died half-way leaves no second file. */
    private val unfinished = app.getSharedPreferences("remote_downloads", Context.MODE_PRIVATE)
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
            is RemoteDownload.Plan.Already -> return already(uid, plan.key)
            is RemoteDownload.Plan.Fetch -> plan.serverId
        }
        val found = when (val outcome = LibraryText(app, api).read(serverId)) {
            is TextOutcome.Found -> outcome
            TextOutcome.SignedOut -> return DownloadResult.SignedOut
            TextOutcome.Unreachable -> return DownloadResult.Unreachable
            else -> return DownloadResult.NoText
        }
        val spoken = found.text.spoken
        val title = AppLibraryHost.shownTitle(app, row!!)
        val remoteId = RemoteDocs.id(uid)
        // Under the sync's lock: a run in progress holds its own copy of the row and would write the old one back.
        val (item, uri, kept) = synchronized(LibrarySync.LOCK) {
            val now = row(uid)
            when (val plan = RemoteDownload.plan(now, ::here)) {
                RemoteDownload.Plan.Gone -> return DownloadResult.NoText
                is RemoteDownload.Plan.Already -> return already(uid, plan.key)
                is RemoteDownload.Plan.Fetch -> Unit
            }
            // A run that died after writing its file and before the file was listed: that file goes, this run makes the one.
            unfinished.getString(uid, null)?.takeIf { left -> sources.all().none { it.mdUri == left } }
                ?.let { left -> runCatching { app.contentResolver.delete(Uri.parse(left), null, null) } }
            // Read as late as possible: an output that arrived while the text was fetched is in it.
            val kept = RemoteDocs.read(app, remoteId)
            val markdown = RemoteDownload.markdown(title, spoken, kept) ?: return DownloadResult.NoText
            val uri = runCatching { TextFiles.create(app, TranscriptDoc.safeName(title).ifBlank { tr("متن", "Text") }, markdown).first }.getOrElse {
                // Only what kind of failure: its message can hold the file's name.
                Report.problem("remote_download_failed", it::class.java.simpleName)
                return DownloadResult.Failed
            }
            unfinished.edit().putString(uid, uri.toString()).commit()
            val item = RemoteDownload.source(sources.newSourceId(), now!!, title, uri.toString())
            // The entry gets its file before the file is listed: the list never shows the two as separate files.
            if (!db.attachLocal(uid, "source:${item.id}", RemoteDownload.sentSignature(now, item))) {
                runCatching { app.contentResolver.delete(uri, null, null) }
                unfinished.edit().remove(uid).commit()
                return DownloadResult.NoText
            }
            sources.addDownloaded(item)
            unfinished.edit().remove(uid).commit()
            Triple(item, uri, kept)
        }
        // What was asked for the entry and is not made yet is asked for the file; then an output that landed in the
        // private copy meanwhile is brought over, and the private copy (it leaves at sign-out) goes.
        FileOutputs.get(app).move(remoteId, item.id)
        RemoteDocs.read(app, remoteId)?.takeIf { it != kept }?.let { latest ->
            runCatching { TextFiles.update(app, uri) { RemoteDownload.markdown(title, spoken, latest) ?: it } }
        }
        RemoteDocs.delete(app, remoteId)
        Monitoring.event("remote_downloaded", mapOf("kind" to row.kind, "chars" to spoken.length, "kept_outputs" to (kept != null), "from_copy" to found.fromCopy))
        DownloadResult.Done("source:${item.id}", fromCopy = found.fromCopy)
    }

    /** The entry already is the file [key]: asks left under the entry's old id (a run that died before moving them) go to the file. */
    private fun already(uid: String, key: String): DownloadResult {
        AppLibraryHost.localId(key)?.let { FileOutputs.get(app).move(RemoteDocs.id(uid), it) }
        return DownloadResult.Done(key)
    }

    /** The entries that could not be downloaded in the last «دانلود همه»: the next one tries them last. */
    @Volatile private var failedLast: Set<String> = emptySet()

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
            val failed = HashSet<String>()
            val result = try {
                val here = (RecordingLibrary(app).list().map { "media:${it.id}" } + sources.all().map { "source:${it.id}" }).toHashSet()
                RemoteDownload.bulk(db.syncRows(), here, later = failedLast) { row ->
                    // Whatever goes wrong for one entry (a full disk while saving) is that entry's failure, not the run's.
                    val one = runCatching { download(row.uid, api) }.getOrElse {
                        Report.problem("remote_download_failed", it::class.java.simpleName)
                        DownloadResult.Failed
                    }
                    if (one == DownloadResult.Failed || one == DownloadResult.Unreachable) failed += row.uid
                    one
                }
            } catch (e: Exception) {
                Report.problem("remote_download_failed", e::class.java.simpleName)
                RemoteDownload.BulkResult(0, 0, stop = RemoteDownload.Stop.NOT_SAVED)
            } finally {
                failedLast = failed
                allRunning = false
            }
            Monitoring.event("remote_download_all", mapOf("done" to result.done, "total" to result.total, "failed" to result.failed, "stop" to result.stop?.name))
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
