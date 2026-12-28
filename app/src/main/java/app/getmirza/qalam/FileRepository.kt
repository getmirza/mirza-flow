package app.getmirza.qalam

import android.content.Context
import android.net.Uri

/**
 * The one place the file lists come from (Home, Files, the keyboard page): recordings on this phone and
 * dictations in the account, as [FileEntry] rows. Everything here blocks (disk, network), so call it from
 * a background thread. The two sources load separately, so the recordings appear at once and the
 * account's dictations follow when the network answers.
 */
class FileRepository(context: Context, private val api: MirzaApi) {
    private val app = context.applicationContext
    private val library = RecordingLibrary(app)
    private val texts = LibraryTranscriber.get(app)
    private val durations = app.getSharedPreferences("file_durations", Context.MODE_PRIVATE)

    /** Recordings on this phone, with the words of their text when it is ready (for search). */
    fun recordings(jalali: Boolean, withText: Boolean = true): List<FileEntry> {
        // The recording being made is not a file yet: it shows on Home's recording card, not in the lists.
        val recordingNow = RecorderHub.state.takeIf { it.phase != RecorderHub.Phase.IDLE }?.item?.id
        val reader = RecordingTexts.get(app)
        val rows = syncRowsByKey()
        return library.list().filter { it.id != recordingNow }.map { item ->
            val job = texts.job(item)
            val read = if (withText && job.done) reader.read(item) else RecordingTexts.Result.None
            val running = texts.isRunning(item)
            // Without reading the text, the job's own record says whether there is one.
            val status = if (withText) FileStates.recording(read, running, job.error) else FileStates.recordingForAccount(job.done, running, job.error?.takeUnless { FileStates.isSignInError(it) })
            FileEntry(
                kind = FileKind.RECORDING,
                title = FileMeta.title(item.name, jalali, madeSec = item.createdSec),
                // When it was made, not when it last changed: a rename or a new text must not move it to "today".
                whenSec = FileMeta.madeSec(item.name, item.createdSec),
                status = status,
                durationMs = durationOf(item),
                percent = texts.uploadPercent(item),
                sync = SyncRules.display(rows["media:${item.id}"], status, texts.uploadPercent(item) != null, fileHere = true),
                libraryId = rows["media:${item.id}"]?.libraryId,
                text = (read as? RecordingTexts.Result.Found)?.markdown?.let { TranscriptDoc.body(it) }.orEmpty(),
                recording = item,
            )
        }
    }

    /** Links and files the user added, with the words of their text when it is ready (for search). */
    fun sources(withText: Boolean = true): List<FileEntry> {
        val sources = Sources.get(app)
        val rows = syncRowsByKey()
        return sources.all().map { item ->
            val status = FileStates.source(item)
            FileEntry(
                // A file downloaded from the account stays what it was in the list (a meeting stays a meeting).
                kind = item.accountKind?.let(SyncRules::listKind) ?: if (item.kind == SourceKind.LINK) FileKind.LINK else FileKind.DOCUMENT,
                title = item.title,
                whenSec = item.createdSec,
                status = status,
                durationMs = rows["source:${item.id}"]?.durationMs?.takeIf { item.accountKind != null } ?: 0,
                text = if (withText && item.done) readTranscript(item.mdUri) else "",
                source = item,
                sync = SyncRules.display(rows["source:${item.id}"], status, uploading = false, fileHere = true),
                libraryId = rows["source:${item.id}"]?.libraryId,
            )
        }
    }

    /** The sync record of each file on this phone, by the file's key (`media:<id>`, `source:<id>`). */
    private fun syncRowsByKey(): Map<String, SyncRow> =
        runCatching { LibraryDb.get(app).syncRows().filter { it.localKey != null }.associateBy { it.localKey!! } }.getOrDefault(emptyMap())

    /**
     * Entries the account has that are not on this phone: after a reinstall or on a new phone, and what the bot made.
     * Only a pointer to the account's copy; nothing is downloaded until one is opened. Removing one here takes it out of
     * the library (no file is deleted anywhere).
     */
    fun remoteOnly(): List<FileEntry> {
        val jalali = Prefs(app).usesJalali()
        val rows = RemoteDownload.onlyInAccount(LibraryDb.get(app).syncRows(), keysHere(app))
        // Without the index the files are still listed, only under their old names.
        val kept = runCatching { TextIndex.get(app).kept() }.getOrDefault(emptyMap())
        unread = TextIndexRules.missing(rows, kept).size
        return rows.map { row ->
                FileEntry(
                    kind = SyncRules.listKind(row.kind),
                    title = TextIndexRules.title(row, kept[row.serverId]?.opening, jalali),
                    // The name it came with still finds it, when the list shows how its text begins instead.
                    text = row.title,
                    whenSec = row.createdMs / 1000,
                    status = when (row.remoteState) {
                        SyncState.TEXT_READY -> FileStatus.READY
                        SyncState.FAILED -> FileStatus.FAILED
                        SyncState.TEXT_PENDING, SyncState.UPLOADING -> FileStatus.WORKING
                        else -> FileStatus.NONE
                    },
                    durationMs = row.durationMs ?: 0,
                    remote = row,
                    sync = SyncState.SERVER_ONLY,
                    libraryId = row.libraryId,
                )
            }
    }

    /** How many of [remoteOnly] have a text the search does not know yet ([TextIndexWorker] is still on its way). */
    @Volatile var unread = 0
        private set

    /** Dictations from the account. Empty when signed out or offline: the page then just shows less. */
    fun dictations(): List<FileEntry> {
        if (!api.auth.isSignedIn) return emptyList()
        val items = runCatching { api.fetchHistory() }.getOrDefault(emptyList())
        return items.filter { it.type == "dictation" }.map { item ->
            FileEntry(
                kind = FileKind.DICTATION,
                title = FileEntries.dictationTitle(item.text),
                whenSec = FileEntries.secondsFromIso(item.createdAt),
                text = item.text,
                dictation = item,
            )
        }
    }

    /** Reading a duration opens the file, so it is remembered per file and size (an edited file is measured again). */
    private fun durationOf(item: LibraryItem): Long {
        val key = "${item.id}:${item.sizeBytes}"
        val known = durations.getLong(key, -1)
        if (known >= 0) return known
        val ms = library.durationMs(item)
        durations.edit().putLong(key, ms).apply()
        return ms
    }

    /** The spoken words of a saved transcript (without its title and "recorded at" lines); empty when it cannot be read. */
    private fun readTranscript(mdUri: String?): String {
        if (mdUri == null) return ""
        val markdown = TextFiles.read(app, Uri.parse(mdUri)) ?: return ""
        return TranscriptDoc.body(markdown)
    }

    companion object {
        /** The key of every file on this phone, as the sync record names it (`media:<id>`, `source:<id>`). */
        fun keysHere(app: Context): Set<String> =
            (RecordingLibrary(app).list().map { "media:${it.id}" } + Sources.get(app).all().map { "source:${it.id}" }).toHashSet()
    }
}
