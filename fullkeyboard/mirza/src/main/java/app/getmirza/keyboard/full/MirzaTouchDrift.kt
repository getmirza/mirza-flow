package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Learns the user's thumb drift on the phone (owner, 6 Dec 2026, step 1). The signal: a letter is written, deleted at
 * once, and a neighbouring letter is written instead. The first touch was meant for the neighbour, so the drift moves a
 * small step toward it. One such correction is weak evidence; the drift is a slow average, clamped to
 * [MAX_SHARE] of the key's size, so a thumb that misses the same way every time ends up corrected while one-off typos
 * average out. Everything stays on the phone (two numbers in the preferences); nothing is sent.
 */
class MirzaTouchDrift {
    /** Drift in key-size units (x: share of key width, y: share of key height). */
    var driftX = 0f
        private set
    var driftY = 0f
        private set
    var samples = 0
        private set

    private var lastCode = 0
    private var lastTouchX = 0
    private var lastTouchY = 0
    private var lastKeyX = 0
    private var lastKeyY = 0
    private var lastKeyW = 0
    private var lastKeyH = 0
    private var lastAt = 0L
    private var deletedAt = -1L
    private var pending = false // a letter was deleted just after it was written; its touch is kept below
    private var fixTouchX = 0
    private var fixTouchY = 0
    private var fixKeyX = 0
    private var fixKeyY = 0
    private var fixKeyW = 0
    private var fixKeyH = 0
    private var fixCode = 0

    /** A key was written. [touch] describes the touch that made it; [now] is in milliseconds. Returns true when it taught the drift. */
    fun onLetter(code: Int, touch: Touch, now: Long): Boolean {
        var learned = false
        if (pending && now - deletedAt <= WINDOW_MS && code != fixCode && code > 0) {
            val dx = (touch.keyX - fixKeyX).toFloat()
            val dy = (touch.keyY - fixKeyY).toFloat()
            val dist = hypot(dx, dy)
            val w = fixKeyW.toFloat()
            val h = fixKeyH.toFloat()
            // Only the next key over (a neighbour, not a different region of the keyboard).
            if (w > 0 && h > 0 && dist > 0f && abs(dx) <= 1.6f * w && abs(dy) <= 1.6f * h) {
                driftX = (driftX + STEP * dx / dist).coerceIn(-MAX_SHARE, MAX_SHARE)
                driftY = (driftY + STEP * dy / dist).coerceIn(-MAX_SHARE, MAX_SHARE)
                samples++
                learned = true
            }
        }
        pending = false
        lastCode = code
        lastTouchX = touch.x; lastTouchY = touch.y
        lastKeyX = touch.keyX; lastKeyY = touch.keyY; lastKeyW = touch.keyW; lastKeyH = touch.keyH
        lastAt = now
        return learned
    }

    /** Backspace was pressed. */
    fun onDelete(now: Long) {
        if (lastCode > 0 && now - lastAt <= WINDOW_MS) {
            pending = true
            deletedAt = now
            fixCode = lastCode
            fixTouchX = lastTouchX; fixTouchY = lastTouchY
            fixKeyX = lastKeyX; fixKeyY = lastKeyY; fixKeyW = lastKeyW; fixKeyH = lastKeyH
            lastCode = 0
        } else {
            pending = false
        }
    }

    /** Any other key (space, symbols page...) ends the pattern. */
    fun onOther() { pending = false; lastCode = 0 }

    /** Pushes the drift, in pixels of the key size last seen, to the touch path. */
    fun publish(keyW: Int, keyH: Int) {
        MirzaTouchAreas.sDriftX = (driftX * keyW).toInt()
        MirzaTouchAreas.sDriftY = (driftY * keyH).toInt()
    }

    fun reset() { driftX = 0f; driftY = 0f; samples = 0; MirzaTouchAreas.sDriftX = 0; MirzaTouchAreas.sDriftY = 0 }

    fun load(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        driftX = p.getFloat("x", 0f).coerceIn(-MAX_SHARE, MAX_SHARE)
        driftY = p.getFloat("y", 0f).coerceIn(-MAX_SHARE, MAX_SHARE)
        samples = p.getInt("n", 0)
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat("x", driftX).putFloat("y", driftY).putInt("n", samples).apply()
    }

    /** What the detector knew about the touch that wrote a letter. */
    data class Touch(val x: Int, val y: Int, val keyX: Int, val keyY: Int, val keyW: Int, val keyH: Int)

    companion object {
        const val PREFS = "mirza_touch_drift"
        const val WINDOW_MS = 3000L
        const val STEP = 0.01f
        const val MAX_SHARE = 0.12f
        @JvmField val shared = MirzaTouchDrift()
    }
}
