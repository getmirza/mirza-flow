package app.getmirza.qalam

import android.view.WindowManager

/** The screen may only be held on while audio is being captured or the link is being set up. */
fun keepsScreenAwake(state: DictationState): Boolean = when (state) {
    DictationState.Connecting, is DictationState.Recording, is DictationState.AsyncRecording -> true
    DictationState.Idle, is DictationState.Finishing, DictationState.Cleaning, is DictationState.Failed -> false
}

/**
 * The keyboard holds the screen on from the first tap until the words are written. A screen that goes to sleep closes
 * the keyboard, and closing it cancels the dictation: on 24 Nov two of the owner's dictations were cut at exactly
 * 29.9 s of audio (the owner's phone sleeps after 30 s without a touch), and the server saw the app leave without an "end".
 */
fun keyboardKeepsScreenAwake(state: DictationState): Boolean =
    state !is DictationState.Idle && state !is DictationState.Failed

/**
 * Writes a finished dictation: into the field, or onto the clipboard when the field takes no text. The success is logged
 * after the write, with where it went («field» or «clipboard»), so a clipboard copy is never counted as a field insert.
 */
fun writeDictation(text: String, insertIntoField: (String) -> Boolean, copyToClipboard: (String) -> Unit, log: (Map<String, Any?>) -> Unit): String {
    val path = if (insertIntoField(text)) "field" else { copyToClipboard(text); "clipboard" }
    log(mapOf("text_length" to text.length, "path" to path))
    return path
}

fun withKeepScreenOn(flags: Int, on: Boolean): Int =
    if (on) flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
    else flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()

/**
 * Touch state machine for the floating bubble, independent of Android views.
 * Tap toggles, a hold past the timeout is push-to-talk, movement beyond [slop]
 * is a drag. A cancelled gesture is never a tap.
 */
class BubbleGesture(private val slop: Float) {
    enum class Action { NONE, TAP, START_HOLD, STOP_HOLD, DRAG_MOVE, DRAG_END, DRAG_ABORT }

    private enum class Phase { IDLE, PRESSED, HOLDING, DRAGGING }

    private var phase = Phase.IDLE

    /** True when the caller should schedule [holdElapsed] after the hold timeout. */
    var holdArmed = false
        private set

    fun down(canHold: Boolean) {
        phase = Phase.PRESSED
        holdArmed = canHold
    }

    fun holdElapsed(): Action {
        if (phase != Phase.PRESSED || !holdArmed) return Action.NONE
        phase = Phase.HOLDING
        return Action.START_HOLD
    }

    fun move(dx: Float, dy: Float): Action = when (phase) {
        Phase.PRESSED ->
            if (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop) {
                phase = Phase.DRAGGING
                Action.DRAG_MOVE
            } else Action.NONE
        Phase.DRAGGING -> Action.DRAG_MOVE
        else -> Action.NONE
    }

    fun up(): Action = finish(cancelled = false)

    fun cancel(): Action = finish(cancelled = true)

    private fun finish(cancelled: Boolean): Action {
        val action = when (phase) {
            Phase.PRESSED -> if (cancelled) Action.NONE else Action.TAP
            Phase.HOLDING -> Action.STOP_HOLD
            Phase.DRAGGING -> if (cancelled) Action.DRAG_ABORT else Action.DRAG_END
            Phase.IDLE -> Action.NONE
        }
        phase = Phase.IDLE
        holdArmed = false
        return action
    }
}

/** What the bubble view must provide so [BubbleTouchDriver] can drive it. */
interface BubbleHost {
    fun isIdle(): Boolean
    /** Nothing has been heard yet in the dictation in progress (no text at all). */
    fun heardNothing(): Boolean = false
    fun startDictation()
    fun stopDictation()
    fun toggle()
    /** Drops a dictation that has only just started (the first tap of a double tap); nothing is typed or charged. */
    fun cancelDictation()
    /** The double-tap menu: recent dictations to copy, and the spoken language. */
    fun openMenu()
    /** How a second tap after a starting tap was read: [gapMs] lift-to-press, [pressMs], and whether it opened the menu. */
    fun secondTap(gapMs: Long, pressMs: Long, menu: Boolean) {}
    fun dragBy(dx: Float, dy: Float)
    fun endDrag(allowDismiss: Boolean)
    fun scheduleHold(delayMs: Long)
    fun cancelHold()
}

/**
 * Maps raw touch events to bubble behaviour; the view only forwards events and the hold timer.
 *
 * Double tap (owner, 16 Nov) opens the menu. The first tap still starts dictation at once, with no wait to see
 * whether a second follows; a second press that comes down within [doubleTapMs] of the first tap's lift drops that
 * just-started dictation and opens the menu.
 *
 * Times are the touch events' own times, not the time they are handled: starting the microphone on the first tap
 * can hold the main thread, and the second tap was then handled late and taken for "stop" (owner, 21 Nov).
 */
class BubbleTouchDriver(
    slop: Float,
    private val host: BubbleHost,
    private val holdMs: Long,
    private val doubleTapMs: Long = DOUBLE_TAP_MS,
) {
    private val gesture = BubbleGesture(slop)
    /** When the finger lifted on a tap that started a dictation from idle; null when the last tap did anything else. */
    private var startedByTapAt: Long? = null
    private var downAt = 0L

    /** [atMs]: the event's own time (MotionEvent.eventTime). */
    fun down(atMs: Long) {
        downAt = atMs
        gesture.down(canHold = host.isIdle())
        if (gesture.holdArmed) host.scheduleHold(holdMs)
    }

    fun move(dx: Float, dy: Float) {
        if (gesture.move(dx, dy) == BubbleGesture.Action.DRAG_MOVE) {
            host.cancelHold()
            host.dragBy(dx, dy)
        }
    }

    /** The hold timer fired. */
    fun holdFired() {
        if (gesture.holdElapsed() == BubbleGesture.Action.START_HOLD && host.isIdle()) host.startDictation()
    }

    fun up(atMs: Long) = finish(gesture.up(), atMs)

    fun cancel(atMs: Long) = finish(gesture.cancel(), atMs)

    private fun finish(action: BubbleGesture.Action, atMs: Long) {
        host.cancelHold()
        when (action) {
            BubbleGesture.Action.TAP -> tap(atMs)
            BubbleGesture.Action.STOP_HOLD -> { startedByTapAt = null; host.stopDictation() }
            BubbleGesture.Action.DRAG_END -> { startedByTapAt = null; host.endDrag(allowDismiss = true) }
            BubbleGesture.Action.DRAG_ABORT -> { startedByTapAt = null; host.endDrag(allowDismiss = false) }
            else -> Unit
        }
    }

    private fun tap(upAt: Long) {
        val started = startedByTapAt
        val gap = started?.let { downAt - it }
        // A real double tap, or (owner, 23 Nov: his double taps on 0.3.30 came 835 and 1018 ms apart and were read as
        // stop) a second quick tap within [SLOW_DOUBLE_TAP_MS] while nothing has been heard yet: stopping there would
        // only give «صدایی شنیده نشد», so the menu loses nothing. A long second press is a deliberate stop, never the
        // menu: the menu drops the speech (review, 21 Nov).
        val menu = gap != null && upAt - downAt < holdMs &&
            (gap <= doubleTapMs || (gap <= SLOW_DOUBLE_TAP_MS && host.heardNothing()))
        if (gap != null) host.secondTap(gap, upAt - downAt, menu)
        if (menu) {
            startedByTapAt = null
            host.cancelDictation()
            host.openMenu()
            return
        }
        startedByTapAt = if (host.isIdle()) upAt else null
        host.toggle()
    }

    companion object {
        /**
         * From the first tap's lift to the second press. 300 ms (Android's own) missed real double taps on the
         * owner's phone once the first tap had started the microphone (21 Nov); half a second is still far too short
         * to say anything, so a start-then-stop that fast loses nothing.
         */
        const val DOUBLE_TAP_MS = 500L

        /** A slower second tap still opens the menu while nothing has been heard (owner's phone, 23 Nov). */
        const val SLOW_DOUBLE_TAP_MS = 1_500L
    }
}


/**
 * What a tap on the floating button does, for the service and the tests alike (owner, 21 Nov): idle starts, listening
 * stops, connecting cancels, preparing the text cancels it, and within three seconds of a cancel a tap takes it back.
 */
fun bubbleTap(controller: DictationController, start: () -> Unit) {
    if (controller.cancelPending) return controller.undoCancel()
    when (controller.state) {
        DictationState.Idle, is DictationState.Failed -> start()
        DictationState.Connecting -> controller.cancel()
        is DictationState.Recording, is DictationState.AsyncRecording -> controller.release()
        is DictationState.Finishing, DictationState.Cleaning -> controller.cancelProcessing()
    }
}
