package app.getmirza.qalam

import kotlin.math.max
import kotlin.math.min

/** A line as read: where it is, its text and how sure the reader was (0..1). */
class OcrLine(val box: Box, val text: String, val confidence: Double)

/** The text steps of the on-phone OCR, ported from microscopy.py and bina_rtl.py (Bina 0.4 Microscopy). */
object OcrText {
    private const val MIRROR_FROM = "()[]{}<>«»‹›"
    private const val MIRROR_TO = ")(][}{><»«›‹"

    private fun isRtl(c: Int) = Character.getDirectionality(c).let {
        it == Character.DIRECTIONALITY_RIGHT_TO_LEFT || it == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
    }

    /** Latin letters and digits read left to right inside Persian text. */
    private fun isLtr(c: Int) = Character.getDirectionality(c).let {
        it == Character.DIRECTIONALITY_LEFT_TO_RIGHT || it == Character.DIRECTIONALITY_EUROPEAN_NUMBER || it == Character.DIRECTIONALITY_ARABIC_NUMBER
    }

    /** The reader emits a line as it looks, left to right; this puts a Persian line back in the order it is typed. */
    fun fromVisual(text: String): String {
        if (text.codePoints().noneMatch { isRtl(it) }) return text
        // A character with its marks stays one piece.
        val clusters = ArrayList<StringBuilder>()
        text.codePoints().forEach { c ->
            val type = Character.getType(c).toByte()
            if (clusters.isNotEmpty() && (type == Character.NON_SPACING_MARK || type == Character.ENCLOSING_MARK)) clusters.last().appendCodePoint(c)
            else clusters += StringBuilder().appendCodePoint(c)
        }
        // A left-to-right run (from its first to its last such character, with no Persian letter between) stays whole.
        val units = ArrayList<String>()
        var i = 0
        while (i < clusters.size) {
            val first = clusters[i].codePointAt(0)
            if (isLtr(first) && !isRtl(first)) {
                var last = i
                var j = i + 1
                while (j < clusters.size && !isRtl(clusters[j].codePointAt(0))) {
                    if (isLtr(clusters[j].codePointAt(0))) last = j
                    j++
                }
                units += clusters.subList(i, last + 1).joinToString("")
                i = last + 1
            } else {
                val m = MIRROR_FROM.indexOf(clusters[i][0])
                if (m >= 0) clusters[i].setCharAt(0, MIRROR_TO[m])
                units += clusters[i].toString()
                i++
            }
        }
        return units.asReversed().joinToString("")
    }

    /** Drops tiny noise boxes and second reads of the same text. */
    fun clean(lines: List<OcrLine>): List<OcrLine> {
        if (lines.isEmpty()) return lines
        // The usual line height: the median weighted by text length, so specks read as a character or two do not drag it down.
        val byHeight = lines.map { it.box.height to max(1, it.text.count { c -> c != ' ' }) }.sortedBy { it.first }
        val half = byHeight.sumOf { it.second } / 2.0
        var seen = 0
        val usual = byHeight.first { seen += it.second; seen >= half }.first
        val kept = lines.filter { it.box.height >= 0.4 * usual }
        val dropped = HashSet<Int>()
        for ((i, a) in kept.withIndex()) {
            for ((j, b) in kept.withIndex()) {
                if (i == j || j in dropped || a.text.length > b.text.length || (a.text.length == b.text.length && i > j)) continue
                if (overlap(a.box, b.box) > 0.5 && partialRatio(a.text.replace(" ", ""), b.text.replace(" ", "")) >= 80) {
                    dropped += i
                    break
                }
            }
        }
        return kept.filterIndexed { i, _ -> i !in dropped }
    }

    /** The shared area as a part of the smaller box. */
    private fun overlap(a: Box, b: Box): Double {
        val w = min(a.x1, b.x1) - max(a.x0, b.x0)
        val h = min(a.y1, b.y1) - max(a.y0, b.y0)
        return if (w <= 0 || h <= 0) 0.0 else w * h / max(1e-6, min(a.width * a.height, b.width * b.height))
    }

    /** How well the shorter text matches the best stretch of the longer one, 0..100. */
    fun partialRatio(a: String, b: String): Double {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        if (short.isEmpty()) return if (long.isEmpty()) 100.0 else 0.0
        var best = 0.0
        for (from in 1 - short.length until long.length) {
            val window = long.substring(max(0, from), min(long.length, from + short.length))
            // Longest common subsequence.
            val row = IntArray(window.length + 1)
            for (c in short) {
                var corner = 0
                for (j in window.indices) {
                    val above = row[j + 1]
                    row[j + 1] = if (c == window[j]) corner + 1 else max(above, row[j])
                    corner = above
                }
            }
            best = max(best, 200.0 * row[window.length] / (short.length + window.length))
            if (best >= 100.0) break
        }
        return best
    }
}
