package app.getmirza.qalam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * The photo with the page's four corners as handles (design screen ت). Drag a handle with a finger;
 * a magnifier on the other side of the screen shows the corner enlarged, so it sits exactly.
 * Corners are in the photo's pixels.
 */
class CornerEditorView(context: Context) : View(context) {
    private var photo: Bitmap? = null
    private val corners = ArrayList<PagePoint>(4)
    private var active = -1

    private val margin = context.dp(24).toFloat()
    private val grab = context.dp(40).toFloat()
    private val handle = context.dp(12).toFloat()
    private val lensRadius = context.dp(56).toFloat()
    private val blue = MirzaTokens.primary.main
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(3).toFloat(); color = blue }
    private val thin = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(1).toFloat(); color = blue }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val filled = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blue }
    private val cross = Paint().apply { color = MirzaTokens.Accent.error; strokeWidth = context.dp(1).toFloat() }
    private val lensBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = context.dp(3).toFloat(); color = Color.WHITE }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val path = Path()

    fun show(photo: Bitmap, corners: List<PagePoint>) {
        this.photo = photo
        this.corners.clear()
        this.corners.addAll(corners)
        invalidate()
    }

    fun corners(): List<PagePoint> = corners.toList()

    // photo pixel <-> view pixel: the photo fits inside the view with a margin, centred.
    private fun scale(p: Bitmap) = min((width - 2 * margin) / p.width, (height - 2 * margin) / p.height)
    private fun left(p: Bitmap) = (width - p.width * scale(p)) / 2
    private fun top(p: Bitmap) = (height - p.height * scale(p)) / 2
    private fun toView(p: Bitmap, c: PagePoint) = PagePoint(left(p) + c.x * scale(p), top(p) + c.y * scale(p))
    private fun toPhoto(p: Bitmap, x: Float, y: Float) = PagePoint(
        ((x - left(p)) / scale(p)).coerceIn(0f, p.width.toFloat()),
        ((y - top(p)) / scale(p)).coerceIn(0f, p.height.toFloat()),
    )

    override fun onDraw(canvas: Canvas) {
        val p = photo ?: return
        val s = scale(p)
        canvas.save()
        canvas.translate(left(p), top(p))
        canvas.scale(s, s)
        canvas.drawBitmap(p, 0f, 0f, bitmapPaint)
        canvas.restore()
        if (corners.size != 4) return
        val onView = corners.map { toView(p, it) }
        path.reset()
        onView.forEachIndexed { i, c -> if (i == 0) path.moveTo(c.x, c.y) else path.lineTo(c.x, c.y) }
        path.close()
        canvas.drawPath(path, line)
        onView.forEachIndexed { i, c ->
            if (i == active) canvas.drawCircle(c.x, c.y, handle * 1.3f, filled)
            else { canvas.drawCircle(c.x, c.y, handle, white); canvas.drawCircle(c.x, c.y, handle, line) }
        }
        if (active >= 0) drawLens(canvas, p, onView[active])
    }

    /** The corner under the finger, 3 times larger, in a circle at the top on the other side. */
    private fun drawLens(canvas: Canvas, p: Bitmap, finger: PagePoint) {
        val cx = if (finger.x > width / 2f) margin + lensRadius else width - margin - lensRadius
        val cy = margin + lensRadius
        val zoom = 3f * scale(p)
        val at = corners[active]
        canvas.save()
        path.reset()
        path.addCircle(cx, cy, lensRadius, Path.Direction.CW)
        canvas.clipPath(path)
        canvas.drawColor(Color.BLACK)
        canvas.translate(cx - at.x * zoom, cy - at.y * zoom)
        canvas.scale(zoom, zoom)
        canvas.drawBitmap(p, 0f, 0f, bitmapPaint)
        // the page's edges near this corner, so you see where the line runs
        path.reset()
        corners.forEachIndexed { i, c -> if (i == 0) path.moveTo(c.x, c.y) else path.lineTo(c.x, c.y) }
        path.close()
        thin.strokeWidth = context.dp(1) / zoom
        canvas.drawPath(path, thin)
        canvas.restore()
        canvas.drawLine(cx - context.dp(12), cy, cx + context.dp(12), cy, cross)
        canvas.drawLine(cx, cy - context.dp(12), cx, cy + context.dp(12), cross)
        canvas.drawCircle(cx, cy, lensRadius, lensBorder)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val p = photo ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val onView = corners.map { toView(p, it) }
                val nearest = onView.indices.minByOrNull { PageCorners.distance(onView[it], PagePoint(event.x, event.y)) } ?: return false
                if (PageCorners.distance(onView[nearest], PagePoint(event.x, event.y)) > grab) return false
                active = nearest
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (active >= 0) corners[active] = toPhoto(p, event.x, event.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> active = -1
        }
        invalidate()
        return true
    }
}
