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
    /** The app has no surrounding-text read (null), as every field before Android 12: the extracted text still answers. */
    var noSurroundingText = false
    /** The app refuses deleteSurroundingText (returns false and changes nothing). */
    var failDeletes = false
    /** The app refuses setComposingRegion (returns false and changes nothing). */
    var failReplace = false
    /** The app answers InputConnection.replaceText with true and changes nothing (Chrome on Android 15, emulator). */
    var ignoreReplaceText = false
    /** The app refuses InputConnection.replaceText (returns false and changes nothing). */
    var failReplaceText = false
    /** The app refuses setSelection (returns false and changes nothing). */
    var failSelection = false
    /** The app puts a requested selection this many characters later (an editor that moves the range). */
    var selectionShift = 0
    /** The app refuses commitText (returns false and changes nothing). */
    var failCommit = false
    /** The app shares its text only from this offset on (a slice of a long text, ExtractedText.startOffset > 0). */
    var extractedFrom = 0
    /** The app shares only its first this many characters in the extracted and surrounding text (a clipped read). */
    var readLimit = Int.MAX_VALUE
    /** How often the keyboard read the extracted text. */
    var extractedReads = 0
    /**
     * Edits made inside a batch are queued and applied only when the batch closes, and reads answer the text as it was
     * (as Compose's text fields do, V2 review 2 A). Each queued edit reports success.
     */
    var deferEdits = false
    private val queued = mutableListOf<() -> Unit>()
    /**
     * With [deferEdits]: a batch's edits are applied only after one more read once it closed, and that read still
     * answers the old text (an older Compose field with value/onValueChange applies them on a later frame).
     */
    var applyAfterRead = false
    private val late = mutableListOf<() -> Unit>()

    /** Applies the edits held back by [applyAfterRead], after the read that returned [answer]. */
    /** Each read of the field takes this long, as a busy app answers (F2 speed guard). */
    var readDelayMs = 0L

    /** Every read of the field's text (before or around the cursor, extracted), counted (F2 speed guard). */
    var reads = 0

    private fun <T> afterRead(answer: T): T {
        reads++
        if (readDelayMs > 0) Thread.sleep(readDelayMs)
        if (late.isNotEmpty()) {
            val ops = late.toList(); late.clear()
            val (s0, e0) = selStart to selEnd
            batch = 1; ops.forEach { it() }; batch = 0
            report(s0, e0)
        }
        return answer
    }
    /** Characters of the surrounding text after the cursor the app shares at most (a clipped Android 12+ read). */
    var surroundingAfterLimit = Int.MAX_VALUE
    /** The app writes a no-break space for each space it is given (a WebView field that normalises its text). */
    var nbspSpaces = false

    private fun edit(op: () -> Boolean): Boolean {
        if (deferEdits && batch > 0) { queued += { op() }; return true }
        return op()
    }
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

    /** The app never sends the reports it held: it tells only the newest state, as a busy app does. */
    fun dropHeldReports() { holdReports = false; held.clear() }

    /** The app sends one report for all the edits it held: the newest state only (as a Compose field may). */
    fun releaseNewestOnly() { holdReports = false; held.lastOrNull()?.let { main.post(it) }; held.clear() }

    /** What the app pastes when the keyboard asks it to paste (null: nothing happens). */
    var pasteText: String? = null
    /** Every menu action the keyboard asked the app for (select all, copy, cut, paste), in order. */
    val menuActions = mutableListOf<Int>()
    override fun performContextMenuAction(id: Int): Boolean {
        menuActions += id
        val pasted = pasteText
        if (id == android.R.id.paste && pasted != null) {
            text.replace(selStart, selEnd, pasted)
            move(selStart + pasted.length)
        }
        return true
    }

    /** Reports the app has not sent yet (with [holdReports]). */
    val heldReports: Int get() = held.size

    /** The app sends its [count] oldest held reports now and keeps holding the later ones (a busy app, spec س۲). */
    fun releaseOldest(count: Int) = repeat(minOf(count, held.size)) { main.post(held.removeAt(0)) }

    /** The app itself puts [newText] in the field with the cursor at [cursor] (a chat app clearing after send, a sync). */
    fun appReplace(newText: String, cursor: Int = newText.length) {
        text.clear(); text.append(newText)
        move(cursor)
    }

    val value: String get() = text.toString()
    val cursor: Int get() = selEnd

    /** The spans of [type] the keyboard left in the text, each with the text it covers (spec م۷). */
    fun <T> spans(type: Class<T>): List<Pair<String, T>> =
        text.getSpans(0, text.length, type).map { text.substring(text.getSpanStart(it), text.getSpanEnd(it)) to it }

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
        val range = if (selStart != selEnd) intArrayOf(minOf(selStart, selEnd), maxOf(selStart, selEnd)) else composed()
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
        val lo = minOf(selStart, selEnd) // a reversed selection reads as Android's BaseInputConnection reads it
        return afterRead(if (nullReplies) null else value.substring(maxOf(0, lo - n), lo))
    }
    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? =
        if (nullReplies) null else maxOf(selStart, selEnd).let { hi -> value.substring(hi, minOf(text.length, hi + n)) }
    override fun getSelectedText(flags: Int): CharSequence? = if (nullReplies || nullSelection) null else value.substring(minOf(selStart, selEnd), maxOf(selStart, selEnd))

    /** One coherent answer, as an Android 12+ text field gives it. */
    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): android.view.inputmethod.SurroundingText? {
        reads++
        if (nullReplies || nullSelection || noSurroundingText) return null
        val from = maxOf(0, selStart - beforeLength)
        val to = minOf(text.length, selEnd + minOf(afterLength, surroundingAfterLimit), maxOf(readLimit, selEnd))
        return android.view.inputmethod.SurroundingText(value.substring(from, to), selStart - from, selEnd - from, from)
    }
    /** What the app answers when asked whether a capital letter is due at the cursor (0: none). */
    var capsMode = 0

    override fun getCursorCapsMode(reqModes: Int): Int = capsMode

    override fun getExtractedText(request: ExtractedTextRequest?, flags: Int): ExtractedText? {
        extractedReads++
        if (nullReplies || nullSelection) return null
        val from = extractedFrom.coerceIn(0, text.length)
        return afterRead(ExtractedText().apply {
            text = SpannableString(this@FakeField.text.subSequence(from, maxOf(from, minOf(this@FakeField.text.length, readLimit, from + (request?.hintMaxChars?.takeIf { it > 0 } ?: Int.MAX_VALUE)))))
            startOffset = from
            selectionStart = selStart - from
            selectionEnd = selEnd - from
        })
    }

    private fun normal(t: CharSequence): CharSequence = if (nbspSpaces) t.toString().replace(' ', '\u00A0') else t

    override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean = edit {
        if (failComposingText) false else { put(normal(text), true, newCursorPosition); true }
    }
    override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
        commits++
        if (isBracketCommit(text)) bracketCommits++
        if (holdBracketCommits && isBracketCommit(text)) { heldCommits += { put(normal(mirrored(text)), false, newCursorPosition) }; return true }
        return edit {
            if (failCommit) false else { put(normal(mirrored(text)), false, newCursorPosition); true }
        }
    }

    /**
     * An app that mirrors a bracket right after it is committed (Telegram and Bale, owner's phone, 12 Dec 2026, test build
     * alpha14): a commit of one bracket (or one bracket and a space) after a right-to-left letter in the same paragraph is
     * stored as the other bracket of its pair. At the start of a line, or after only neutral characters, it is kept.
     */
    var mirrorBrackets = false
    /** With [mirrorBrackets]: the app mirrors one bracket only, then no more (it does not mirror the keyboard's correction). */
    var mirrorOnce = false
    /** With [mirrorBrackets]: the app mirrors a bracket also when a direction mark (U+200F) is committed with it. */
    var mirrorMarkedBrackets = false
    /** Every commitText call, and those whose text holds a bracket (the call counts of a field that does not mirror). */
    var commits = 0
    var bracketCommits = 0
    /**
     * The app takes a commit of a bracket and applies it only at [releaseHeldCommits]; every read until then answers the
     * text before it (review of 2aae5827: a field that applies an edit on a later frame, whatever it is asked meanwhile).
     */
    var holdBracketCommits = false
    private val heldCommits = mutableListOf<() -> Unit>()
    fun releaseHeldCommits() { holdBracketCommits = false; heldCommits.toList().also { heldCommits.clear() }.forEach { it() } }
    /** Every deleteSurroundingText call. */
    var deletes = 0

    private fun isBracketCommit(t: CharSequence) = t.any { it in MIRROR }

    private fun mirrored(t: CharSequence): CharSequence {
        if (!mirrorBrackets || t.isEmpty() || t[0] !in MIRROR || (t.length > 1 && t.substring(1).any { !it.isWhitespace() && !(mirrorMarkedBrackets && it == '\u200F') })) return t
        val at = if (selStart != selEnd) minOf(selStart, selEnd) else composed()[0]
        var i = at
        var rtl = false
        while (i > 0 && text[i - 1] != '\n') {
            val d = Character.getDirectionality(text[i - 1])
            if (Character.isLetter(text[i - 1]) && (d == Character.DIRECTIONALITY_RIGHT_TO_LEFT || d == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC)) { rtl = true; break }
            i--
        }
        if (!rtl) return t
        if (mirrorOnce) mirrorBrackets = false
        return "${MIRROR.getValue(t[0])}${t.substring(1)}"
    }

    private companion object {
        val MIRROR = mapOf('(' to ')', ')' to '(', '[' to ']', ']' to '[', '{' to '}', '}' to '{', '<' to '>', '>' to '<', '\u00AB' to '\u00BB', '\u00BB' to '\u00AB')
    }

    /** As a text view does it: exactly [start]–[end] is replaced, wherever the selection is. */
    override fun replaceText(start: Int, end: Int, text: CharSequence, newCursorPosition: Int, textAttribute: android.view.inputmethod.TextAttribute?): Boolean =
        if (ignoreReplaceText) true else edit { doReplaceText(start, end, normal(text), newCursorPosition) }

    private fun doReplaceText(start: Int, end: Int, text: CharSequence, newCursorPosition: Int): Boolean {
        if (failReplaceText || start < 0 || end > this.text.length || start > end) return false
        this.text.removeSpan(composing)
        this.text.replace(start, end, text)
        val at = if (newCursorPosition > 0) start + text.length + newCursorPosition - 1 else start + newCursorPosition
        move(at.coerceIn(0, this.text.length))
        return true
    }
    override fun commitCorrection(correctionInfo: CorrectionInfo?): Boolean = true

    override fun setComposingRegion(start: Int, end: Int): Boolean = edit { doSetComposingRegion(start, end) }

    private fun doSetComposingRegion(start: Int, end: Int): Boolean {
        if (failReplace) return false
        text.removeSpan(composing)
        text.setSpan(composing, start.coerceIn(0, text.length), end.coerceIn(0, text.length), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        move(selStart, selEnd)
        return true
    }

    override fun finishComposingText(): Boolean = edit { text.removeSpan(composing); move(selStart, selEnd); true }

    /** How many characters before the cursor the keyboard asked to delete, over all its deletes. */
    var deletedBefore = 0
    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean { deletes++; deletedBefore += beforeLength; return edit { doDelete(beforeLength, afterLength) } }

    private fun doDelete(beforeLength: Int, afterLength: Int): Boolean {
        if (failDeletes) return false
        val start = maxOf(0, selStart - beforeLength)
        text.delete(selEnd, minOf(text.length, selEnd + afterLength))
        text.delete(start, selStart)
        move(start)
        return true
    }

    override fun setSelection(start: Int, end: Int): Boolean = edit {
        if (failSelection) false
        else { move((start + selectionShift).coerceIn(0, text.length), (end + selectionShift).coerceIn(0, text.length)); true }
    }

    override fun beginBatchEdit(): Boolean {
        onBeginBatch?.let { onBeginBatch = null; it() }
        if (batch++ == 0) batchStart = intArrayOf(selStart, selEnd)
        return true
    }

    override fun endBatchEdit(): Boolean {
        if (batch == 0) return true
        if (--batch == 0) {
            // One report with the final state, as Compose sends it once the queued edits are applied.
            val ops = queued.toList(); queued.clear()
            if (applyAfterRead) { late += ops; return true }
            batch = 1; ops.forEach { it() }; batch = 0
            batchStart?.let { report(it[0], it[1]) }
        }
        return true
    }

    /** Every key the keyboard sent as a key event (on release), in order; the cursor keys are the app's to apply. */
    val sentKeys = mutableListOf<Int>()

    /** Every key-down event the keyboard sent, whole (key code and meta state: Ctrl, Alt, Shift). */
    val keyDowns = mutableListOf<KeyEvent>()
    /** Every key-up event the keyboard sent, whole. */
    val keyUps = mutableListOf<KeyEvent>()

    /** A Shift key is down (sent as its own key event). */
    private var shiftHeld = false

    override fun sendKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) keyDowns += event
        if (event.action == KeyEvent.ACTION_UP) keyUps += event
        if (event.keyCode == KeyEvent.KEYCODE_SHIFT_LEFT) shiftHeld = event.action == KeyEvent.ACTION_DOWN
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
            // An editor's arrow keys up and down: one line, the same place in it, or the start or end of the text.
            // With Shift (held as a key or in the event) the selection's moving end goes and its anchor stays.
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                val v = text.toString()
                val selecting = event.isShiftPressed || shiftHeld
                val from = if (selecting) selEnd else selStart
                val lineStart = v.lastIndexOf('\n', from - 1) + 1
                val column = from - lineStart
                val to = if (event.keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                    if (lineStart == 0) 0 else {
                        val prevStart = v.lastIndexOf('\n', lineStart - 2) + 1
                        minOf(prevStart + column, lineStart - 1)
                    }
                } else {
                    val lineEnd = v.indexOf('\n', from).let { if (it < 0) v.length else it }
                    if (lineEnd == v.length) v.length else {
                        val nextEnd = v.indexOf('\n', lineEnd + 1).let { if (it < 0) v.length else it }
                        minOf(lineEnd + 1 + column, nextEnd)
                    }
                }
                if (selecting) move(selStart, to) else move(to)
            }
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
