package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** Scrolling bar visualizer fed with 0..1 levels; call [push] from the UI thread. */
class WaveView(context: Context, private val color: Int) : View(context) {
    private val levels = FloatArray(BARS)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@WaveView.color; strokeCap = Paint.Cap.ROUND }

    fun push(level: Float) {
        System.arraycopy(levels, 1, levels, 0, BARS - 1)
        // Auto-gain boost (8x) and non-linear scaling so normal conversational speech creates prominent lively bars
        val boosted = (Math.sqrt(level.toDouble()).toFloat() * 1.8f + level * 8f).coerceIn(0.08f, 1f)
        levels[BARS - 1] = boosted
        invalidate()
    }

    fun clear() {
        levels.fill(0f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val slot = width.toFloat() / BARS
        paint.strokeWidth = slot * 0.5f
        val mid = height / 2f
        levels.forEachIndexed { i, l ->
            val h = maxOf(paint.strokeWidth, l * height)
            val x = slot * (i + 0.5f) // newest bar on the right, history scrolls left
            canvas.drawLine(x, mid - h / 2, x, mid + h / 2, paint)
        }
    }

    private companion object { const val BARS = 40 }
}
