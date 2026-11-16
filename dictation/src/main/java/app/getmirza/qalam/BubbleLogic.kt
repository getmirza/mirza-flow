package app.getmirza.qalam

import android.view.WindowManager

/** The screen may only be held on while audio is being captured or the link is being set up. */
fun keepsScreenAwake(state: DictationState): Boolean = when (state) {
    DictationState.Connecting, is DictationState.Recording, is DictationState.AsyncRecording -> true
    DictationState.Idle, is DictationState.Finishing, DictationState.Cleaning, is DictationState.Failed -> false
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
    fun startDictation()
    fun stopDictation()
    fun toggle()
    /** Drops a dictation that has only just started (the first tap of a double tap); nothing is typed or charged. */
    fun cancelDictation()
    /** The double-tap menu: recent dictations to copy, and the spoken language. */
    fun openMenu()
    fun dragBy(dx: Float, dy: Float)
    fun endDrag(allowDismiss: Boolean)
    fun scheduleHold(delayMs: Long)
    fun cancelHold()
}

/**
 * Maps raw touch events to bubble behaviour; the view only forwards events and the hold timer.
 *
 * Double tap (owner, 16 Nov) opens the menu. The first tap still starts dictation at once, with no wait to see
 * whether a second follows; a second tap within [doubleTapMs] drops that just-started dictation and opens the menu.
 */
class BubbleTouchDriver(
    slop: Float,
    private val host: BubbleHost,
    private val holdMs: Long,
    private val doubleTapMs: Long = DOUBLE_TAP_MS,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val gesture = BubbleGesture(slop)
    /** When a tap last started a dictation from idle; null when the last tap did anything else. */
    private var startedByTapAt: Long? = null

    fun down() {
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

    fun up() = finish(gesture.up())

    fun cancel() = finish(gesture.cancel())

    private fun finish(action: BubbleGesture.Action) {
        host.cancelHold()
        when (action) {
            BubbleGesture.Action.TAP -> tap()
            BubbleGesture.Action.STOP_HOLD -> { startedByTapAt = null; host.stopDictation() }
            BubbleGesture.Action.DRAG_END -> host.endDrag(allowDismiss = true)
            BubbleGesture.Action.DRAG_ABORT -> host.endDrag(allowDismiss = false)
            else -> Unit
        }
    }

    private fun tap() {
        val now = clock()
        val started = startedByTapAt
        if (started != null && now - started <= doubleTapMs) {
            startedByTapAt = null
            host.cancelDictation()
            host.openMenu()
            return
        }
        startedByTapAt = if (host.isIdle()) now else null
        host.toggle()
    }

    companion object {
        const val DOUBLE_TAP_MS = 300L
    }
}
