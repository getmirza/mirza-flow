package app.getmirza.qalam

import java.text.BreakIterator

/**
 * The scrubbing layer of the detailed keyboard trace (docs/KEYBOARD_TRACE_V2_2026-12.md, section b). Text reaches the
 * outbox only through [scrub], and only inside a correction episode. Rules, applied token by token (a token is a run
 * without whitespace):
 *  - a token that looks like an e-mail address, a URL or a domain, a phone or card number (a run of [MAX_DIGIT_RUN] or
 *    more digits in any script), a handle (@name), a hashtag-less code (12 or more characters mixing letters and digits),
 *    or any very long word, drops the whole text (the episode keeps its counts, not its text);
 *  - every other digit, in any script, becomes '#'.
 * The result is at most [MAX_CLUSTERS] grapheme clusters; a longer text is dropped, never cut (a cut text is a lie).
 */
object TraceScrubber {
    const val MAX_CLUSTERS = 40
    const val MAX_DIGIT_RUN = 4
    private const val LONG_WORD = 24
    private const val CODE_LEN = 12

    private val EMAIL_OR_HANDLE = Regex("@")
    private val URL = Regex("(?i)(https?|ftp|www)[:.]|[a-z0-9\\u0600-\\u06ff-]+\\.(com|ir|org|net|io|me|app|info|co|edu|gov|xyz|ly)\\b|://")

    /** The text with digits masked, or null when it must not leave the phone at all. */
    fun scrub(text: String): String? {
        if (text.isEmpty()) return null
        if (clusters(text) > MAX_CLUSTERS) return null
        for (token in text.split(Regex("\\s+"))) {
            if (token.isEmpty()) continue
            if (EMAIL_OR_HANDLE.containsMatchIn(token) || URL.containsMatchIn(token)) return null
            if (token.length >= LONG_WORD) return null
            if (digitRun(token) >= MAX_DIGIT_RUN) return null
            if (token.length >= CODE_LEN && token.any { Character.isDigit(it) } && token.any { Character.isLetter(it) }) return null
        }
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            out.appendCodePoint(if (Character.isDigit(cp)) '#'.code else cp)
            i += Character.charCount(cp)
        }
        return out.toString()
    }

    /** The longest run of digits (any script), with the separators people put inside numbers (space, dash, dot) ignored. */
    private fun digitRun(token: String): Int {
        var best = 0
        var run = 0
        for (ch in token) {
            when {
                Character.isDigit(ch) -> { run++; if (run > best) best = run }
                ch == '-' || ch == '.' || ch == '/' || ch == '٫' || ch == '٬' || ch == ',' -> Unit
                else -> run = 0
            }
        }
        return best
    }

    fun clusters(text: String): Int = QualityAccumulator.clusterCount(text)

    /** Splits [text] into grapheme clusters (a Persian letter with ZWNJ, an emoji sequence, is one). */
    fun split(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val bi = BreakIterator.getCharacterInstance()
        bi.setText(text)
        val out = ArrayList<String>()
        var start = 0
        var end = bi.next()
        while (end != BreakIterator.DONE) {
            out.add(text.substring(start, end))
            start = end
            end = bi.next()
        }
        return out
    }
}
