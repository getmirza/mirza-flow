package app.getmirza.qalam

/**
 * What can be made from a file's text (plan §5.6). [template] is the server's name for it, the core skill id where
 * there is one (mirza-core skills.yaml). [usesNotes]: the user's marks and notes go with the text.
 */
enum class OutputKind(val id: String, val template: String, val label: String, val icon: Icon, val usesNotes: Boolean) {
    SUMMARY("summary", "summary", "خلاصه", Icon.SPARKLES, true),
    MINUTES("minutes", "meeting_minutes", "صورت‌جلسه", Icon.TEXT, true),
    BOOKLET("booklet", "framework", "جزوه", Icon.NOTE, true),
    TRANSLATE("translate", "translate", "ترجمه", Icon.TRANSLATE, false),
}

/** A language a text can be translated into. [server] is the name the server's prompts use. */
enum class TargetLanguage(val code: String, val server: String, val label: String) {
    PERSIAN("fa", "Persian", "فارسی"),
    ENGLISH("en", "English", "انگلیسی"),
    ARABIC("ar", "Arabic", "عربی"),
    TURKISH("tr", "Turkish", "ترکی"),
    FRENCH("fr", "French", "فرانسوی"),
    GERMAN("de", "German", "آلمانی"),
    ;

    companion object {
        fun of(code: String) = entries.firstOrNull { it.code == code }

        /**
         * The languages offered for a translation of [text]: all but the one it is already in. Arabic-script text
         * is taken as Persian (the app's users), Latin as English; the rest is not guessed.
         */
        fun offeredFor(text: String): List<TargetLanguage> {
            val sample = text.take(2000)
            val arabicScript = sample.count { it in '؀'..'ۿ' }
            val latin = sample.count { it in 'a'..'z' || it in 'A'..'Z' }
            val source = when {
                arabicScript == 0 && latin == 0 -> null
                arabicScript >= latin -> PERSIAN
                else -> ENGLISH
            }
            val rest = entries.filter { it != source }
            // The likely wish first: Persian text to English, anything else to Persian.
            val first = if (source == PERSIAN) ENGLISH else PERSIAN
            return listOf(first) + rest.filter { it != first }
        }
    }
}

/** One output asked for: its kind and, for a translation, the target. [key] names it in the file and in the queue. */
data class OutputRequest(val kind: OutputKind, val target: TargetLanguage? = null) {
    val key: String get() = if (target != null) "${kind.id}-${target.code}" else kind.id
    val label: String get() = if (target != null) "${kind.label} به ${target.label}" else kind.label

    companion object {
        fun fromKey(key: String): OutputRequest? {
            val kind = OutputKind.entries.firstOrNull { key == it.id || key.startsWith(it.id + "-") } ?: return null
            if (kind != OutputKind.TRANSLATE) return if (key == kind.id) OutputRequest(kind) else null
            val target = TargetLanguage.of(key.removePrefix(kind.id + "-")) ?: return null
            return OutputRequest(kind, target)
        }
    }
}

/**
 * The user's own marks, sections and voice notes, as lines with their time, so the minutes know what the user
 * thought mattered. Null when there are none. Voice notes have no text yet; their time alone says "this mattered".
 */
object ProcessNotes {
    const val MAX_CHARS = 8000

    fun format(review: Review): String? {
        val lines = ArrayList<Pair<Long, String>>()
        review.sections.forEach { lines += it.atMs to "بخش تازه: ${it.title}" }
        review.marks.forEach { lines += it.atMs to (if (it.note.isBlank()) "نشانه" else "نشانه: ${it.note.trim()}") }
        review.notes.forEach { lines += it.atMs to "یادداشت صوتی (${Dates.clock(it.durationMs)})" }
        if (lines.isEmpty()) return null
        val out = StringBuilder()
        for ((at, text) in lines.sortedBy { it.first }) {
            val line = "${Dates.clock(at)} — ${text.replace('\n', ' ')}"
            if (out.length + line.length + 1 > MAX_CHARS) break
            if (out.isNotEmpty()) out.append('\n')
            out.append(line)
        }
        return out.toString().ifEmpty { null }
    }
}
