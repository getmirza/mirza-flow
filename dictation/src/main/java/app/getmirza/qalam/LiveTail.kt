package app.getmirza.qalam

import android.widget.TextView

/**
 * Shows only the last [lines] lines of [text]: as the sentence grows, earlier lines move up and out
 * and the newest words stay in view. The view must be laid out to know where lines break; until
 * then the whole text is set and trimmed on the next layout pass.
 */
fun TextView.showTail(text: CharSequence, lines: Int = 3) {
    this.text = text
    post {
        val layout = layout ?: return@post
        if (this.text !== text && this.text.toString() != text.toString()) return@post // a newer update won
        if (layout.lineCount > lines) {
            this.text = text.subSequence(layout.getLineStart(layout.lineCount - lines), text.length)
        }
    }
}
