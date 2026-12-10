package app.getmirza.qalam

import android.content.Context
import java.io.File
import java.io.IOException

/** Where and how a new clip joins an existing recording. */
data class EditPlan(val targetId: Long, val atMs: Long, val overwrite: Boolean)

/**
 * Joins a freshly recorded clip into an existing recording. The original is never at risk: a copy is
 * kept (with a marker) until the rewritten file has been read back and checked, the clip file stays
 * until the join is verified, and [recover] puts the original back after a crash mid-rewrite.
 */
class RecordingEditor(context: Context, private val library: RecordingLibrary) {
    private val app = context.applicationContext
    private val backups = File(app.filesDir, "edit-backup").also { it.mkdirs() }

    fun apply(plan: EditPlan, clip: LibraryItem): LibraryItem {
        val target = library.get(plan.targetId) ?: throw IOException("the recording to edit no longer exists")
        // The live links of the first take no longer say where their words are in the file.
        LibraryTranscriber.get(app).forgetLiveLinks(target.id)
        val originalBytes = read(target)
        val original = OggOpusReader.parse(originalBytes) ?: throw IOException("the recording to edit is not readable")
        val clipStream = OggOpusReader.parse(read(clip)) ?: throw IOException("the new clip is not readable")
        val merged = OggOpusReader.serialize(original, OpusSplicer.splice(original, clipStream, plan.atMs, plan.overwrite))

        val backup = File(backups, "${target.id}.ogg")
        val marker = File(backups, "${target.id}.pending")
        backup.writeBytes(originalBytes)
        marker.writeText(System.currentTimeMillis().toString())
        library.openForRewrite(target).apply {
            try { out.write(merged) } finally { close() }
        }
        val check = OggOpusReader.parse(read(target))
        if (check == null || check.packets.size != OggOpusReader.parse(merged)!!.packets.size) {
            restore(target, backup)
            marker.delete(); backup.delete()
            throw IOException("the edited file did not verify; the original was put back")
        }
        marker.delete(); backup.delete()
        runCatching { library.delete(clip) }
        return library.get(target.id) ?: target
    }

    /** Call at startup: a marker left behind means a rewrite was cut short, so the original goes back. */
    fun recover() {
        backups.listFiles { f -> f.extension == "pending" }.orEmpty().forEach { marker ->
            val id = marker.nameWithoutExtension.toLongOrNull()
            val backup = File(backups, "${marker.nameWithoutExtension}.ogg")
            val target = id?.let { library.get(it) }
            if (target != null && backup.length() > 0) runCatching { restore(target, backup) }
            marker.delete(); backup.delete()
        }
    }

    private fun restore(target: LibraryItem, backup: File) {
        library.openForRewrite(target).apply {
            try { out.write(backup.readBytes()) } finally { close() }
        }
    }

    private fun read(item: LibraryItem): ByteArray =
        app.contentResolver.openInputStream(item.uri)?.use { it.readBytes() } ?: throw IOException("could not read ${item.name}")
}
