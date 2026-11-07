package app.getmirza.qalam

import java.io.File

/**
 * Dictation audio on disk from the first frame, one raw PCM file per dictation. A file is deleted
 * only once the text has been delivered, so a killed app, a hidden keyboard or a failed upload
 * leaves the audio behind for [DictationRecovery] to transcribe on the next start.
 */
class DictationSpoolStore(private val dir: File) {
    fun open(operationId: String): FileSpool {
        dir.mkdirs()
        return FileSpool(fileFor(operationId))
    }

    fun delete(operationId: String) {
        fileFor(operationId).delete()
    }

    /** Files old enough that no live dictation can still be writing to them. */
    fun orphans(now: Long = System.currentTimeMillis(), minAgeMs: Long = MIN_ORPHAN_AGE_MS): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(EXT) && now - f.lastModified() >= minAgeMs }
            ?.sortedBy { it.lastModified() }
            .orEmpty()

    private fun fileFor(operationId: String) = File(dir, operationId.filter { it.isLetterOrDigit() || it == '-' } + EXT)

    companion object {
        const val EXT = ".pcm"
        const val MIN_ORPHAN_AGE_MS = 2 * 60_000L

        /** Under half a second of 16 kHz mono s16le: nothing worth transcribing. */
        const val MIN_USEFUL_BYTES = 16_000L

        /** Audio nobody came back for is dropped after this long. */
        const val MAX_AGE_MS = 7 * 24 * 3600_000L
    }
}
