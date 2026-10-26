package app.getmirza.qalam

import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Meeting recordings kept on the phone: the source of truth for audio.
 *
 * Each recording is a folder under `filesDir/recordings/<id>/` (app-private, not cache, so Android
 * never clears it on its own): raw PCM segments `seg-001.pcm…` as they are recorded, `audio.m4a`
 * once compressed, and `meta.json`. Nothing here is deleted unless the user deletes the recording.
 * Pure Kotlin + org.json, so it is unit-tested on the JVM.
 */
class RecordingStore(private val root: File) {
    fun create(now: Long = System.currentTimeMillis()): Recording {
        root.mkdirs()
        val base = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(now))
        var id = base
        var n = 2
        while (File(root, id).exists()) id = "$base-${n++}"
        val rec = Recording(File(root, id))
        rec.dir.mkdirs()
        rec.save(RecordingMeta(id = id, createdAt = now))
        return rec
    }

    /** Newest first; folders without readable metadata are still listed, so no audio is hidden. */
    fun list(): List<Recording> =
        root.listFiles { f -> f.isDirectory }.orEmpty().map { Recording(it) }.sortedByDescending { it.dir.name }

    fun get(id: String): Recording? = File(root, id).takeIf { it.isDirectory }?.let { Recording(it) }

    /**
     * After a crash or a kill mid-recording a folder is left in RECORDING: mark it SAVED so it is
     * transcribed like any finished recording. Returns the recordings that were recovered.
     */
    fun recoverInterrupted(activeId: String?): List<Recording> = list().filter { rec ->
        val m = rec.meta
        if (m.state == RecordingState.RECORDING && m.id != activeId && rec.pcmBytes() > 0) {
            rec.save(m.copy(state = RecordingState.SAVED, durationMs = maxOf(m.durationMs, rec.pcmDurationMs())))
            true
        } else {
            false
        }
    }
}

enum class RecordingState { RECORDING, SAVED, UPLOADING, TRANSCRIBING, DONE, FAILED }

data class RecordingMeta(
    val id: String,
    val createdAt: Long,
    val durationMs: Long = 0,
    val state: RecordingState = RecordingState.RECORDING,
    /** Live text while recording, replaced by the full batch transcript when that is done. */
    val transcript: String = "",
    /** False once any live segment lost its socket or came back with an error. */
    val liveComplete: Boolean = true,
    val mediaUrl: String? = null,
    val taskUid: String? = null,
    val error: String? = null,
    val attempts: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("created_at", createdAt)
        put("duration_ms", durationMs)
        put("state", state.name)
        put("transcript", transcript)
        put("live_complete", liveComplete)
        mediaUrl?.let { put("media_url", it) }
        taskUid?.let { put("task_uid", it) }
        error?.let { put("error", it) }
        put("attempts", attempts)
    }

    companion object {
        fun fromJson(o: JSONObject, fallbackId: String): RecordingMeta = RecordingMeta(
            id = o.optString("id").ifEmpty { fallbackId },
            createdAt = o.optLong("created_at"),
            durationMs = o.optLong("duration_ms"),
            state = runCatching { RecordingState.valueOf(o.optString("state")) }.getOrDefault(RecordingState.SAVED),
            transcript = o.optString("transcript"),
            liveComplete = o.optBoolean("live_complete", true),
            mediaUrl = o.optString("media_url").ifEmpty { null },
            taskUid = o.optString("task_uid").ifEmpty { null },
            error = o.optString("error").ifEmpty { null },
            attempts = o.optInt("attempts"),
        )
    }
}

class Recording(val dir: File) {
    val id: String get() = dir.name
    private val metaFile get() = File(dir, "meta.json")
    val audioFile: File get() = File(dir, "audio.m4a")

    val meta: RecordingMeta
        @Synchronized get() = runCatching { RecordingMeta.fromJson(JSONObject(metaFile.readText()), id) }
            .getOrElse { RecordingMeta(id = id, createdAt = dir.lastModified(), state = RecordingState.SAVED) }

    /** Atomic: write a temp file, then rename over the old one. */
    @Synchronized
    fun save(meta: RecordingMeta) {
        val tmp = File(dir, "meta.json.tmp")
        tmp.writeText(meta.toJson().toString())
        if (!tmp.renameTo(metaFile)) {
            metaFile.delete()
            tmp.renameTo(metaFile)
        }
    }

    @Synchronized
    fun update(change: (RecordingMeta) -> RecordingMeta): RecordingMeta = change(meta).also { save(it) }

    fun segments(): List<File> =
        dir.listFiles { f -> f.name.startsWith("seg-") && f.name.endsWith(".pcm") }.orEmpty().sortedBy { it.name }

    fun newSegmentFile(): File = File(dir, "seg-%03d.pcm".format(segments().size + 1))

    fun pcmBytes(): Long = segments().sumOf { it.length() }

    fun pcmDurationMs(): Long = pcmBytes() * 1000 / BYTES_PER_SECOND

    /** Raw segments are only dropped once a verified compressed copy exists. */
    fun dropPcmIfCompressed(minBytes: Long = 1024) {
        if (audioFile.length() >= minBytes) segments().forEach { it.delete() }
    }

    fun hasAudio(): Boolean = audioFile.length() > 0 || pcmBytes() > 0

    fun delete() = dir.deleteRecursively()

    companion object {
        const val BYTES_PER_SECOND = MicRecorder.SAMPLE_RATE * 2L // 16 kHz mono PCM16
    }
}

/** What to do next for a finished recording; pure, so the order is unit-tested. */
enum class RecordingStep { COMPRESS, UPLOAD, CREATE_TASK, POLL, NONE }

fun nextRecordingStep(meta: RecordingMeta, hasCompressed: Boolean, hasPcm: Boolean): RecordingStep = when {
    meta.state == RecordingState.RECORDING -> RecordingStep.NONE
    // Already transcribed (live): only shrink the raw audio to save space.
    meta.state == RecordingState.DONE -> if (hasPcm && !hasCompressed) RecordingStep.COMPRESS else RecordingStep.NONE
    meta.taskUid != null -> RecordingStep.POLL
    meta.mediaUrl != null -> RecordingStep.CREATE_TASK
    hasCompressed -> RecordingStep.UPLOAD
    hasPcm -> RecordingStep.COMPRESS
    else -> RecordingStep.NONE
}

/** "۳۴ کیلوبایت" / "۱۲٫۵ مگابایت", Persian digits. */
fun formatFileSize(bytes: Long): String {
    val latin = if (bytes < 1_000_000) "${maxOf(1L, bytes / 1_000)} کیلوبایت"
    else "%.1f مگابایت".format(java.util.Locale.US, bytes / 1_000_000.0).replace('.', '٫')
    return latin.map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")
}
