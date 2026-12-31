package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/**
 * A small open ring that fills as a download moves on (owner, 3 Dec: «circular progress with the percent»). [percent]
 * 0..100 fills that much of the ring from the top; null turns a short arc round and round (the size is not known yet).
 */
class ProgressRing(context: Context) : View(context) {
    var percent: Int? = null
        set(value) { field = value?.coerceIn(0, 100); invalidate() }

    private val stroke = context.dp(3).toFloat()
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke; color = MirzaTokens.divider }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = stroke; strokeCap = Paint.Cap.ROUND; color = MirzaTokens.Accent.primary
    }
    private val box = RectF()

    /** For a host with its own palette (the keyboard's themes). */
    fun colors(arc: Int, track: Int) { this.arc.color = arc; this.track.color = track; invalidate() }
    private var turn = 0f

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(canvas: Canvas) {
        val half = stroke / 2
        box.set(half, half, width - half, height - half)
        canvas.drawOval(box, track)
        val p = percent
        if (p != null) {
            if (p > 0) canvas.drawArc(box, -90f, 360f * p / 100f, false, arc)
        } else {
            canvas.drawArc(box, turn - 90f, 90f, false, arc)
            turn = (turn + 8f) % 360f
            postInvalidateOnAnimation()
        }
    }
}
