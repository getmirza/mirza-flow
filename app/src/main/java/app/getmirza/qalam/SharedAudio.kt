package app.getmirza.qalam

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns

/**
 * Audio shared to Mirza from another app (a Telegram voice message, a recorder's file). It is copied into the
 * recordings folder first, signed in or not, so it is never lost; then it is a file like any recording and its
 * text is made the same way. The automatic text for shared files comes with the pipeline (step 2).
 */
object SharedAudio {
    /** The files in a share intent (one or several). */
    @Suppress("DEPRECATION")
    fun uris(intent: Intent): List<Uri> {
        val tiramisu = Build.VERSION.SDK_INT >= 33
        return when (intent.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (tiramisu) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM),
            )
            Intent.ACTION_SEND_MULTIPLE -> (
                if (tiramisu) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                ).orEmpty()
            else -> emptyList()
        }
    }

    /** Copies each shared file into the library; returns what was kept and how many could not be read. Blocks: call off the main thread. */
    fun keep(context: Context, uris: List<Uri>): Pair<List<LibraryItem>, Int> {
        val library = RecordingLibrary(context)
        val kept = ArrayList<LibraryItem>()
        var failed = 0
        for (uri in uris) {
            val result = runCatching {
                val (name, size) = nameAndSize(context, uri)
                val mime = context.contentResolver.getType(uri)?.let { if (it == "audio/opus") RecordingLibrary.MIME else it }?.takeIf { it in RecordingLibrary.KNOWN_MIMES }
                    ?: mimeFromName(name)
                    ?: error("not an audio type we keep: ${context.contentResolver.getType(uri)}")
                library.import(name, mime, size) { context.contentResolver.openInputStream(uri) ?: error("cannot read the shared file") }
            }
            result.onSuccess {
                kept += it
                // Its text and its title come by itself, as for a recording (step 2).
                runCatching { LibraryTranscriber.get(context).auto(it) }
                    .onFailure { e -> Report.problem("share_text_not_started", e.message ?: e::class.java.simpleName, e) }
            }.onFailure {
                failed++
                Report.problem("share_import_failed", it.message ?: it::class.java.simpleName, it)
            }
        }
        Monitoring.event("share_in", mapOf("files" to uris.size, "kept" to kept.size))
        return kept to failed
    }

    private fun nameAndSize(context: Context, uri: Uri): Pair<String, Long> {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val name = c.getString(0)?.takeIf { it.isNotBlank() } ?: "ویس"
                val size = if (c.isNull(1)) -1L else c.getLong(1)
                if (size >= 0) return name to size
                return name to measure(context, uri)
            }
        }
        return "ویس" to measure(context, uri)
    }

    /** Some apps do not say the size; then it is counted by reading the file once. */
    private fun measure(context: Context, uri: Uri): Long =
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) { val n = input.read(buf); if (n < 0) break; total += n }
            total
        } ?: error("cannot read the shared file")

    private fun mimeFromName(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "ogg", "oga", "opus" -> RecordingLibrary.MIME
        "m4a", "mp4", "aac" -> RecordingLibrary.MIME_M4A
        "wav" -> RecordingLibrary.MIME_WAV
        "mp3" -> "audio/mpeg"
        else -> null
    }
}
