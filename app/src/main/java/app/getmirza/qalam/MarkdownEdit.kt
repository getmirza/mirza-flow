package app.getmirza.qalam

/**
 * The text logic of the editor (plan §5.7), with no Android in it so it is tested on its own.
 *
 * The file keeps simple Markdown: `## ` a heading, `- ` a list item, `- [ ] ` / `- [x] ` a checklist item, `**…**`
 * bold. The buttons mark or unmark only the line(s) or the words they are on; [styles] says where to draw what, so
 * the page shows a big heading, a dot, a box and bold letters instead of `#`, `-` and `*`.
 */
object MarkdownEdit {
    /** The text and the selection ([start] == [end] is a cursor). */
    data class Edit(val text: String, val start: Int, val end: Int = start)

    enum class Line(val prefix: String) { HEADING("## "), BULLET("- "), CHECK("- [ ] "), CHECKED("- [x] ") }

    enum class Kind { HEADING, BULLET, CHECK, CHECKED, BOLD }

    /**
     * Where a style goes. For a line kind: [start]..[end] is the whole line and [markStart]..[markEnd] the mark at
     * its start. For bold: [start]..[end] includes both `**`, [markStart]..[markEnd] is the opening one.
     */
    data class Style(val kind: Kind, val start: Int, val end: Int, val markStart: Int, val markEnd: Int)

    /** The prefix a line starts with, longest first (a checklist item also starts with "- "). */
    private fun prefixOf(line: String): Line? = when {
        line.startsWith(Line.CHECKED.prefix) || line.startsWith("- [X] ") -> Line.CHECKED
        line.startsWith(Line.CHECK.prefix) -> Line.CHECK
        line.startsWith(Line.BULLET.prefix) -> Line.BULLET
        line.startsWith("# ") || line.startsWith("## ") || line.startsWith("### ") -> Line.HEADING
        else -> null
    }

    private fun prefixLength(line: String, kind: Line?): Int = when (kind) {
        null -> 0
        Line.HEADING -> line.indexOf(' ') + 1
        else -> kind.prefix.length
    }

    /**
     * Heading, list or checklist on the line(s) of the selection. Heading and list turn off when every line already
     * has them; the checklist goes: none → empty box → ticked → none. A line is one kind at a time.
     */
    fun toggleLine(edit: Edit, line: Line): Edit {
        val text = edit.text
        val from = text.lastIndexOf('\n', (minOf(edit.start, edit.end) - 1).coerceAtLeast(-1)).let { if (it < 0) 0 else it + 1 }
        val lastEnd = text.indexOf('\n', maxOf(edit.start, edit.end)).let { if (it < 0) text.length else it }
        val lines = text.substring(from, lastEnd).split('\n')
        val kinds = lines.map { prefixOf(it) }
        val allHave = kinds.all { it == line }
        fun target(k: Line?): Line? = when (line) {
            Line.CHECK, Line.CHECKED -> when (k) { Line.CHECK -> Line.CHECKED; Line.CHECKED -> null; else -> Line.CHECK }
            else -> if (allHave) null else line
        }
        var startShift = 0
        var endShift = 0
        var offset = from
        val out = StringBuilder()
        lines.forEachIndexed { i, l ->
            val old = prefixLength(l, kinds[i])
            val newKind = target(kinds[i])
            val newPrefix = newKind?.prefix.orEmpty()
            val delta = newPrefix.length - old
            if (offset <= edit.start) startShift += delta
            if (offset <= edit.end) endShift += delta
            out.append(newPrefix).append(l.substring(old))
            if (i < lines.lastIndex) out.append('\n')
            offset += l.length + 1
        }
        val newText = text.substring(0, from) + out + text.substring(lastEnd)
        return Edit(newText, (edit.start + startShift).coerceIn(0, newText.length), (edit.end + endShift).coerceIn(0, newText.length))
    }

    /** Bold on the selection, or on the word under the cursor; already bold → plain again. */
    fun toggleBold(edit: Edit): Edit {
        val text = edit.text
        var a = minOf(edit.start, edit.end)
        var b = maxOf(edit.start, edit.end)
        if (a == b) {
            while (a > 0 && !text[a - 1].isWhitespace()) a--
            while (b < text.length && !text[b].isWhitespace()) b++
            if (a == b) return edit
        }
        // Already wrapped (the selection is inside the marks, or includes them).
        if (a >= 2 && b + 2 <= text.length && text.startsWith("**", a - 2) && text.startsWith("**", b)) {
            val newText = text.substring(0, a - 2) + text.substring(a, b) + text.substring(b + 2)
            return Edit(newText, a - 2, b - 2)
        }
        val inner = text.substring(a, b)
        if (inner.length >= 4 && inner.startsWith("**") && inner.endsWith("**")) {
            val newText = text.substring(0, a) + inner.substring(2, inner.length - 2) + text.substring(b)
            return Edit(newText, a, b - 4)
        }
        val newText = text.substring(0, a) + "**" + inner + "**" + text.substring(b)
        return Edit(newText, a + 2, b + 2)
    }

    private val BOX = Regex("(?m)^- \\[( |x|X)\\] ")

    /**
     * The text for a page that draws Markdown without checklists (the output page): a checklist item keeps its list
     * line and shows a box, ☐ or ☑, instead of «[ ]» or «[x]». Only the drawing changes; the file keeps the marks.
     */
    fun forReading(text: String): String =
        BOX.replace(text) { if (it.groupValues[1] == " ") "- ☐ " else "- ☑ " }

    private val BOLD = Regex("\\*\\*(?=\\S)(.+?)(?<=\\S)\\*\\*")

    /** Where to draw headings, dots, boxes and bold, with the marks to hide. */
    fun styles(text: String): List<Style> {
        val out = ArrayList<Style>()
        var lineStart = 0
        for (line in text.split('\n')) {
            val kind = prefixOf(line)
            if (kind != null) {
                val len = prefixLength(line, kind)
                val k = when (kind) {
                    Line.HEADING -> Kind.HEADING
                    Line.BULLET -> Kind.BULLET
                    Line.CHECK -> Kind.CHECK
                    Line.CHECKED -> Kind.CHECKED
                }
                out += Style(k, lineStart, lineStart + line.length, lineStart, lineStart + len)
            }
            BOLD.findAll(line).forEach { m ->
                out += Style(Kind.BOLD, lineStart + m.range.first, lineStart + m.range.last + 1, lineStart + m.range.first, lineStart + m.range.first + 2)
            }
            lineStart += line.length + 1
        }
        return out
    }
}
