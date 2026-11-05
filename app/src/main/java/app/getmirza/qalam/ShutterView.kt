package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View

/**
 * The photo button: a white ring and a white disc (white, because red means recording). The ring turns
 * blue when a page is seen, and in «خودکار» a blue arc fills it while the page holds still.
 */
class ShutterView(context: Context) : View(context) {
    private val ringWidth = context.dp(4).toFloat()
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ringWidth }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ringWidth
        strokeCap = Paint.Cap.ROUND
        color = MirzaTokens.primary.main
    }
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val box = RectF()

    var pageSeen = false
        set(value) { if (field != value) { field = value; invalidate() } }

    /** 0..1: how far the hold before an automatic photo is. */
    var progress = 0f
        set(value) { if (field != value) { field = value; invalidate() } }

    init {
        isClickable = true
        contentDescription = tr("گرفتن عکس", "Take photo")
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val radius = minOf(width, height) / 2f - ringWidth / 2
        ring.color = if (pageSeen) MirzaTokens.primary.main else Color.WHITE
        if (progress > 0f) ring.color = MirzaTokens.alpha(Color.WHITE, 0.5f)
        canvas.drawCircle(cx, cy, radius, ring)
        if (progress > 0f) {
            box.set(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawArc(box, -90f, 360f * progress, false, arc)
        }
        canvas.drawCircle(cx, cy, radius - context.dp(8), disc)
    }
}
