package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View

/**
 * The blue page box over the camera picture.
 *
 * The finder answers a few times a second; the box is drawn at the screen's own rate and glides toward
 * the latest answer, so it moves smoothly even when the finder is slower than the screen.
 */
class PageOverlayView(context: Context) : View(context) {
    private val blue = MirzaTokens.primary.main
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.dp(3).toFloat()
        strokeJoin = Paint.Join.ROUND
        color = blue
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MirzaTokens.alpha(blue, 0.14f) }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dotRadius = context.dp(7).toFloat()
    private val path = Path()

    private var target: List<PagePoint>? = null
    private var shown: List<PagePoint>? = null
    private var lastFrame = 0L

    /** The page's corners in this view's pixels, or null to hide the box. */
    fun show(corners: List<PagePoint>?) {
        if (corners == null) {
            target = null
            shown = null
        } else {
            target = corners
            if (shown == null) shown = corners // a new page appears where it is, without sliding in
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val goal = target ?: return
        val now = SystemClock.uptimeMillis()
        val elapsed = (now - lastFrame).coerceIn(0, 100)
        lastFrame = now
        // Cover about 30% of the remaining way every 16 ms: quick to follow, no jitter.
        val step = 1f - Math.pow(0.7, elapsed / 16.0).toFloat()
        val current = shown!!.zip(goal) { a, b -> PagePoint(a.x + (b.x - a.x) * step, a.y + (b.y - a.y) * step) }
        shown = current

        path.reset()
        current.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y) }
        path.close()
        canvas.drawPath(path, fill)
        canvas.drawPath(path, line)
        current.forEach {
            canvas.drawCircle(it.x, it.y, dotRadius, dot)
            canvas.drawCircle(it.x, it.y, dotRadius, line)
        }
        val settled = current.zip(goal).all { (a, b) -> PageCorners.distance(a, b) < 0.5f }
        if (!settled) postInvalidateOnAnimation()
    }
}
