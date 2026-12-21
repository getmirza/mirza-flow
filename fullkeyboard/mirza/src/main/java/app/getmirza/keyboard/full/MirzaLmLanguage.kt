package app.getmirza.keyboard.full

import java.util.Locale

/**
 * A language the keyboard has a next-word model for ([MirzaNextWordLm]): its two pack files, and the text the model
 * is asked about, cleaned as its training text was. Persian is the first model (in use since 1.0.36); English came
 * on 21 Dec 2026 (owner: «برای انگلیسی هم می‌خوایمش»), as a pack of its own that is downloaded, never in the APK.
 */
enum class MirzaLmLanguage(
    /** The keyboard layout's language. */
    val code: String,
    val model: MirzaPackKind,
    val pieces: MirzaPackKind,
    /** The packs' mark that the keyboard was used in this language: the model is only downloaded then. */
    val useMark: String,
    /** The loader's counters of this language's model on the phone. */
    val prefs: String,
    /** Marks that are letters of a word in the model's pieces, beside the letters themselves (English: «don't»). */
    val wordMarks: String,
    /** The run ends at these: the model never saw words on both sides of one of them. */
    protected val punctuation: String,
    /** Everyday text written for the speed measure (no person's text): [MirzaNextWordLm.replay]. */
    val gateText: String,
) {
    PERSIAN(
        "fa", MirzaPackKind.LANGUAGE_MODEL, MirzaPackKind.LANGUAGE_MODEL_PIECES, "persian", "mirza_nextword_lm", "",
        ".!?\u061f\u061b:\n\u00ab\u00bb()\"\u060c,",
        MirzaNextWordLm.GATE_TEXT,
    ) {
        private fun isArabicBlock(c: Char) = c in '\u0600'..'\u06ff' || c == ZW

        /** Arabic-block punctuation and digits: a "word" with one of them ends the run. */
        private fun notWord(c: Char) = c in '\u0600'..'\u061f' || c in '\u0660'..'\u0669' || c in '\u06f0'..'\u06f9' || c == '\u06d4'

        /** [text] with the letter forms the model was trained on (Persian yeh and kaf, no vowel marks). */
        override fun clean(text: CharSequence): String {
            val out = StringBuilder(text.length)
            for (c in text) {
                when (c) {
                    'ي', 'ى' -> out.append('ی')
                    'ك' -> out.append('ک')
                    'ۀ', 'ة' -> out.append('ه')
                    '\u200d', '\u200e', '\u200f', '\u0670', '\u0640', '\u0654' -> {}
                    in '\u064b'..'\u0652' -> {}
                    else -> out.append(c)
                }
            }
            return out.toString()
        }

        /** No half-space in the letters; null: not a Persian word. */
        override fun prefix(typed: CharSequence): String? =
            clean(typed).replace(ZW.toString(), "").takeIf { p -> p.all { it in '\u0600'..'\u06ff' && !notWord(it) } }

        /** Punctuation, a line end and a Persian digit end a run; other characters (Latin letters) are skipped. */
        override fun run(s: String): List<String> {
            val run = ArrayList<String>()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (isArabicBlock(c)) {
                    var j = i
                    while (j < s.length && isArabicBlock(s[j])) j++
                    val word = s.substring(i, j).trim(ZW)
                    if (word.isEmpty() || word.any(::notWord)) run.clear() else run += word
                    i = j
                    continue
                }
                if (c in punctuation) run.clear()
                i++
            }
            return run
        }
    },

    /**
     * English (model e1, docs/ENGLISH_NEXTWORD_LM_PLAN_2026-12.md in the hub): trained on lower-case runs of
     * [a-z'] words that end at «.!?;:» and a line end; everything else between words (commas, digits, quotes) was left
     * out of its text, so it is skipped here too.
     */
    ENGLISH(
        "en", MirzaPackKind.LANGUAGE_MODEL_EN, MirzaPackKind.LANGUAGE_MODEL_EN_PIECES, "english", "mirza_nextword_lm_en", "'",
        ".!?;:\n",
        "hello how are you today i went to the library with my friend this morning and we found some good books " +
            "if you have time tomorrow let's go out and have a cup of tea thank you for always helping me " +
            "by the way please send me your new phone number so we can talk later",
    ) {
        private fun isLetter(c: Char) = c in 'a'..'z' || c == '\''

        /** Lower case, and the typewriter apostrophe the model's pieces have. */
        override fun clean(text: CharSequence): String = text.toString().replace('\u2019', '\'').replace('\u2018', '\'').lowercase(Locale.ROOT)

        /** Null: not letters of an English word (a digit, another script, an apostrophe first). */
        override fun prefix(typed: CharSequence): String? = clean(typed).takeIf { p -> p.all(::isLetter) && !p.startsWith('\'') }

        /** A word glued to a letter of another alphabet («café») is no word of the model's and is skipped whole. */
        override fun run(s: String): List<String> {
            val run = ArrayList<String>()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (isLetter(c)) {
                    var j = i
                    while (j < s.length && isLetter(s[j])) j++
                    val word = s.substring(i, j).trim('\'')
                    val glued = s.getOrNull(i - 1)?.isLetter() == true || s.getOrNull(j)?.isLetter() == true
                    if (word.isNotEmpty() && !glued) run += word
                    i = j
                    continue
                }
                if (c in punctuation) run.clear()
                i++
            }
            return run
        }

        /**
         * The model writes lower case: «i» and its short forms get their capital, and a word follows the capitals
         * typed so far (the first letter, or all of them), or the shift key before a word ([capital]).
         */
        override fun shown(word: String, typed: CharSequence, capital: Boolean): String {
            val w = if (word == "i" || word.startsWith("i'")) "I" + word.substring(1) else word
            val letters = typed.filter { it.isLetter() }
            return when {
                letters.length >= 2 && letters.all { it.isUpperCase() } -> w.uppercase(Locale.ROOT)
                letters.firstOrNull()?.isUpperCase() ?: capital -> w.replaceFirstChar { it.uppercaseChar() }
                else -> w
            }
        }

        override fun offensive(word: String): Boolean = clean(word) in OFFENSIVE
    };

    /**
     * Loaded when its keys first come up, not with the keyboard: the Persian model is the keyboard's own, another
     * one takes its memory only where it is typed in.
     */
    val onDemand get() = this != PERSIAN

    /** [text] in the letter forms the model was trained on. */
    abstract fun clean(text: CharSequence): String

    /** The letters typed of a word, as the model takes them; null: not a word of this language, the model is not asked. */
    abstract fun prefix(typed: CharSequence): String?

    /** The run of this language's words that [s] (cleaned) ends with. */
    protected abstract fun run(s: String): List<String>

    /** A word of the model as the strip shows it after the letters [typed]; [capital]: the shift key is on. */
    open fun shown(word: String, typed: CharSequence, capital: Boolean): String = word

    /** A word of the model that the strip never offers (Persian: the typo fixer's own list says so). */
    open fun offensive(word: String): Boolean = false

    /**
     * The run of words that ends at the word being typed: [before] is the text before the cursor, which ends with
     * [typed] (the word being typed, or nothing after a finished word). [cut]: [before] may start inside a word. Null:
     * the field does not show this state (another key came since), nobody is asked.
     */
    fun context(before: CharSequence, typed: CharSequence, cut: Boolean): List<String>? {
        if (!before.endsWith(typed)) return null
        var text = before.subSequence(0, before.length - typed.length)
        // Letters glued to the cursor are a word of their own that the engine is not typing: no next word there.
        if (text.lastOrNull()?.let { it.isLetterOrDigit() || it == ZW } == true) return null
        if (cut) text = text.indexOfFirst { it.isWhitespace() }.let { if (it < 0) "" else text.subSequence(it + 1, text.length) }
        return run(clean(text))
    }

    /**
     * The words before the cursor up to the last word written, with the spaces and punctuation after it left out
     * («…می‌روم.» ends with «می‌روم»; re-review F4): where the personal layer finds the word the person just wrote.
     */
    fun written(before: CharSequence, typed: CharSequence, cut: Boolean): List<String>? {
        if (!before.endsWith(typed)) return null
        val text = before.subSequence(0, before.length - typed.length).trimEnd { it.isWhitespace() || it in punctuation }
        return context("$text ", "", cut)
    }

    companion object {
        private const val ZW = '\u200c'

        /** English words the model's suggestions leave out: a keyboard does not offer them by itself. */
        private val OFFENSIVE = setOf(
            "fuck", "fucked", "fucker", "fuckers", "fucking", "fucks", "motherfucker", "motherfuckers", "motherfucking", "shit", "shits",
            "shitty", "bullshit", "bitch", "bitches", "bastard", "bastards", "asshole", "assholes", "dick", "dicks", "cock", "cocks",
            "pussy", "cunt", "cunts", "whore", "whores", "slut", "sluts", "nigger", "niggers", "nigga", "niggas", "faggot", "faggots",
            "fag", "fags", "retard", "retarded", "rape", "raped", "rapist", "porn", "porno",
        )

        /** The language of a layout ([code], as the keyboard names it); null: no model for it. */
        fun of(code: String?): MirzaLmLanguage? = entries.firstOrNull { it.code == code }
    }
}
