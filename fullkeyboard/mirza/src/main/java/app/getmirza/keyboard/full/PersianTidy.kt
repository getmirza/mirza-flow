package app.getmirza.keyboard.full

/**
 * The deterministic Persian writing rules of the persian-writing skill (`scripts/fa_lint.py` `fix_safe`, and the
 * matching rules of `scripts/persian_cleanup.py`), for text that does not go through the server cleanup: offline voice
 * text (plan WP A4, spec ب۲). Only rules that never change a correctly written word:
 *
 * 1. Arabic «ي ك ى» → Persian «ی ک ی»; Arabic-Indic digits «٤٥٦» → Persian «۴۵۶».
 * 2. «می / نمی» + space + a verb → half-space («می روم» → «می‌روم»). The next word must end like a verb and not be
 *    a common little word, so «می» (wine) before «را» or «است» stays.
 * 3. Plural «ها / های / هایی» after a word → half-space («کتاب ها را» → «کتاب‌ها را»). «ها» alone only when a
 *    Persian word follows: at the end of a clause it is the colloquial «ها» of emphasis («بیا ها»).
 * 4. «ام ات اش ای اید اند» after a word ending in «ه» → half-space («خانه ام» → «خانه‌ام»), not after
 *    «به که چه نه سه آنچه اینکه گه».
 * 5. Latin «? , ;» after Persian → «؟ ، ؛»; no space before «، ؛ ؟ !»; one space after «، ؛»; one space between words.
 *
 * Left out on purpose, because each can change a correct word: «ة أ إ ؤ» mapping («تأثیر», «مؤسسه» are correct),
 * «ه‌ی» → «هٔ» (both are correct), «تر / ترین» («تر و تازه»), compound verbs («در گرفت» with the preposition),
 * enclitics after any letter, collapsing repeated letters (digits, «ههه»), Latin → Persian digits (versions,
 * addresses), missing tanvin («لطفا» → «لطفاً»: the keyboard's own words have none), quotes and the spell checker.
 *
 * Pure Kotlin, no Android: the JVM tests run the skill's examples ([PersianTidyTest]). Idempotent.
 */
object PersianTidy {
    private const val ZWNJ = "‌"
    private const val FA = "[\\u0621-\\u063A\\u0641-\\u064A\\u067E\\u0686\\u0698\\u06A9\\u06AF\\u06C0\\u06CC]"
    /** A character that belongs to a word: letters, vowel marks and the half-space. */
    private const val W = "[\\p{L}\\p{M}\\u200c]"

    private val ARABIC = mapOf('ي' to 'ی', 'ك' to 'ک', 'ى' to 'ی') + ('٠'..'٩').zip('۰'..'۹')

    private val VERB = Regex("(?<!$W)(ن?می) +($FA$W*)(?!$W)")
    /** Last letters of a verb: «می‌روم، می‌روی، می‌رود، می‌روند، می‌شه، می‌رفت». */
    private const val VERB_ENDS = "میدنهت"
    /** Little words that end like a verb but follow «می» (wine) or «نمی» (moisture) as a noun. */
    private val NOT_VERBS = setOf("است", "هست", "نیست", "که", "نه", "این", "آن", "اون", "همین", "همان", "من", "کهنه")
    private val PLURAL = Regex("($FA) +(هایی|های)(?!$W)")
    private val PLURAL_HA = Regex("($FA) +(ها)(?!$W)(?= +$FA)")
    private val ENCLITIC = Regex("(?<!$W)($FA$W*ه) +(ام|ات|اش|ای|اید|اند)(?!$W)")
    private val ENCLITIC_SKIP = setOf("به", "که", "چه", "نه", "سه", "آنچه", "اینکه", "گه")
    private val QUESTION = Regex("(?<=$FA|$ZWNJ) *\\?")
    private val COMMA = Regex("(?<=$FA) *, *(?=$FA)")
    private val SEMICOLON = Regex("(?<=$FA) *; *(?=$FA)")
    private val SPACE_BEFORE = Regex(" +([،؛؟!])")
    private val SPACE_AFTER = Regex("([،؛])(?=$FA)")
    private val DOUBLE_SPACE = Regex("(?<=\\S)  +(?=\\S)")

    fun tidy(text: String): String {
        if (text.isEmpty()) return text
        var t = buildString(text.length) { text.forEach { append(ARABIC[it] ?: it) } }
        t = VERB.replace(t) { m ->
            val next = m.groupValues[2]
            if (next.last() in VERB_ENDS && next.replace(ZWNJ, "").length >= 2 && next !in NOT_VERBS) m.groupValues[1] + ZWNJ + next
            else m.value
        }
        t = PLURAL.replace(t) { it.groupValues[1] + ZWNJ + it.groupValues[2] }
        t = PLURAL_HA.replace(t) { it.groupValues[1] + ZWNJ + it.groupValues[2] }
        t = ENCLITIC.replace(t) { m ->
            if (m.groupValues[1] in ENCLITIC_SKIP) m.value else m.groupValues[1] + ZWNJ + m.groupValues[2]
        }
        t = QUESTION.replace(t, "؟")
        t = COMMA.replace(t, "، ")
        t = SEMICOLON.replace(t, "؛ ")
        t = SPACE_BEFORE.replace(t, "$1")
        t = SPACE_AFTER.replace(t, "$1 ")
        t = DOUBLE_SPACE.replace(t, " ")
        return t
    }
}
