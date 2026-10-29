package app.getmirza.qalam

import android.content.Context
import android.net.Uri

/**
 * Reads what the Files page shows. Everything here blocks (disk, network), so call it from a
 * background thread. Two sources, loaded separately so the recordings appear at once and the
 * account's dictations follow when the network answers.
 */
class FilesLoader(context: Context, private val api: MirzaApi) {
    private val app = context.applicationContext
    private val library = RecordingLibrary(app)
    private val texts = LibraryTranscriber.get(app)

    /** Recordings on this phone, with the words of their text when it is ready (for search). */
    fun recordings(): List<FileEntry> = library.list().map { item ->
        val job = texts.job(item)
        val status = when {
            job.done -> FileStatus.READY
            texts.isRunning(item) -> FileStatus.WORKING
            job.error != null -> FileStatus.FAILED
            else -> FileStatus.NONE
        }
        FileEntry(
            kind = FileKind.RECORDING,
            title = FileMeta.title(item.name),
            // modifiedSec is when the recording ended; good enough for ordering and for "today".
            whenSec = item.modifiedSec,
            status = status,
            text = if (job.done) readTranscript(job.mdUri) else "",
            recording = item,
        )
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

    /** The spoken words of a saved transcript (without its title and "recorded at" lines); empty when it cannot be read. */
    private fun readTranscript(mdUri: String?): String {
        if (mdUri == null) return ""
        val markdown = runCatching {
            app.contentResolver.openInputStream(Uri.parse(mdUri))?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull() ?: return ""
        return TranscriptDoc.body(markdown)
    }
}
