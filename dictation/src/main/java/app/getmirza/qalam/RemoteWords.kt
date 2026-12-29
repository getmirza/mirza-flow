package app.getmirza.qalam

/**
 * New words over the air for any text of the app (owner, 29 Dec 2026: every text is fixed without an app update): the
 * signed settings say «this text» → «that text», and every text the person reads passes [of] on its way out of [tr].
 * A text is named by the words it has now, not by a key, so nothing has to be prepared in the code beforehand, and a
 * version that brings better words of its own is not touched by a line meant for the old ones.
 *
 * A text with a changing part is named with `{1}`, `{2}`… in its place, in the order they stand:
 * "نسخه‌ی {1} آماده است" → "{1} رسید". The new text may leave a part out or move it, never ask for one that is not there.
 *
 * Memory only and one hash look-up a text; with no words from the server, not even that. keyboard/REMOTE_CONFIG.md.
 */
object RemoteWords {
    /** The longest text taken, old or new, in letters (the longest of the app are the notes of the privacy page). */
    const val MAX_TEXT = 1_500
    const val MAX_WORDS = 400
    /** A text with changing parts must still be recognised: at least this many letters of its own. */
    const val MIN_OWN = 4

    private class Template(val own: List<String>, val now: String)
    private class Table(val exact: Map<String, String>, val templates: List<Template>)

    private val hole = Regex("\\{(\\d)\\}")

    @Volatile private var table: Table? = null

    /** The words in use now. */
    @Volatile var words: Map<String, String> = emptyMap()
        set(value) {
            field = value
            val (templates, exact) = value.entries.partition { hole.containsMatchIn(it.key) }
            table = if (value.isEmpty()) null else Table(exact.associate { it.key to it.value }, templates.map { Template(it.key.split(hole), it.value) }
                // The line that says most about the text comes first, in whatever order the lines were read.
                .sortedWith(compareByDescending<Template> { t -> t.own.sumOf { it.length } }.thenBy { it.own.joinToString("{}") }))
        }

    /** [text] as the server words it, or as it is. */
    fun of(text: String): String {
        val t = table ?: return text
        t.exact[text]?.let { return it }
        for (template in t.templates) fill(template, text)?.let { return it }
        return text
    }

    private fun fill(t: Template, text: String): String? {
        val first = t.own.first()
        val last = t.own.last()
        if (text.length < first.length + last.length || !text.startsWith(first) || !text.endsWith(last)) return null
        val end = text.length - last.length
        var at = first.length
        val parts = ArrayList<String>()
        for (own in t.own.subList(1, t.own.size - 1)) {
            val next = text.indexOf(own, at)
            if (next < 0 || next + own.length > end) return null
            parts += text.substring(at, next)
            at = next + own.length
        }
        parts += text.substring(at, end)
        return hole.replace(t.now) { parts[it.groupValues[1].toInt() - 1] }
    }

    /**
     * The lines of [raw] that can be used. A line is left out by itself: blank or too long, the same text twice,
     * parts that are not numbered 1, 2, … or stand side by side, too few words of its own, a new text that asks for a
     * part the old one does not have.
     */
    fun good(raw: Map<String, Any?>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((was, value) in raw) {
            val now = value as? String ?: continue
            if (out.size == MAX_WORDS) break
            if (was.isBlank() || now.isBlank() || was == now || was.length > MAX_TEXT || now.length > MAX_TEXT) continue
            val holes = hole.findAll(was).map { it.groupValues[1].toInt() }.toList()
            if (holes != (1..holes.size).toList()) continue
            val own = was.split(hole)
            if (holes.isNotEmpty() && (own.sumOf { part -> part.count(Char::isLetter) } < MIN_OWN || own.drop(1).dropLast(1).any { it.isEmpty() })) continue
            if (hole.findAll(now).any { it.groupValues[1].toInt() !in holes }) continue
            out[was] = now
        }
        return out
    }
}
