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
    /** A slow editor: questions about the selection time out (null); text before and after the cursor still answer. */
    var nullSelection = false
    /** The app refuses deleteSurroundingText (returns false and changes nothing). */
    var failDeletes = false
    /** The app refuses setComposingRegion (returns false and changes nothing). */
    var failReplace = false
    /** The app refuses InputConnection.replaceText (returns false and changes nothing). */
    var failReplaceText = false
    /** The app refuses setSelection (returns false and changes nothing). */
    var failSelection = false
    /** The app puts a requested selection this many characters later (an editor that moves the range). */
    var selectionShift = 0
    /** The app refuses commitText (returns false and changes nothing). */
    var failCommit = false
    /** The app refuses setComposingText (returns false and changes nothing). */
    var failComposingText = false
    /**
     * The app reports its selection only when the selection or the composing region changed, as Android's own text
     * view does: an edit that leaves the cursor where it was sends no report.
     */
    var dropUnchangedReports = false
    private var lastReported: List<Int>? = null
    /** Runs when the keyboard opens a batch edit (an app that changes the selection meanwhile). */
    var onBeginBatch: (() -> Unit)? = null

    val selection: Pair<Int, Int> get() = selStart to selEnd
    val batchDepth: Int get() = batch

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
        val now = listOf(ns, ne, cs, ce)
        val unchanged = now == (lastReported ?: listOf(oldStart, oldEnd, cs, ce))
        lastReported = now
        if (dropUnchangedReports && unchanged) return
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

    /** How often the keyboard asked for exactly [n] characters before the cursor, per n. */
    val beforeReads = HashMap<Int, Int>()
    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? {
        beforeReads[n] = (beforeReads[n] ?: 0) + 1
        return if (nullReplies) null else value.substring(maxOf(0, selStart - n), selStart)
    }
    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = if (nullReplies) null else value.substring(selEnd, minOf(text.length, selEnd + n))
    override fun getSelectedText(flags: Int): CharSequence? = if (nullReplies || nullSelection) null else value.substring(selStart, selEnd)

    /** One coherent answer, as an Android 12+ text field gives it. */
    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): android.view.inputmethod.SurroundingText? {
        if (nullReplies || nullSelection) return null
        val from = maxOf(0, selStart - beforeLength)
        val to = minOf(text.length, selEnd + afterLength)
        return android.view.inputmethod.SurroundingText(value.substring(from, to), selStart - from, selEnd - from, from)
    }
    override fun getCursorCapsMode(reqModes: Int): Int = 0

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? = if (nullReplies || nullSelection) null else ExtractedText().apply {
        text = SpannableString(this@FakeField.text)
        startOffset = 0
        selectionStart = selStart
        selectionEnd = selEnd
    }

    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
        if (failComposingText) return false
        put(text, true, newCursorPosition); return true
    }
    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
        if (failCommit) return false
        put(text, false, newCursorPosition); return true
    }

    /** As a text view does it: exactly [start]–[end] is replaced, wherever the selection is. */
    override fun replaceText(start: Int, end: Int, text: CharSequence, newCursorPosition: Int, textAttribute: android.view.inputmethod.TextAttribute?): Boolean {
        if (failReplaceText || start < 0 || end > this.text.length || start > end) return false
        this.text.removeSpan(composing)
        this.text.replace(start, end, text)
        val at = if (newCursorPosition > 0) start + text.length + newCursorPosition - 1 else start + newCursorPosition
        move(at.coerceIn(0, this.text.length))
        return true
    }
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

    override fun setSelection(start: Int, end: Int): Boolean {
        if (failSelection) return false
        move((start + selectionShift).coerceIn(0, text.length), (end + selectionShift).coerceIn(0, text.length)); return true
    }

    override fun beginBatchEdit(): Boolean {
        onBeginBatch?.let { onBeginBatch = null; it() }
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

    /** The editor actions the keyboard asked for (send, go, done), in order, whether the editor took them or not. */
    val editorActions = mutableListOf<Int>()
    /** The editor actions the editor took: [refuseActions] off. */
    val acceptedActions = mutableListOf<Int>()
    /** The editor refuses every editor action (returns false), as a dead or busy editor does. */
    var refuseActions = false
    override fun performEditorAction(editorAction: Int): Boolean {
        editorActions += editorAction
        if (refuseActions) return false
        acceptedActions += editorAction
        return super.performEditorAction(editorAction)
    }

    override fun clearMetaKeyStates(states: Int): Boolean = true
    override fun requestCursorUpdates(cursorUpdateMode: Int): Boolean = false
}
