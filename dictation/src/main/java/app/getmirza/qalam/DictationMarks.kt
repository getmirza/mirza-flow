package app.getmirza.qalam

/**
 * Takes out the sentence marks of a dictation that are extra whatever the sentence means (Trello «نقطه و ویرگول زائد
 * دیکته», 21 Dec 2026): the recogniser puts «.» or «،» at a pause by itself, so two pieces of one dictation can meet
 * with two marks, and a piece can start with one.
 *
 * - Marks that follow each other, with or without spaces between them, become one: the sentence end («.», «؟», «!»)
 *   stays before a comma, and «؟» or «!» before a full stop. «؟!» stays.
 * - A mark before the first word is not written.
 *
 * One mark between two words or at the end always stays: only the meaning says whether it is right, and that is the
 * cleanup's work. Left as they are too: three dots, a mark with a letter or digit right after it (numbers, addresses,
 * «.net»), the dot of a Latin short form before another mark («etc.,»), a text of marks only, and marks on two lines.
 * A mark said as a voice command is not text and never comes here ([VoiceCommandRunner]).
 */
object DictationMarks {
    private const val MARKS = ".،,؟?!"

    /** [removed]: how many marks were taken out; a count for the events, never the text. */
    data class Result(val text: String, val removed: Int)

    fun tidy(text: String): Result {
        if (text.all { it in MARKS || it.isWhitespace() }) return Result(text, 0)
        val out = StringBuilder(text.length)
        var removed = 0
        var i = 0
        while (i < text.length) {
            if (text[i] !in MARKS) { out.append(text[i++]); continue }
            var end = i + 1
            while (true) {
                var next = end
                while (next < text.length && text[next] == ' ') next++
                if (next < text.length && text[next] in MARKS) end = next + 1 else break
            }
            val run = text.substring(i, end)
            val marks = run.filter { it != ' ' }
            val shortForm = run[0] == '.' && out.lastOrNull().let { it != null && (it in 'A'..'Z' || it in 'a'..'z') } && marks.any { it != '.' }
            when {
                "..." in run || text.getOrNull(end)?.isLetterOrDigit() == true -> out.append(run)
                shortForm -> { out.append('.'); i++; continue }
                out.isBlank() -> {
                    removed += marks.length
                    while (end < text.length && text[end] == ' ') end++
                }
                else -> {
                    val ends = marks.filter { it != '،' && it != ',' }
                    val kept = when {
                        ends.isEmpty() -> marks.take(1)
                        ends.all { it == '.' } -> "."
                        else -> ends.filter { it != '.' }.toList().distinct().joinToString("")
                    }
                    out.append(kept)
                    removed += marks.length - kept.length
                }
            }
            i = end
        }
        return Result(out.toString(), removed)
    }
}
