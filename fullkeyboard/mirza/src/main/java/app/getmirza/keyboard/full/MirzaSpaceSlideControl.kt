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

    override fun onSpaceSlideStart(held: Boolean) {
        pressCancelled()
        active = true
        slide = null
        target = null
        targetReported = false
        lineMoved = false
        readLine()
    }

    private fun readLine() {
        val ic = connection() ?: return
        val (selStart, selEnd) = selection()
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

    /**
     * Owner, 29 Nov (Samsung: hold space, then move the cursor up and down too). The editor moves the cursor one line
     * on the screen with the arrow key. Only in a field of several lines, and never past the start or end of the text:
     * there the editor would pass the key on and the focus could go to another field.
     */
    override fun onSpaceSlideLine(up: Boolean) {
        if (!active || !multiLine()) return
        val ic = connection() ?: return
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

    override fun onSpaceSlideStep(left: Boolean) {
        if (slide == null && lineMoved) readLine()
        val offset = slide?.step(left) ?: return // the line's edge: nothing moves
        val place = lineStart + offset
        stepStarts()
        if (runCatching { connection()?.setSelection(place, place) }.getOrNull() == true) {
            target = place
            targetReported = false
        }
    }

    override fun onSpaceSlideEnd() {
        active = false
        slide = null
        // The last place is reported by now, or never will be: no read stays put off (KS-7).
        if (target != null || lineMoved) {
            target = null
            catchUp()
        }
        lineMoved = false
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
        // The slide is over: this report is read as usual, whether or not it is the slide's last place (KS-7).
        target = null
        return false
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
    private val switchLanguage: (next: Boolean) -> Unit,
) : AnyKeyboardView.MirzaSpaceSlide {
    /** This touch switches the language (the setting as it was when the slide started). */
    private var language = false
    private var switched = false

    override fun onSpaceSlideStart(held: Boolean) {
        language = MirzaSpaceLanguage.on && !held
        switched = false
        if (language) pressCancelled() else cursor.onSpaceSlideStart(held)
    }

    override fun onSpaceSlideLine(up: Boolean) {
        if (!language) cursor.onSpaceSlideLine(up)
    }

    override fun flickSwitchesLanguage() = MirzaSpaceLanguage.on

    override fun onSpaceSlideStep(left: Boolean) {
        if (!language) return cursor.onSpaceSlideStep(left)
        if (switched) return
        switched = true
        switchLanguage(!left)
    }

    override fun onSpaceSlideEnd() {
        if (!language) cursor.onSpaceSlideEnd()
    }

    /** A hold on space may still become a cursor slide: its own long press (the half-space) waits for the lift. */
    override fun longPressWaitsForRelease() = true
}
