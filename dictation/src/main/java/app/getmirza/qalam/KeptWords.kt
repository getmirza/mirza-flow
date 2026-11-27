package app.getmirza.qalam

/**
 * Whether a cleanup or rewrite answer still holds the person's text (owner, 27 Nov 2026: a long dictation came back
 * from cleanup with almost nothing left). An answer that is blank, or that holds under [MIN_SHARE] of the words of a
 * text of [MIN_WORDS] words or more, is never written by itself: the server's answer was cut or it summarised.
 * Shorter texts are not judged by share: a self-correction may rightly halve one sentence.
 */
object KeptWords {
    const val MIN_WORDS = 20
    const val MIN_SHARE = 0.6

    // A half-space separates like a space, so joining «می خوام» into «می‌خوام» does not count as a lost word.
    private val gap = Regex("[\\s\\u200c]+")

    fun count(text: String): Int = text.split(gap).count { it.isNotEmpty() }

    fun enough(original: String, answer: String): Boolean {
        if (answer.isBlank()) return original.isBlank()
        val words = count(original)
        return words < MIN_WORDS || count(answer) >= MIN_SHARE * words
    }
}
