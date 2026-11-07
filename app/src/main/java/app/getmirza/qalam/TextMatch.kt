package app.getmirza.qalam

import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

/**
 * Finds, among the texts the account already has on the server, the one made from a recording on this phone. Used
 * after a reinstall: the recordings are still on the phone but the app forgot which text was whose.
 *
 * Pure, so the unit tests cover it. A match is accepted only when it is certain:
 *  1. the file name the recording was uploaded under (the server keeps it at the end of the audio address), either
 *     its name now or the name the recorder gave it when it was made (a title may have replaced it since); or
 *  2. failing that, and only when [find] is told `byLength`, the only server text whose audio is as long as the recording (within a second) and that was made
 *     after the recording. Two candidates means no match: a wrong text is worse than none.
 */
object TextMatch {
    data class Recording(val name: String, val durationMs: Long, val createdSec: Long)

    data class ServerText(val uid: String, val audioUrl: String?, val durationSeconds: Float?, val createdAt: String, val text: String)

    private const val DURATION_SLACK_S = 1.0
    private const val MAX_DELAY_S = 30L * 24 * 3600

    /** [taken]: server texts already given to another recording. */
    fun find(
        recording: Recording,
        texts: List<ServerText>,
        taken: Set<String> = emptySet(),
        zone: TimeZone = TimeZone.getDefault(),
        byLength: Boolean = true,
    ): ServerText? {
        val free = texts.filter { it.uid !in taken && it.text.isNotBlank() }
        val names = uploadNames(recording, zone)
        free.firstOrNull { fileName(it.audioUrl) in names }?.let { return it }
        if (!byLength || recording.durationMs <= 0) return null
        val bySize = free.filter { t ->
            val d = t.durationSeconds ?: return@filter false
            val at = seconds(t.createdAt) ?: return@filter false
            abs(d - recording.durationMs / 1000.0) <= DURATION_SLACK_S && at >= recording.createdSec - 60 && at - recording.createdSec <= MAX_DELAY_S
        }
        return bySize.singleOrNull()
    }

    /** The names this recording could have been uploaded under, as the upload writes them (spaces become `_`). */
    fun uploadNames(recording: Recording, zone: TimeZone = TimeZone.getDefault()): Set<String> {
        val out = linkedSetOf(MediaNames.uploadName(recording.name))
        if (recording.createdSec > 0) {
            val format = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).apply { timeZone = zone }
            val ext = recording.name.substringAfterLast('.', "ogg")
            // The recorder names a file when it starts; Android may date it a moment later.
            for (back in listOf(0L, 60L)) {
                val stamp = format.format(Date((recording.createdSec - back) * 1000))
                out += MediaNames.uploadName("ضبط $stamp.$ext")
            }
        }
        return out
    }

    /** The last part of an address, decoded: `…/f/<id>/ضبط_2026-11-04_16.52.ogg` → `ضبط_2026-11-04_16.52.ogg`. */
    fun fileName(url: String?): String? {
        val last = url?.substringBefore('?')?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: return null
        return runCatching { URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last)
    }

    /** The server writes times in UTC, sometimes without the zone. */
    fun seconds(iso: String): Long? {
        if (iso.isBlank()) return null
        runCatching { return Instant.parse(iso).epochSecond }
        return runCatching { LocalDateTime.parse(iso).toEpochSecond(ZoneOffset.UTC) }.getOrNull()
    }
}
