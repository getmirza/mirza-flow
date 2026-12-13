package app.getmirza.qalam

/**
 * Is a file's name a real title someone chose, or a name a machine made up?
 *
 * Every file must have a real title (plan §4.3). A name like «جلسه با تیم فروش» stays. A made-up name
 * («audio_2026-10-31_15-10-22», «1730392022», «AUD-20261031-WA0004», «ضبط 2026-10-31 15.10») is replaced by a
 * title from the file's content once its text is ready. The bot uses the same rule, so both behave alike.
 * Pure, so the unit tests do not need a phone.
 */
object FileNames {
    /** Words cameras, recorders and messengers put in the names they make. Compared without case. */
    private val MACHINE_WORDS = setOf(
        "audio", "voice", "file", "document", "video", "image", "photo", "recording", "record", "screenshot",
        "screen", "whatsapp", "message", "sound", "track", "untitled", "telegram", "bale", "eitaa", "rubika", "new",
        "youtube", "img", "vid", "aud", "ptt", "pxl", "dsc", "mvimg", "rec", "at",
        "ضبط", "صدا", "صوت", "ویس", "فایل", tr("سند", "Document"), "بی‌نام", "جدید", "پیام", "صوتی",
    )

    /** A name that starts with one of these is a camera's or phone's name, whatever follows («Screenshot_…_Chrome»). */
    private val MACHINE_PREFIXES = setOf("screenshot", "img", "vid", "aud", "ptt", "pxl", "dsc", "mvimg", "whatsapp")

    private val UUID = Regex("^[0-9a-f]{8}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{4}-?[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
    private val HEX = Regex("^[0-9a-f]{12,}$", RegexOption.IGNORE_CASE)
    private val SEPARATORS = Regex("[\\s_\\-.()\\[\\]#+,،:;]+")
    private val DIGITS = Regex("[0-9۰-۹٠-٩]")
    private val LETTER = Regex("\\p{L}")

    /** The name an app up to 0.25.0 gave a recording when the server sent no title («null», «null (1)»). */
    private val NO_TITLE = Regex("^null( \\(\\d+\\))?$")

    fun isNoTitle(name: String): Boolean = NO_TITLE.matches(stem(name.trim()))

    /** The name without its extension (any extension, not only audio). */
    fun stem(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot > 0 && name.length - dot in 2..6) name.substring(0, dot) else name
    }

    /**
     * True when [name] (with or without extension) is a real title. False for names made of digits, dates and
     * separators, random ids, and the usual machine words with a number or date around them.
     */
    fun isMeaningful(name: String): Boolean {
        val stem = stem(name.trim()).trim()
        if (stem.isEmpty() || NO_TITLE.matches(stem)) return false
        if (UUID.matches(stem) || HEX.matches(stem.replace(SEPARATORS, ""))) return false
        val tokens = stem.split(SEPARATORS).filter { it.isNotBlank() }
        val first = tokens.firstOrNull()?.replace(DIGITS, "")?.lowercase()
        if (first in MACHINE_PREFIXES) return false
        // A real title is what is left after dropping what machines add: numbers, ids, codes and machine words.
        // Short words without digits stay: «Oh, oh», «AI» and «Go» are real titles.
        val real = tokens.mapNotNull { token ->
            val hasDigits = DIGITS.containsMatchIn(token)
            val word = token.replace(DIGITS, "")
            when {
                word.isEmpty() -> null
                // A long Latin word with digits is an id: Telegram's «BQACAgQAAxkB…», YouTube's «dQw4w9WgXcQ».
                hasDigits && token.length >= 10 && token.all { it.code < 128 } -> null
                // A short code with digits: «WA0004», «360p».
                hasDigits && word.length <= 3 -> null
                word.lowercase() in MACHINE_WORDS -> null
                else -> word
            }
        }
        return real.sumOf { w -> w.count { LETTER.matches(it.toString()) } } >= 2
    }
}
