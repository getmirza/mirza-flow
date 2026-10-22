package app.getmirza.qalam

import kotlin.math.sqrt

/** Output structure requested from `POST /dictation/meeting/process`. */
enum class MeetingTemplate(val key: String, val label: String) {
    MINUTES("minutes", "📋 صورت‌جلسه رسمی"),
    PAMPHLET("pamphlet", "🎓 جزوه آموزشی"),
    SUMMARY("summary", "⚡ خلاصه مدیریتی"),
}

fun formatElapsed(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

/** Drops `<end>`-style tags and a trailing "end" marker the realtime engine can emit. */
fun cleanTranscript(text: String): String = text
    .replace(Regex("<[^>]+>|\\[[^\\]]+\\]"), "")
    .replace(Regex("(?i)\\b(?:end)\\b[.\\s]*$"), "")
    .trim()

fun joinTranscript(parts: List<String>): String =
    parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

/** Normalised 0..1 RMS of PCM16LE bytes, for the wave visualizer. */
fun pcmLevel(buf: ByteArray, len: Int): Float {
    val samples = len / 2
    if (samples == 0) return 0f
    var sum = 0.0
    for (i in 0 until samples) {
        val v = ((buf[2 * i + 1].toInt() shl 8) or (buf[2 * i].toInt() and 0xFF)).toShort().toInt()
        sum += v.toDouble() * v
    }
    return (sqrt(sum / samples) / Short.MAX_VALUE).toFloat().coerceIn(0f, 1f)
}

/** Downmixes interleaved PCM16 to mono and linearly resamples to 16 kHz. */
fun toMono16k(pcm: ShortArray, channels: Int, sampleRate: Int): ShortArray {
    val ch = channels.coerceAtLeast(1)
    val frames = pcm.size / ch
    val mono = ShortArray(frames) { f ->
        var acc = 0
        for (c in 0 until ch) acc += pcm[f * ch + c]
        (acc / ch).toShort()
    }
    if (sampleRate == MicRecorder.SAMPLE_RATE || frames == 0) return mono
    val outLen = (frames.toLong() * MicRecorder.SAMPLE_RATE / sampleRate).toInt()
    val step = sampleRate.toDouble() / MicRecorder.SAMPLE_RATE
    return ShortArray(outLen) { i ->
        val pos = i * step
        val i0 = pos.toInt().coerceAtMost(frames - 1)
        val i1 = (i0 + 1).coerceAtMost(frames - 1)
        val frac = pos - i0
        (mono[i0] * (1 - frac) + mono[i1] * frac).toInt().toShort()
    }
}

enum class MdKind { HEADING1, HEADING2, HEADING3, BULLET, TABLE_HEADER, TABLE_ROW, PARAGRAPH }

data class MdBlock(val kind: MdKind, val text: String)

private val TABLE_SEPARATOR = Regex("^\\|?[\\s:|-]+\\|?$")
private val NUMBERED = Regex("^\\d+[.)]\\s+")

/** Minimal markdown → blocks for the result card (headings, bullets, tables, paragraphs). */
fun parseMarkdownBlocks(md: String): List<MdBlock> {
    val out = mutableListOf<MdBlock>()
    var inTable = false
    for (raw in md.lines()) {
        val line = raw.trim()
        if (line.isEmpty()) { inTable = false; continue }
        if (line.startsWith("|")) {
            if (TABLE_SEPARATOR.matches(line) && line.contains("-")) continue
            val cells = line.trim('|').split('|').joinToString(" │ ") { stripInline(it.trim()) }
            out += MdBlock(if (inTable) MdKind.TABLE_ROW else MdKind.TABLE_HEADER, cells)
            inTable = true
            continue
        }
        inTable = false
        out += when {
            line.startsWith("### ") -> MdBlock(MdKind.HEADING3, stripInline(line.drop(4)))
            line.startsWith("## ") -> MdBlock(MdKind.HEADING2, stripInline(line.drop(3)))
            line.startsWith("# ") -> MdBlock(MdKind.HEADING1, stripInline(line.drop(2)))
            line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") ->
                MdBlock(MdKind.BULLET, stripInline(line.drop(2)))
            NUMBERED.containsMatchIn(line) -> MdBlock(MdKind.BULLET, stripInline(line.replace(NUMBERED, "")))
            else -> MdBlock(MdKind.PARAGRAPH, stripInline(line))
        }
    }
    return out
}

private fun stripInline(s: String) = s.replace("**", "").replace("__", "").replace("`", "").trim()
