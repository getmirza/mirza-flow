package app.getmirza.qalam

/**
 * What can be made from a file's text (plan §5.6). [template] is the server's name for it, the core skill id where
 * there is one (mirza-core skills.yaml). [usesNotes]: the user's marks and notes go with the text.
 *
 * The four built in work with no server list. [ProcessCatalog] adds what the server offers beyond them, so a new
 * processing needs no app update. Two kinds are the same when their [id] is: outputs saved in files are named by it.
 */
class OutputKind(
    val id: String, val template: String, private val fa: String, private val en: String, val icon: Icon, val usesNotes: Boolean,
    private val hintFa: String = "", private val hintEn: String = "",
) {
    /** The name in the app's language. */
    val label: String get() = tr(fa, en)

    /** One line under the name in the «پردازش» sheet. */
    val hint: String? get() = tr(hintFa, hintEn).ifBlank { null }

    override fun equals(other: Any?) = other is OutputKind && other.id == id
    override fun hashCode() = id.hashCode()

    companion object {
        val SUMMARY = OutputKind("summary", "summary", "خلاصه", "Summary", Icon.SPARKLES, true, "چند جملهٔ اصلی", "The main points in a few sentences")
        val MINUTES = OutputKind("minutes", "meeting_minutes", "صورت‌جلسه", "Minutes", Icon.TEXT, true, "تصمیم‌ها، کارها و مسئول هرکدام", "Decisions, tasks and who owns each")
        val BOOKLET = OutputKind("booklet", "framework", "جزوه", "Study notes", Icon.NOTE, true, "مرتب و درس‌وار، با تیتر و فهرست", "Tidy and lesson-like, with headings and lists")
        val TRANSLATE = OutputKind("translate", "translate", "ترجمه", "Translation", Icon.TRANSLATE, false)

        val builtIn = listOf(SUMMARY, MINUTES, BOOKLET, TRANSLATE)

        /** The actions of the «پردازش» sheet, in the server's order (translation has its own row). */
        val actions: List<OutputKind> get() = ProcessCatalog.actions.ifEmpty { listOf(SUMMARY, MINUTES, BOOKLET) }

        val entries: List<OutputKind> get() = (actions + builtIn).distinct()
    }
}

/** The server's list of processing actions (`process_actions` of `/dictation/config`), as kept on the phone. */
object ProcessCatalog {
    @Volatile var actions: List<OutputKind> = emptyList()
        private set

    /** Takes the list as JSON text. A list with nothing usable in it changes nothing; true when it was taken. */
    fun load(json: String?): Boolean {
        val array = runCatching { org.json.JSONArray(json ?: return false) }.getOrNull() ?: return false
        val read = (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(::kind) }.distinct()
        if (read.isEmpty()) return false
        actions = read
        return true
    }

    private fun kind(o: org.json.JSONObject): OutputKind? {
        val template = o.optString("id")
        // The id names the output inside the user's files; "-" belongs to a translation's target.
        if (!template.matches(Regex("[a-z][a-z0-9_]{0,31}")) || template == OutputKind.TRANSLATE.template) return null
        val known = OutputKind.builtIn.firstOrNull { it.template == template }
        val fa = o.optString("label_fa")
        if (fa.isBlank()) return null
        val icon = known?.icon ?: when (o.optString("icon")) {
            "sparkles" -> Icon.SPARKLES
            "note" -> Icon.NOTE
            else -> Icon.TEXT
        }
        return OutputKind(known?.id ?: template, template, fa, o.optString("label_en").ifBlank { fa }, icon,
            o.optBoolean("uses_notes", true), o.optString("hint_fa"), o.optString("hint_en"))
    }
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
