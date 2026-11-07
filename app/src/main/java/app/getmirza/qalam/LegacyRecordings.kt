package app.getmirza.qalam

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.io.SequenceInputStream
import java.text.SimpleDateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale

/**
 * Moves the recordings of the old meeting recorder (versions before 0.9.35) into the recordings folder,
 * once, so they appear in Files like every other recording. The old recorder kept each one in an app-private
 * folder, `files/recordings/<id>/`: `audio.m4a` when it was compressed, otherwise raw `seg-*.pcm` pieces,
 * and `meta.json` with the date and, often, the text.
 *
 * Nothing is lost: a folder is removed only after its audio was copied and the copy's size checked.
 * A folder that cannot be moved stays where it is and is tried again on the next start.
 */
object LegacyRecordings {
    fun moveInBackground(context: Context) {
        val app = context.applicationContext
        // The recordings folder needs Android 10 (MediaStore folders); older phones keep the files where they are.
        if (Prefs(app).legacyRecordingsMoved || !Recorder.isSupported) return
        Thread({ runCatching { move(app) }.onFailure { Report.problem("legacy_move_failed", it.message ?: it::class.java.simpleName, it) } }, "mirza-legacy-move").start()
    }

    private fun move(context: Context) {
        val root = File(context.filesDir, "recordings")
        val folders = root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }
        val library = RecordingLibrary(context)
        var left = 0
        for (dir in folders) {
            val moved = runCatching { moveOne(context, library, dir) }
                .onFailure { Report.problem("legacy_move_one_failed", it.message ?: it::class.java.simpleName, it) }
                .getOrDefault(false)
            if (moved) dir.deleteRecursively() else left++
        }
        AppLog.d("legacy", "old recordings: ${folders.size} found, ${folders.size - left} moved")
        if (left == 0) {
            root.delete()
            Prefs(context).legacyRecordingsMoved = true
        }
    }

    /** True when the folder's audio is safely in the library (or it had no audio at all). */
    private fun moveOne(context: Context, library: RecordingLibrary, dir: File): Boolean {
        val meta = runCatching { JSONObject(File(dir, "meta.json").readText()) }.getOrNull()
        val createdAt = meta?.optLong("created_at")?.takeIf { it > 0 } ?: dir.lastModified()
        val transcript = meta?.optString("transcript").orEmpty()
        val base = "ضبط " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date(createdAt))

        val m4a = File(dir, "audio.m4a")
        val pcm = dir.listFiles { f -> f.name.startsWith("seg-") && f.name.endsWith(".pcm") }.orEmpty().sortedBy { it.name }
        val item = when {
            m4a.length() > 0 -> library.import("$base.m4a", RecordingLibrary.MIME_M4A, m4a.length()) { m4a.inputStream() }
            pcm.sumOf { it.length() } > 0 -> {
                val pcmBytes = pcm.sumOf { it.length() }
                val header = wavHeader(pcmBytes)
                library.import("$base.wav", RecordingLibrary.MIME_WAV, header.size + pcmBytes) {
                    val parts = listOf(header.inputStream()) + pcm.map { it.inputStream() }
                    SequenceInputStream(Collections.enumeration(parts))
                }
            }
            else -> return true // nothing to keep
        }
        if (transcript.isNotBlank()) runCatching { LibraryTranscriber.get(context).adopt(item, transcript) }
        return true
    }
}
