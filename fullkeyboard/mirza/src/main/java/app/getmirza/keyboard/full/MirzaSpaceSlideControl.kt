package app.getmirza.keyboard.full

import android.view.inputmethod.InputConnection
import com.anysoftkeyboard.keyboards.views.AnyKeyboardView

/**
 * The cursor work of a space-bar slide (plan WP A7, review 1). When the slide starts, the line around the cursor is read
 * once; each step moves the cursor with setSelection to the next place on the screen ([MirzaCursorSlide]) and stops at
 * the line's start and end, so no arrow key can carry the focus to another field (finding 3). The field reads that
 * follow a cursor move (own-word records) wait until the slide's last place is reported, so a slide of many steps costs
 * one read, not one per step (finding 4).
 */
class MirzaSpaceSlideControl(
    private val connection: () -> InputConnection?,
    /** The selection start and end as the keyboard last heard them. */
    private val selection: () -> Pair<Int, Int>,
    /** Runs the reads a slide put off, once, after the slide's last place is reported. */
    private val catchUp: () -> Unit,
    /** The space press ended without its release (the slide cancelled it): what counts presses must know. */
    private val pressCancelled: () -> Unit = {},
    /** A step is about to move the cursor: reports after it are not late ones of earlier typing (س۲). */
    private val stepStarts: () -> Unit = {},
    /** The field takes several lines: only there do up and down move the cursor. */
    private val multiLine: () -> Boolean = { false },
) : AnyKeyboardView.MirzaSpaceSlide {
    /** A slide is going on. */
    var active = false
        private set
    private var slide: MirzaCursorSlide? = null
    private var lineStart = 0
    /** The last place the slide set, until the app reports it. */
    private var target: Int? = null
    private var targetReported = false
    /** A line move sent arrow keys: the line is read again before the next sideways step. */
    private var lineMoved = false
    /** A second finger touched (coordinator, 3 Dec, iPhone): the slide moves the end of a selection from [anchor]. */
    private var selecting = false
    private var anchor = 0
    /** The selection's moving end, as the slide last set it (null: unknown after a line move until read). */
    private var focus: Int? = null

    override fun onSpaceSlideStart(held: Boolean) {
        pressCancelled()
        active = true
        slide = null
        target = null
        targetReported = false
        lineMoved = false
        selecting = false
        focus = null
        readLine()
    }

    /** Where the cursor (or the selection's moving end) is now; an editor read only after a line move. */
    private fun placeNow(): Int? {
        focus?.let { return it }
        target?.let { return it }
        if (!lineMoved) return selection().second
        val et = runCatching { connection()?.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull() ?: return null
        val start = et.startOffset + et.selectionStart
        val end = et.startOffset + et.selectionEnd
        return if (selecting && end == anchor) start else end
    }

    override fun onSpaceSlideSelect() {
        if (!active || selecting) return
        anchor = placeNow() ?: return
        selecting = true
        focus = anchor
    }

    private fun readLine() {
        val ic = connection() ?: return
        if (selecting) return readLineAtFocus(ic)
        // A selection made backwards is reported start after end: the editor reads from its lower end (review, 3 Dec).
        val (selStart, selEnd) = selection().let { (a, b) -> minOf(a, b) to maxOf(a, b) }
        val before = runCatching { ic.getTextBeforeCursor(MirzaCursorSlide.WINDOW, 0) }.getOrNull() ?: return
        val selected = if (selEnd > selStart) runCatching { ic.getSelectedText(0) }.getOrNull() ?: "" else ""
        val after = runCatching { ic.getTextAfterCursor(MirzaCursorSlide.WINDOW, 0) }.getOrNull() ?: return
        val (line, at) = MirzaCursorSlide.line(before, selected.toString() + after)
        // Near the field start the text before the cursor is all of it; further on, the keyboard's own count, or after
        // a line move (not yet reported) the editor's.
        val cursor = when {
            before.length < MirzaCursorSlide.WINDOW -> before.length
            lineMoved -> runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull()
                ?.let { it.startOffset + it.selectionStart } ?: selStart
            else -> selStart
        }
        lineStart = cursor - at
        slide = MirzaCursorSlide(line, at)
    }

    /** The line around the selection's moving end, from one read of the editor's text. */
    private fun readLineAtFocus(ic: InputConnection) {
        val et = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull() ?: return
        val text = et.text ?: return
        val start = et.startOffset + et.selectionStart
        val end = et.startOffset + et.selectionEnd
        val at = (focus ?: if (end == anchor) start else end) - et.startOffset
        if (at < 0 || at > text.length) return
        val (line, inLine) = MirzaCursorSlide.line(
            text.subSequence(maxOf(0, at - MirzaCursorSlide.WINDOW), at),
            text.subSequence(at, minOf(text.length, at + MirzaCursorSlide.WINDOW)),
        )
        focus = at + et.startOffset
        lineStart = at + et.startOffset - inLine
        slide = MirzaCursorSlide(line, inLine)
    }

    /**
     * Owner, 29 Nov (Samsung: hold space, then move the cursor up and down too). The editor moves the cursor one line
     * on the screen with the arrow key. Only in a field of several lines, and never past the start or end of the text:
     * there the editor would pass the key on and the focus could go to another field.
     */
    override fun onSpaceSlideLine(up: Boolean) {
        if (!active || !multiLine()) return
        val ic = connection() ?: return
        if (selecting) return selectLine(ic, up)
        val edge = runCatching { if (up) ic.getTextBeforeCursor(1, 0) else ic.getTextAfterCursor(1, 0) }.getOrNull()
        if (edge.isNullOrEmpty()) return
        stepStarts()
        val code = if (up) android.view.KeyEvent.KEYCODE_DPAD_UP else android.view.KeyEvent.KEYCODE_DPAD_DOWN
        ic.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        ic.sendKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
        lineMoved = true
        slide = null
        target = null
    }

    /**
     * A line up or down for the selection's moving end: Shift with the arrow key, as a hardware keyboard selects. Only
     * when that end is not at the text's start (up) or end (down), so no arrow key can carry the focus away.
     */
    private fun selectLine(ic: InputConnection, up: Boolean) {
        val et = runCatching { ic.getExtractedText(android.view.inputmethod.ExtractedTextRequest(), 0) }.getOrNull() ?: return
        val text = et.text ?: return
        val start = et.startOffset + et.selectionStart
        val reported = et.startOffset + et.selectionEnd
        // An editor that reports the lower end first: the moving end is the one that is not the anchor (review, 3 Dec).
        val end = (focus ?: if (reported == anchor) start else reported) - et.startOffset
        // At the text's start or end no arrow is sent (a shorter answer than the whole text only stops it sooner).
        if (if (up) end <= 0 && et.startOffset == 0 else end >= text.length) return
        stepStarts()
        val code = if (up) android.view.KeyEvent.KEYCODE_DPAD_UP else android.view.KeyEvent.KEYCODE_DPAD_DOWN
        val shift = android.view.KeyEvent.META_SHIFT_ON or android.view.KeyEvent.META_SHIFT_LEFT_ON
        val shiftKey = android.view.KeyEvent.KEYCODE_SHIFT_LEFT
        ic.sendKeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, shiftKey, 0, shift))
        ic.sendKeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_DOWN, code, 0, shift))
        ic.sendKeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_UP, code, 0, shift))
        ic.sendKeyEvent(android.view.KeyEvent(0, 0, android.view.KeyEvent.ACTION_UP, shiftKey, 0, 0))
        lineMoved = true
        slide = null
        target = null
        focus = null
    }

    override fun onSpaceSlideStep(left: Boolean) {
        if (slide == null && lineMoved) readLine()
        val offset = slide?.step(left) ?: return // the line's edge: nothing moves
        val place = lineStart + offset
        stepStarts()
        if (selecting) {
            if (runCatching { connection()?.setSelection(anchor, place) }.getOrNull() == true) focus = place
            return
        }
        if (runCatching { connection()?.setSelection(place, place) }.getOrNull() == true) {
            target = place
            targetReported = false
        }
    }

    override fun onSpaceSlideEnd() {
        active = false
        slide = null
        if (selecting || (target != null && targetReported) || (target == null && lineMoved)) {
            target = null
            catchUp()
        }
        lineMoved = false
        selecting = false
        focus = null
    }

    /**
     * A selection report from the app. True: it is one of the slide's own moves, so the field reads wait (the last one,
     * after the slide ended, is read as usual).
     */
    fun deferReads(newSelStart: Int): Boolean {
        val t = target ?: return active
        if (active) {
            if (newSelStart == t) targetReported = true
            return true
        }
        if (newSelStart == t) {
            target = null
            return false
        }
        return true
    }

    /** The person typed or the field changed: no move of the slide is still waiting. */
    fun forget() {
        target = null
        targetReported = false
    }
}

/**
 * What a space-bar slide does (ن۲; owner, 27 and 29 Nov, Samsung's behaviour). With «عوض کردن زبان با فاصله» on, a
 * quick flick on space switches the language once for the touch: right gives the next language, left the previous
 * one, and no cursor moves. A finger that rests on space first holds the cursor: sideways one place per step, up and
 * down one line. With the setting off every slide is the cursor's ([cursor], پ۸). Constant work.
 */
class MirzaSpaceLanguageSlide(
    private val cursor: AnyKeyboardView.MirzaSpaceSlide,
    /** The space press ended without its release (the slide cancelled it). */
    private val pressCancelled: () -> Unit,
    private val onLanguageSlideEnd: () -> Unit = {},
    /** A slide that moves the cursor started or ended: the keys fade and «کنترل مکان‌نما» shows meanwhile (Samsung). */
    private val onCursorSlide: (on: Boolean) -> Unit = {},
    private val switchLanguage: (next: Boolean) -> Boolean,
) : AnyKeyboardView.MirzaSpaceSlide {
    /** This touch switches the language (the setting as it was when the slide started). */
    private var language = false
    private var switched = false

    override fun onSpaceSlideStart(held: Boolean) {
        language = MirzaSpaceLanguage.on && !held
        switched = false
        if (language) {
            pressCancelled()
        } else {
            cursor.onSpaceSlideStart(held)
            onCursorSlide(true)
        }
    }

    override fun onSpaceSlideLine(up: Boolean) {
        if (!language) cursor.onSpaceSlideLine(up)
    }

    override fun onSpaceSlideSelect() {
        if (!language) cursor.onSpaceSlideSelect()
    }

    override fun flickSwitchesLanguage() = MirzaSpaceLanguage.on

    override fun onSpaceSlideStep(left: Boolean) {
        if (!language) return cursor.onSpaceSlideStep(left)
        if (switched) return
        switched = switchLanguage(!left)
    }

    override fun didSpaceSlideAct(): Boolean = if (language) switched else cursor.didSpaceSlideAct()

    override fun onSpaceSlideEnd() {
        if (language) {
            if (switched) onLanguageSlideEnd()
        } else {
            cursor.onSpaceSlideEnd()
            onCursorSlide(false)
        }
    }

    /** A hold on space may still become a cursor slide: its own long press (the half-space) waits for the lift. */
    override fun longPressWaitsForRelease() = true
}
