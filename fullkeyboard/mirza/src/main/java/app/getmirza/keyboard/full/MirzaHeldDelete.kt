package app.getmirza.keyboard.full

/**
 * A held backspace (owner, 15 Nov and 26 Nov 2026; audit F01; owner, 14 Dec 2026: smooth like Samsung's, and not the
 * slowest over a long hold): the first letter goes with the press, then [LETTERS] letters at one steady pace, then
 * word by word with no pause, faster after the first few words. The keys view repeats a held key every 50 ms;
 * this class decides, per repeat, whether it deletes a letter, a word, or nothing yet. Constant time, no Android.
 */
class MirzaHeldDelete {
    enum class Step { LETTER, WORD, SKIP }

    private var holding = false
    private var done = 0 // deletes in this hold, the one of the press included
    private var words = 0
    private var lettersOnly = false
    private var lastDelete = 0L
    private var lastKey = 0L
    private var speed = 1f

    /** [speed]: the person's «سرعت پاک کردن» ([MirzaDeleteSpeed]); 1 is the medium pace, 2 twice as fast, 0.5 half. */
    fun press(now: Long, speed: Float = 1f) {
        holding = true; done = 0; words = 0; lettersOnly = false; lastDelete = now; lastKey = now
        this.speed = speed.coerceIn(MirzaDeleteSpeed.SLOWEST, MirzaDeleteSpeed.FASTEST)
    }

    /** The finger left the key, or the hold cannot go on (another input session). */
    fun release() { holding = false }

    /** The word step just given could not be done (the field gives no text, or refused): letters for the rest of this hold. */
    fun wordFailed() { lettersOnly = true }

    /** What the delete key does at [now]. Outside a hold (a tap, a key the screen reader sent): one letter. */
    fun step(now: Long, wordsAllowed: Boolean): Step {
        // A hold whose release never came (the touch was cancelled): the repeats stopped long ago. The longest wait
        // inside a hold is the long-press delay before the first repeat (600 ms at most).
        if (holding && now - lastKey > LOST_MS) holding = false
        lastKey = now
        if (!holding) return Step.LETTER
        if (done == 0) return letter(now)
        val word = wordsAllowed && !lettersOnly && done >= LETTERS
        val wait = when {
            word -> if (words < FIRST_WORDS) WORD_MS else WORD_FAST_MS
            // No words here (a password, a field that gives no text): past the first letters, the view's own pace.
            done >= LETTERS -> 0L
            else -> LETTER_MS
        } / speed
        val due = lastDelete + wait.toLong()
        if (now < due - JITTER_MS) return Step.SKIP
        // A pace between two of the view's repeats (75 ms on 50 ms repeats) comes out right on average: the next step
        // counts from when this one was due, unless this one came late (the first repeat, a busy phone).
        val at = if (now - due > LATE_MS) now else due
        if (!word) return letter(at)
        done++; words++; lastDelete = at
        return Step.WORD
    }

    private fun letter(at: Long): Step {
        done++; lastDelete = at
        return Step.LETTER
    }

    companion object {
        /**
         * Letters a hold deletes one by one before it goes word by word: with the press and the 400 ms delay, about
         * 1.3 seconds of letters, as Samsung's keyboard does (measured on the owner's phone, 14 Dec 2026).
         */
        const val LETTERS = 10
        /** Every letter step this far apart: one steady pace, never a burst and then a pause (two of the view's repeats). */
        const val LETTER_MS = 100L
        /** Word steps: the first [FIRST_WORDS] this far apart, so the person sees the change and can stop on a word ... */
        const val FIRST_WORDS = 4
        const val WORD_MS = 150L
        /** ... then faster, as Gboard and SwiftKey do over a long hold. */
        const val WORD_FAST_MS = 100L
        private const val JITTER_MS = 10L
        private const val LATE_MS = 60L
        private const val LOST_MS = 1000L
        /** How far before the cursor a word step reads; a longer word goes in two steps. */
        const val LOOK_BEHIND = 64

        /**
         * How many characters of [before] (the text before the cursor) one word step deletes: the spaces before the
         * cursor and then one word (letters, digits, half-space, vowel marks; an apostrophe or a hyphen between two Latin
         * letters), or one mark, line break or whole emoji. An invisible direction mark next to what goes, goes with
         * it (keyboard/PARENTHESES.md rule 4: none is left behind).
         */
        fun wordLength(before: CharSequence): Int {
            var i = before.length
            while (i > 0 && (before[i - 1] == ' ' || before[i - 1] == ' ' || before[i - 1] == '\t' || isDirectionMark(before[i - 1]))) i--
            if (i == 0) return before.length
            val end = i
            val last = Character.codePointBefore(before, i)
            // An emoji's variation mark counts as a mark of a word elsewhere; here it ends an emoji.
            if (!isEmojiExtension(last) && MirzaOwnWords.isWordChar(last)) {
                while (i > 0) {
                    val cp = Character.codePointBefore(before, i)
                    if (!MirzaOwnWords.isWordChar(cp) && !joinsLatin(before, i, end)) break
                    i -= Character.charCount(cp)
                }
                // The read was cut inside a pair: its second half stays, so the field keeps the pair whole.
                if (i == 0 && Character.isLowSurrogate(before[0])) i = 1
            } else {
                i = clusterStart(before, i)
            }
            while (i > 0 && isDirectionMark(before[i - 1])) i--
            return before.length - i
        }

        /** U+200E, U+200F, U+061C: they show nothing and only set the direction of what is next to them. */
        private fun isDirectionMark(c: Char) = c == '\u200E' || c == '\u200F' || c == '\u061C'

        /** The character before [i] is an apostrophe or a hyphen between two Latin letters of the word that ends at [end]: «don't», «well-known». */
        private fun joinsLatin(s: CharSequence, i: Int, end: Int): Boolean {
            val c = s[i - 1]
            return (c == '\'' || c == '\u2019' || c == '-') && i >= 2 && i < end && isLatinLetter(s[i - 2]) && isLatinLetter(s[i])
        }

        private fun isLatinLetter(c: Char) = Character.isLetter(c) && Character.UnicodeScript.of(c.code) == Character.UnicodeScript.LATIN

        /** Where the mark or emoji ending at [end] starts: skin tones, variation marks, joined emoji and flags whole. */
        private fun clusterStart(s: CharSequence, end: Int): Int {
            var i = end
            while (i > 0) {
                var cp = Character.codePointBefore(s, i)
                while (i > Character.charCount(cp) && isEmojiExtension(cp)) {
                    i -= Character.charCount(cp)
                    cp = Character.codePointBefore(s, i)
                }
                i -= Character.charCount(cp)
                if (isFlagLetter(cp) && i > 0 && isFlagLetter(Character.codePointBefore(s, i))) i -= 2
                if (i > 0 && s[i - 1] == '‍') i-- else break
            }
            return i
        }

        private fun isEmojiExtension(cp: Int) =
            cp == 0xFE0F || cp == 0x20E3 || cp in 0x1F3FB..0x1F3FF || cp in 0xE0020..0xE007F

        private fun isFlagLetter(cp: Int) = cp in 0x1F1E6..0x1F1FF
    }
}
