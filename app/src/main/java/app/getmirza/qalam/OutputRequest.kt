package app.getmirza.qalam

/**
 * What can be made from a file's text (plan §5.6). [template] is the server's name for it, the core skill id where
 * there is one (mirza-core skills.yaml). [usesNotes]: the user's marks and notes go with the text.
 */
enum class OutputKind(val id: String, val template: String, private val fa: String, private val en: String, val icon: Icon, val usesNotes: Boolean) {
    SUMMARY("summary", "summary", "خلاصه", "Summary", Icon.SPARKLES, true),
    MINUTES("minutes", "meeting_minutes", "صورت‌جلسه", "Minutes", Icon.TEXT, true),
    BOOKLET("booklet", "framework", "جزوه", "Study notes", Icon.NOTE, true),
    TRANSLATE("translate", "translate", "ترجمه", "Translation", Icon.TRANSLATE, false);

    /** The name in the app's language. */
    val label: String get() = tr(fa, en)
}

/** A language a text can be translated into. [server] is the name the server's prompts use. */
enum class TargetLanguage(val code: String, val server: String, private val fa: String) {
    PERSIAN("fa", "Persian", "فارسی"),
    ENGLISH("en", "English", "انگلیسی"),
    ARABIC("ar", "Arabic", "عربی"),
    TURKISH("tr", "Turkish", "ترکی"),
    FRENCH("fr", "French", "فرانسوی"),
    GERMAN("de", "German", "آلمانی"),
    ;

    /** The language's name in the app's language: Persian, or the English name the server uses too. */
    val label: String get() = tr(fa, server)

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
    val label: String get() = if (target != null) tr("${kind.label} به ${target.label}", "${kind.label} into ${target.label}") else kind.label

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

/**
 * The table drawer always lays columns out left to right, so a Persian table would start at the left. For a text
 * that is mostly right-to-left, each table row is written in reverse order, so the first column lands on the right.
 */
object RtlTables {
    fun mirror(markdown: String): String {
        val sample = markdown.take(3000)
        val rtl = sample.count { it in '؀'..'ۿ' }
        val ltr = sample.count { it in 'a'..'z' || it in 'A'..'Z' }
        if (rtl <= ltr) return markdown
        return markdown.lines().joinToString("\n") { line -> mirrorRow(line) ?: line }
    }

    private fun mirrorRow(line: String): String? {
        val t = line.trim()
        if (!t.startsWith("|") || !t.endsWith("|") || t.length < 3) return null
        val cells = t.substring(1, t.length - 1).split("|").map { it.trim() }
        if (cells.size < 2) return null
        return "| " + cells.reversed().joinToString(" | ") { flipAlign(it) } + " |"
    }

    /** A separator cell's alignment turns with the table: ":---" (start) becomes "---:" and back. */
    private fun flipAlign(cell: String): String {
        if (!cell.matches(Regex(":?-{3,}:?"))) return cell
        val left = cell.startsWith(":")
        val right = cell.endsWith(":")
        if (left == right) return cell
        return if (left) cell.removePrefix(":") + ":" else ":" + cell.removeSuffix(":")
    }
}
