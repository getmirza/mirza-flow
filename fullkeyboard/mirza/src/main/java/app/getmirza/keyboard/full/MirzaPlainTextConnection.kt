package app.getmirza.keyboard.full

import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.TextAttribute

/**
 * Owner, 22 and 26 Dec 2026 (Bank Melli's app): the page keeps every composing update beside the one before it, so each
 * key wrote the whole word again. Such an app only ever gets finished text. The keyboard goes on composing a word as
 * always (suggestions, correction, swipe); here each update becomes the smallest plain edit: the new letters, or a
 * delete and the new letters. A swiped word arrives whole, once.
 */
class MirzaPlainTextConnection(private val app: InputConnection) : InputConnectionWrapper(app, true) {
    /** The word the keyboard takes to be composing: it stands in the field as plain text, [after] of it past the cursor. */
    private var word = ""
    private var after = 0

    private fun write(text: CharSequence, newCursorPosition: Int): Boolean {
        val new = text.toString()
        var same = if (after == 0) word.commonPrefixWith(new).length else 0
        val before = word.length - after
        var gone = before - same
        // Nothing is deleted on trust: the field must still hold the word where it was written.
        if ((gone > 0 || after > 0) && app.getTextBeforeCursor(before, 0)?.toString() != word.substring(0, before)) {
            gone = 0
            after = 0
            same = word.commonPrefixWith(new).length
        }
        if (gone == 0 && after == 0) {
            return same == new.length || app.commitText(new.substring(same), newCursorPosition)
        }
        app.beginBatchEdit()
        val done = app.deleteSurroundingText(gone, after) &&
            (same == new.length || app.commitText(new.substring(same), newCursorPosition))
        app.endBatchEdit()
        after = 0
        return done
    }

    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean =
        write(text, newCursorPosition).also { word = text.toString() }

    override fun setComposingText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean =
        setComposingText(text, newCursorPosition)

    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
        if (word.isEmpty()) return app.commitText(text, newCursorPosition)
        return write(text, newCursorPosition).also { forget() }
    }

    override fun commitText(text: CharSequence, newCursorPosition: Int, textAttribute: TextAttribute?): Boolean =
        commitText(text, newCursorPosition)

    /** The keyboard takes up a word already in the field (backspace into it, a tap in it): read it, mark nothing. */
    override fun setComposingRegion(start: Int, end: Int): Boolean {
        forget()
        val now = app.getExtractedText(ExtractedTextRequest(), 0) ?: return false
        val cursor = now.startOffset + now.selectionEnd
        val from = minOf(start, end)
        val to = maxOf(start, end)
        if (cursor !in from..to) return false
        val head = app.getTextBeforeCursor(cursor - from, 0) ?: return false
        val tail = app.getTextAfterCursor(to - cursor, 0) ?: return false
        word = head.toString() + tail
        after = tail.length
        return true
    }

    override fun setComposingRegion(start: Int, end: Int, textAttribute: TextAttribute?): Boolean =
        setComposingRegion(start, end)

    override fun finishComposingText(): Boolean {
        forget()
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        forget()
        return app.deleteSurroundingText(beforeLength, afterLength)
    }

    private fun forget() {
        word = ""
        after = 0
    }
}
