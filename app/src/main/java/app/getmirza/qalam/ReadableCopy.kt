package app.getmirza.qalam

/**
 * What «کپی همه» puts on the clipboard for an output (minutes, study notes, summary): the same text with the marks
 * that only mean something to the app taken off, so it reads well when pasted into a chat. A heading keeps its words
 * («### تصمیم‌ها» → «تصمیم‌ها»), a list item gets a bullet, a checklist item a box. Tables, bold and every word stay as
 * written; the file itself is never changed.
 */
object ReadableCopy {
    private val heading = Regex("^#{1,6}\\s+")
    private val item = Regex("^(\\s*)[-*+]\\s+(.*)$")
    private val box = Regex("^\\[( |x|X)]\\s+(.*)$")

    fun of(markdown: String): String = markdown.lines().joinToString("\n") { line -> readable(line) }

    private fun readable(line: String): String {
        if (heading.containsMatchIn(line)) return line.replace(heading, "")
        val m = item.matchEntire(line) ?: return line
        val (indent, rest) = m.destructured
        val checked = box.matchEntire(rest)
        return when {
            checked == null -> "$indent• $rest"
            checked.groupValues[1].isBlank() -> "$indent☐ ${checked.groupValues[2]}"
            else -> "$indent☑ ${checked.groupValues[2]}"
        }
    }
}
