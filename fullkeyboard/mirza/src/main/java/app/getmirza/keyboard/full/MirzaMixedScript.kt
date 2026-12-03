package app.getmirza.keyboard.full

/**
 * Spec پ۷ (work package A5): Persian and English in one text. People write Latin words inside Persian sentences
 * («فایل PDF رو بفرست», «اپ Snapp رو باز کن»): brand names, terms, addresses. Such a word is meant as typed, so space
 * never "corrects" it; its suggestions stay in the bar. The same holds the other way for a Persian word in an English
 * sentence, and space never writes a word of the other script. Pure logic, no Android: the service gives it the
 * typed word and the text before it (read once per word, [LOOK_BEHIND] characters).
 */
object MirzaMixedScript {
    enum class Script { PERSIAN, LATIN, NONE }

    /** How many characters before the word the keyboard reads to know the sentence it stands in. */
    const val LOOK_BEHIND = 64

    /** Marks that glue a word to an address, an e-mail or a file name («snapp.ir», «ali@mail», «docs/file»). */
    private const val ADDRESS_MARKS = "./@:\\_#=&?~"

    /** Ends of a sentence when a space or a line follows them. */
    private const val SENTENCE_ENDS = ".!?؟"

    fun scriptOf(c: Char): Script = when {
        c in 'a'..'z' || c in 'A'..'Z' || (c in 'À'..'ɏ' && Character.isLetter(c)) -> Script.LATIN
        (c in '؀'..'ۿ' || c in 'ݐ'..'ݿ' || c in 'ࢠ'..'ࣿ' ||
            c in 'ﭐ'..'﷿' || c in 'ﹰ'..'﻿') && Character.isLetter(c) -> Script.PERSIAN
        else -> Script.NONE
    }

    /** The script all letters of [word] share; NONE for no letters or letters of both scripts. */
    fun scriptOf(word: CharSequence): Script {
        var found = Script.NONE
        for (c in word) {
            val s = scriptOf(c)
            if (s == Script.NONE) continue
            if (found == Script.NONE) found = s else if (s != found) return Script.NONE
        }
        return found
    }

    /**
     * May space replace [typed] with a suggestion? [before] is the text before the word (null when the app does not
     * say). No for a Latin word in a Persian sentence, glued to an address, with a digit or with a capital after its
     * first letter («PDF», «iPhone»); no for a Persian word in a sentence of two or more English words only.
     */
    fun mayCorrect(typed: CharSequence, before: CharSequence?): Boolean {
        val script = scriptOf(typed)
        if (script == Script.LATIN && looksMeant(typed)) return false
        if (before == null || script == Script.NONE) return true
        if (script == Script.LATIN && gluedToAddress(before)) return false
        var persian = 0
        var latinWords = 0
        var inLatinWord = false
        var i = before.length - 1
        while (i >= 0) {
            val c = before[i]
            if (c == '\n' || (c in SENTENCE_ENDS && i + 1 < before.length && before[i + 1].isWhitespace())) break
            when (scriptOf(c)) {
                Script.PERSIAN -> { persian++; inLatinWord = false }
                Script.LATIN -> { if (!inLatinWord) latinWords++; inLatinWord = true }
                Script.NONE -> inLatinWord = false
            }
            i--
        }
        return if (script == Script.LATIN) persian == 0 else !(persian == 0 && latinWords >= 2)
    }

    /** May space write [suggestion] in place of [typed]? Never a word of the other script. */
    fun sameScript(typed: CharSequence, suggestion: CharSequence): Boolean {
        val a = scriptOf(typed)
        val b = scriptOf(suggestion)
        return a == Script.NONE || b == Script.NONE || a == b
    }

    /** A digit or a capital after the first letter («mp3», «PDF», «iPhone», «WhatsApp»): written so on purpose. */
    private fun looksMeant(typed: CharSequence): Boolean {
        for (i in typed.indices) if (typed[i].isDigit() || (i > 0 && typed[i].isUpperCase())) return true
        return false
    }

    private fun gluedToAddress(before: CharSequence): Boolean {
        var i = before.length - 1
        while (i >= 0 && !before[i].isWhitespace()) {
            if (before[i] in ADDRESS_MARKS || before[i].isDigit()) return true
            i--
        }
        return false
    }
}
