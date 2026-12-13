package app.getmirza.qalam

import android.content.Context
import android.graphics.Rect
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * A list row that can be dragged sideways: to the left deletes (the caller asks first), to the right shares.
 * The words of the action show in the strip the row leaves. Both actions are also in the row's held menu.
 */
class SwipeRow(context: Context, private val row: View, private val onDelete: (() -> Unit)?, private val onShare: (() -> Unit)?) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private val behind = TextView(context).apply {
        with(UiStyle) { applyType(MirzaTokens.Type.subtitle2) }
        setPadding(context.dp(16), 0, context.dp(16), 0)
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        visibility = View.INVISIBLE
    }

    init {
        addView(behind, LayoutParams(LayoutParams.MATCH_PARENT, 0))
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        behind.measure(MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        behind.layout(0, 0, right - left, bottom - top)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.rawX; downY = event.rawY }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val sideways = abs(dx) > slop && abs(dx) > 1.5f * abs(event.rawY - downY)
                if (sideways && action(dx) != null) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val dx = event.rawX - downX
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> drag(if (action(dx) != null) dx else 0f)
            MotionEvent.ACTION_UP -> {
                val run = if (abs(dx) > width * 0.35f) action(dx) else null
                settle()
                run?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> settle()
        }
        return true
    }

    private fun action(dx: Float) = if (dx < 0) onDelete else if (dx > 0) onShare else null

    private fun drag(dx: Float) {
        row.translationX = dx
        if (dx == 0f) { behind.visibility = View.INVISIBLE; return }
        val delete = dx < 0
        val color = if (delete) MirzaTokens.Accent.error else MirzaTokens.Accent.primary
        behind.text = if (delete) tr("حذف", "Delete") else tr("اشتراک", "Share")
        behind.setTextColor(color)
        behind.setBackgroundColor(MirzaTokens.alpha(color, MirzaTokens.SOFT_BG))
        behind.gravity = Gravity.CENTER_VERTICAL or if (delete) Gravity.RIGHT else Gravity.LEFT
        behind.clipBounds = if (delete) Rect(width + dx.toInt(), 0, width, height) else Rect(0, 0, dx.toInt(), height)
        behind.visibility = View.VISIBLE
    }

    private fun settle() {
        row.animate().translationX(0f).setDuration(150).withEndAction { behind.visibility = View.INVISIBLE }.start()
    }
}
