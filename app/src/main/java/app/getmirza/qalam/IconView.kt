package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

enum class Icon { PLAY, PAUSE, BACK15, FORWARD15, FLAG, MIC, SHARE, MORE, ARROW_START, PLUS, MINUS, CHECK, CLOSE, CHEVRON_DOWN }

/** A small drawn icon (no font or image files needed), tinted with [tint] and centred in its view. */
class IconView(context: Context, var icon: Icon, var tint: Int = MirzaTokens.textPrimary) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val oval = RectF()

    init {
        isClickable = true
        layoutDirection = LAYOUT_DIRECTION_LTR
    }

    fun set(icon: Icon, tint: Int = this.tint) { this.icon = icon; this.tint = tint; invalidate() }

    override fun setEnabled(enabled: Boolean) { super.setEnabled(enabled); alpha = if (enabled) 1f else 0.4f }

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val u = s / 24f // the icons are drawn on a 24-unit grid
        paint.color = tint
        paint.strokeWidth = 2f * u
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        fun px(x: Float) = cx + (x - 12f) * u
        fun py(y: Float) = cy + (y - 12f) * u
        when (icon) {
            Icon.PLAY -> {
                paint.style = Paint.Style.FILL
                path.reset(); path.moveTo(px(8f), py(5f)); path.lineTo(px(19f), py(12f)); path.lineTo(px(8f), py(19f)); path.close()
                c.drawPath(path, paint)
            }
            Icon.PAUSE -> {
                paint.style = Paint.Style.FILL
                c.drawRoundRect(px(6.5f), py(5f), px(10.5f), py(19f), u, u, paint)
                c.drawRoundRect(px(13.5f), py(5f), px(17.5f), py(19f), u, u, paint)
            }
            Icon.BACK15, Icon.FORWARD15 -> {
                val back = icon == Icon.BACK15
                paint.style = Paint.Style.STROKE
                oval.set(px(4f), py(4.5f), px(20f), py(20.5f))
                // an open ring with its gap at the top, and an arrow head at the end of the gap
                c.drawArc(oval, if (back) -60f else -120f, if (back) -300f else 300f, false, paint)
                val tipX = if (back) 12f - 0.5f else 12f + 0.5f
                path.reset()
                if (back) { path.moveTo(px(tipX + 3.5f), py(1.8f)); path.lineTo(px(tipX), py(4.5f)); path.lineTo(px(tipX + 3.5f), py(7.2f)) }
                else { path.moveTo(px(tipX - 3.5f), py(1.8f)); path.lineTo(px(tipX), py(4.5f)); path.lineTo(px(tipX - 3.5f), py(7.2f)) }
                c.drawPath(path, paint)
                paint.style = Paint.Style.FILL
                paint.textSize = 8f * u
                paint.textAlign = Paint.Align.CENTER
                paint.typeface = UiStyle.typeface(700)
                c.drawText("15", cx, py(15.4f), paint)
            }
            Icon.FLAG -> {
                paint.style = Paint.Style.STROKE
                c.drawLine(px(6f), py(4f), px(6f), py(20f), paint)
                path.reset(); path.moveTo(px(6f), py(5f)); path.lineTo(px(18f), py(5f)); path.lineTo(px(15f), py(9f)); path.lineTo(px(18f), py(13f)); path.lineTo(px(6f), py(13f))
                c.drawPath(path, paint)
            }
            Icon.MIC -> {
                paint.style = Paint.Style.STROKE
                oval.set(px(9f), py(3.5f), px(15f), py(14f)); c.drawRoundRect(oval, 3f * u, 3f * u, paint)
                oval.set(px(5.5f), py(7f), px(18.5f), py(18f)); c.drawArc(oval, 0f, 180f, false, paint)
                c.drawLine(px(12f), py(18f), px(12f), py(21f), paint)
            }
            Icon.SHARE -> {
                paint.style = Paint.Style.STROKE
                c.drawLine(px(12f), py(15f), px(12f), py(4f), paint)
                path.reset(); path.moveTo(px(8f), py(8f)); path.lineTo(px(12f), py(4f)); path.lineTo(px(16f), py(8f)); c.drawPath(path, paint)
                path.reset(); path.moveTo(px(6f), py(12f)); path.lineTo(px(6f), py(19f)); path.lineTo(px(18f), py(19f)); path.lineTo(px(18f), py(12f)); c.drawPath(path, paint)
            }
            Icon.MORE -> {
                paint.style = Paint.Style.FILL
                for (y in floatArrayOf(5.5f, 12f, 18.5f)) c.drawCircle(px(12f), py(y), 1.8f * u, paint)
            }
            Icon.ARROW_START -> { // points to the right: "back" in a right-to-left screen
                paint.style = Paint.Style.STROKE
                c.drawLine(px(5f), py(12f), px(19f), py(12f), paint)
                path.reset(); path.moveTo(px(13f), py(6f)); path.lineTo(px(19f), py(12f)); path.lineTo(px(13f), py(18f)); c.drawPath(path, paint)
            }
            Icon.PLUS -> {
                paint.style = Paint.Style.STROKE
                c.drawLine(px(5f), py(12f), px(19f), py(12f), paint); c.drawLine(px(12f), py(5f), px(12f), py(19f), paint)
            }
            Icon.MINUS -> {
                paint.style = Paint.Style.STROKE
                c.drawLine(px(5f), py(12f), px(19f), py(12f), paint)
            }
            Icon.CHECK -> {
                paint.style = Paint.Style.STROKE
                path.reset(); path.moveTo(px(5f), py(12.5f)); path.lineTo(px(10f), py(17.5f)); path.lineTo(px(19f), py(7f)); c.drawPath(path, paint)
            }
            Icon.CHEVRON_DOWN -> {
                paint.style = Paint.Style.STROKE
                path.reset(); path.moveTo(px(6f), py(9f)); path.lineTo(px(12f), py(15f)); path.lineTo(px(18f), py(9f)); c.drawPath(path, paint)
            }
            Icon.CLOSE -> {
                paint.style = Paint.Style.STROKE
                c.drawLine(px(6f), py(6f), px(18f), py(18f), paint); c.drawLine(px(18f), py(6f), px(6f), py(18f), paint)
            }
        }
    }
}
