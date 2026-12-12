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
    private var bend = PageCorners.Bend.NONE
    /** Told when the user starts to bend an edge by hand: a real drag of an edge's handle, not a touch. */
    var onBend: (() -> Unit)? = null
    private var downX = 0f
    private var downY = 0f
    private var bending = false
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop.toFloat()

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

    fun show(photo: Bitmap, corners: List<PagePoint>, bend: PageCorners.Bend = PageCorners.Bend.NONE) {
        this.bend = bend
        this.photo = photo
        this.corners.clear()
        this.corners.addAll(corners)
        invalidate()
    }

    fun corners(): List<PagePoint> = corners.toList()

    fun bend(): PageCorners.Bend = bend

    // Handles 0..3 are the corners; 4 and 5 sit on the middle of the top and the bottom edge.
    private fun edgeMiddle(top: Boolean): PagePoint {
        val a = corners[if (top) 0 else 3]
        val b = corners[if (top) 1 else 2]
        return PagePoint((a.x + b.x) / 2, (a.y + b.y) / 2)
    }

    private fun handles(): List<PagePoint> {
        if (corners.size != 4) return corners
        val top = edgeMiddle(true)
        val bottom = edgeMiddle(false)
        return corners + PagePoint(top.x + bend.top.x, top.y + bend.top.y) + PagePoint(bottom.x + bend.bottom.x, bottom.y + bend.bottom.y)
    }

    /** The page's outline: straight sides, and the top and bottom as curves through their middle handles. */
    private fun outline(points: List<PagePoint>) {
        path.reset()
        path.moveTo(points[0].x, points[0].y)
        fun curve(through: PagePoint, from: PagePoint, to: PagePoint) =
            path.quadTo(2 * through.x - (from.x + to.x) / 2, 2 * through.y - (from.y + to.y) / 2, to.x, to.y)
        curve(points[4], points[0], points[1])
        path.lineTo(points[2].x, points[2].y)
        curve(points[5], points[2], points[3])
        path.close()
    }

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
        val onView = handles().map { toView(p, it) }
        outline(onView)
        canvas.drawPath(path, line)
        onView.forEachIndexed { i, c ->
            val size = if (i < 4) handle else handle * 0.75f
            if (i == active) canvas.drawCircle(c.x, c.y, size * 1.3f, filled)
            else { canvas.drawCircle(c.x, c.y, size, white); canvas.drawCircle(c.x, c.y, size, line) }
        }
        if (active >= 0) drawLens(canvas, p, onView[active])
    }

    /** The corner under the finger, 3 times larger, in a circle at the top on the other side. */
    private fun drawLens(canvas: Canvas, p: Bitmap, finger: PagePoint) {
        val cx = if (finger.x > width / 2f) margin + lensRadius else width - margin - lensRadius
        val cy = margin + lensRadius
        val zoom = 3f * scale(p)
        val points = handles()
        val at = points[active]
        canvas.save()
        path.reset()
        path.addCircle(cx, cy, lensRadius, Path.Direction.CW)
        canvas.clipPath(path)
        canvas.drawColor(Color.BLACK)
        canvas.translate(cx - at.x * zoom, cy - at.y * zoom)
        canvas.scale(zoom, zoom)
        canvas.drawBitmap(p, 0f, 0f, bitmapPaint)
        // the page's edges near this corner, so you see where the line runs
        outline(points)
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
                val onView = handles().map { toView(p, it) }
                val nearest = onView.indices.minByOrNull { PageCorners.distance(onView[it], PagePoint(event.x, event.y)) } ?: return false
                if (PageCorners.distance(onView[nearest], PagePoint(event.x, event.y)) > grab) return false
                active = nearest
                downX = event.x
                downY = event.y
                bending = false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> if (active >= 0) {
                val to = toPhoto(p, event.x, event.y)
                if (active < 4) corners[active] = to
                else if (bending || PageCorners.distance(PagePoint(event.x, event.y), PagePoint(downX, downY)) > slop) {
                    if (!bending) onBend?.invoke()
                    bending = true
                    val middle = edgeMiddle(active == 4)
                    val bow = PagePoint(to.x - middle.x, to.y - middle.y)
                    bend = if (active == 4) bend.copy(top = bow) else bend.copy(bottom = bow)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> active = -1
        }
        invalidate()
        return true
    }
}
