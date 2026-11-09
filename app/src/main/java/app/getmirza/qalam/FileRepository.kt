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
    fun recordings(jalali: Boolean): List<FileEntry> {
        // The recording being made is not a file yet: it shows on Home's recording card, not in the lists.
        val recordingNow = RecorderHub.state.takeIf { it.phase != RecorderHub.Phase.IDLE }?.item?.id
        val reader = RecordingTexts.get(app)
        val rows = syncRowsByKey()
        return library.list().filter { it.id != recordingNow }.map { item ->
            val job = texts.job(item)
            val read = if (job.done) reader.read(item) else RecordingTexts.Result.None
            val status = when {
                read is RecordingTexts.Result.Found -> FileStatus.READY
                // Made once, unreadable now: «دوباره» in the row brings it back, like a text that failed.
                read == RecordingTexts.Result.Lost -> FileStatus.FAILED
                texts.isRunning(item) -> FileStatus.WORKING
                job.error != null -> FileStatus.FAILED
                else -> FileStatus.NONE
            }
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
    fun sources(): List<FileEntry> {
        val sources = Sources.get(app)
        val rows = syncRowsByKey()
        return sources.all().map { item ->
            val status = when {
                item.done -> FileStatus.READY
                item.error != null -> FileStatus.FAILED
                else -> FileStatus.WORKING
            }
            FileEntry(
                kind = if (item.kind == SourceKind.LINK) FileKind.LINK else FileKind.DOCUMENT,
                title = item.title,
                whenSec = item.createdSec,
                status = status,
                text = if (item.done) readTranscript(item.mdUri) else "",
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
        val here = (library.list().map { "media:${it.id}" } + Sources.get(app).all().map { "source:${it.id}" }).toHashSet()
        return LibraryDb.get(app).syncRows()
            .filter { !it.tombstone && it.serverId != null && !it.remoteDeleted && (it.localKey == null || it.localKey !in here) }
            .map { row ->
                FileEntry(
                    kind = SyncRules.listKind(row.kind),
                    title = if (row.kind == "recording" || row.kind == "voice") FileMeta.title(row.title, jalali, madeSec = row.createdMs / 1000) else row.title.ifBlank { tr("بدون عنوان", "Untitled") },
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
}
