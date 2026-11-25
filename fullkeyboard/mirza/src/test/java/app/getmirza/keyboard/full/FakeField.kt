package app.getmirza.keyboard.full

import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.UnderlineSpan
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.CorrectionInfo
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.widget.TextView

/**
 * A text field for keyboard tests: text, cursor and composing word, and the selection reports an app sends back to
 * the keyboard after each edit (posted to the main thread, as on a phone). Written after the engine's own
 * TestInputConnection (ime/app/src/test).
 */
class FakeField(private val ime: InputMethodService) : BaseInputConnection(TextView(ime.applicationContext), false) {
    private val text = SpannableStringBuilder()
    private val composing = UnderlineSpan()
    private val main = Handler(Looper.getMainLooper())
    private var selStart = 0
    private var selEnd = 0
    private var batch = 0
    private var batchStart: IntArray? = null

    /** The app has not sent its cursor reports yet ([releaseReports] sends them), as on a busy phone. */
    var holdReports = false
    private val held = mutableListOf<Runnable>()
    /** The app answers no question about its text (some apps, a dead connection): every read gives null. */
    var nullReplies = false
    /** The app refuses deleteSurroundingText (returns false and changes nothing). */
    var failDeletes = false
    /** The app refuses setComposingRegion (returns false and changes nothing). */
    var failReplace = false

    fun releaseReports() { holdReports = false; held.forEach { main.post(it) }; held.clear() }

    /** The app itself puts [newText] in the field with the cursor at [cursor] (a chat app clearing after send, a sync). */
    fun appReplace(newText: String, cursor: Int = newText.length) {
        text.clear(); text.append(newText)
        move(cursor)
    }

    val value: String get() = text.toString()
    val cursor: Int get() = selEnd

    /** The part of the text being composed (the word under construction), or "" when none. */
    val composingText: String get() {
        val s = text.getSpanStart(composing)
        return if (s < 0) "" else text.subSequence(s, text.getSpanEnd(composing)).toString()
    }

    private fun composed(): IntArray {
        val s = text.getSpanStart(composing)
        return if (s < 0) intArrayOf(selEnd, selEnd) else intArrayOf(s, text.getSpanEnd(composing))
    }

    private fun report(oldStart: Int, oldEnd: Int) {
        if (batch > 0) return
        val (cs, ce) = composed().let { if (text.getSpanStart(composing) < 0) intArrayOf(-1, -1) else it }
        val ns = selStart
        val ne = selEnd
        val r = Runnable { ime.onUpdateSelection(oldStart, oldEnd, ns, ne, cs, ce) }
        if (holdReports) held += r else main.post(r)
    }

    private fun move(newStart: Int, newEnd: Int = newStart) {
        val os = selStart
        val oe = selEnd
        selStart = newStart
        selEnd = newEnd
        report(os, oe)
    }

    private fun put(value: CharSequence, asComposing: Boolean, newCursor: Int) {
        val range = if (selStart != selEnd) intArrayOf(selStart, selEnd) else composed()
        text.replace(range[0], range[1], value)
        text.removeSpan(composing)
        if (asComposing) text.setSpan(composing, range[0], range[0] + value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val at = if (newCursor > 0) range[0] + value.length + newCursor - 1 else range[0] + newCursor
        move(at.coerceIn(0, text.length))
    }

    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = if (nullReplies) null else value.substring(maxOf(0, selStart - n), selStart)
    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = if (nullReplies) null else value.substring(selEnd, minOf(text.length, selEnd + n))
    override fun getSelectedText(flags: Int): CharSequence? = if (nullReplies) null else value.substring(selStart, selEnd)

    /** One coherent answer, as an Android 12+ text field gives it. */
    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): android.view.inputmethod.SurroundingText? {
        if (nullReplies) return null
        val from = maxOf(0, selStart - beforeLength)
        val to = minOf(text.length, selEnd + afterLength)
        return android.view.inputmethod.SurroundingText(value.substring(from, to), selStart - from, selEnd - from, from)
    }
    override fun getCursorCapsMode(reqModes: Int): Int = 0

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = if (nullReplies) null else ExtractedText().apply {
        text = SpannableString(this@FakeField.text)
        startOffset = 0
        selectionStart = selStart
        selectionEnd = selEnd
    }

    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean { put(text, true, newCursorPosition); return true }
    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean { put(text, false, newCursorPosition); return true }
    override fun commitCorrection(correctionInfo: CorrectionInfo?): Boolean = true

    override fun setComposingRegion(start: Int, end: Int): Boolean {
        if (failReplace) return false
        text.removeSpan(composing)
        text.setSpan(composing, start.coerceIn(0, text.length), end.coerceIn(0, text.length), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        move(selStart, selEnd)
        return true
    }

    override fun finishComposingText(): Boolean { text.removeSpan(composing); move(selStart, selEnd); return true }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        if (failDeletes) return false
        val start = maxOf(0, selStart - beforeLength)
        text.delete(selEnd, minOf(text.length, selEnd + afterLength))
        text.delete(start, selStart)
        move(start)
        return true
    }

    override fun setSelection(start: Int, end: Int): Boolean { move(start, end); return true }

    override fun beginBatchEdit(): Boolean {
        if (batch++ == 0) batchStart = intArrayOf(selStart, selEnd)
        return true
    }

    override fun endBatchEdit(): Boolean {
        if (batch == 0) return true
        if (--batch == 0) batchStart?.let { report(it[0], it[1]) }
        return true
    }

    /** Every key the keyboard sent as a key event (on release), in order; the cursor keys are the app's to apply. */
    val sentKeys = mutableListOf<Int>()

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_UP) return true
        sentKeys += event.keyCode
        when (event.keyCode) {
            KeyEvent.KEYCODE_DEL -> if (selStart != selEnd) {
                text.delete(selStart, selEnd); move(selStart)
            } else if (selStart > 0) {
                val n = Character.charCount(Character.codePointBefore(text, selStart))
                text.delete(selStart - n, selStart); move(selStart - n)
            }
            KeyEvent.KEYCODE_ENTER -> commitText("\n", 1)
            KeyEvent.KEYCODE_SPACE -> commitText(" ", 1)
        }
        return true
    }

    override fun clearMetaKeyStates(states: Int): Boolean = true
    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean = false
}
