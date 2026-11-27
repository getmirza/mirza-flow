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
) : AnyKeyboardView.MirzaSpaceSlide {
    /** A slide is going on. */
    var active = false
        private set
    private var slide: MirzaCursorSlide? = null
    private var lineStart = 0
    /** The last place the slide set, until the app reports it. */
    private var target: Int? = null
    private var targetReported = false

    override fun onSpaceSlideStart() {
        pressCancelled()
        active = true
        slide = null
        target = null
        targetReported = false
        val ic = connection() ?: return
        val (selStart, selEnd) = selection()
        val before = runCatching { ic.getTextBeforeCursor(MirzaCursorSlide.WINDOW, 0) }.getOrNull() ?: return
        val selected = if (selEnd > selStart) runCatching { ic.getSelectedText(0) }.getOrNull() ?: "" else ""
        val after = runCatching { ic.getTextAfterCursor(MirzaCursorSlide.WINDOW, 0) }.getOrNull() ?: return
        val (line, at) = MirzaCursorSlide.line(before, selected.toString() + after)
        // Near the field start the text before the cursor is all of it; further on, the keyboard's own count.
        val cursor = if (before.length < MirzaCursorSlide.WINDOW) before.length else selStart
        lineStart = cursor - at
        slide = MirzaCursorSlide(line, at)
    }

    override fun onSpaceSlideStep(left: Boolean) {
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
        if (target != null && targetReported) {
            target = null
            catchUp()
        }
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
 * What a space-bar slide does (ن۲; owner, 27 Nov, Samsung's behaviour). With «عوض کردن زبان با فاصله» on, the slide
 * switches the language once for the touch, at its first step: a finger going right gives the next language, left the
 * previous one, and no cursor moves. With the setting off the slide is the cursor's ([cursor], پ۸). Constant work.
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

    override fun onSpaceSlideStart() {
        language = MirzaSpaceLanguage.on
        switched = false
        if (language) pressCancelled() else cursor.onSpaceSlideStart()
    }

    override fun onSpaceSlideStep(left: Boolean) {
        if (!language) return cursor.onSpaceSlideStep(left)
        if (switched) return
        switched = true
        switchLanguage(!left)
    }

    override fun onSpaceSlideEnd() {
        if (!language) cursor.onSpaceSlideEnd()
    }

    /** Samsung's "hold the space bar and move": while the slide switches the language, a hold may still become a slide. */
    override fun longPressWaitsForRelease() = MirzaSpaceLanguage.on
}
