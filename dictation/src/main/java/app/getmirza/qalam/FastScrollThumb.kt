package app.getmirza.qalam

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView

/** Where the thumb is for a scroll position, and back. Plain numbers in pixels, so it is tested without Android. */
object FastScrollMath {
    /** How far the content can scroll; 0 when it fits. */
    fun range(contentPx: Int, viewportPx: Int): Int = (contentPx - viewportPx).coerceAtLeast(0)

    /** The thumb's length: the share of the track the viewport takes, never shorter than [minPx] nor longer than the track. */
    fun thumbLength(trackPx: Int, viewportPx: Int, contentPx: Int, minPx: Int): Int {
        if (contentPx <= 0) return trackPx
        val share = (trackPx.toLong() * viewportPx / contentPx).toInt()
        return share.coerceIn(minPx.coerceAtMost(trackPx), trackPx)
    }

    /** The top of the thumb for scroll position [scrollY]. */
    fun thumbTop(scrollY: Int, range: Int, trackPx: Int, thumbPx: Int): Int {
        val travel = trackPx - thumbPx
        if (range <= 0 || travel <= 0) return 0
        return (travel.toLong() * scrollY.coerceIn(0, range) / range).toInt()
    }

    /** The scroll position for a thumb whose top is at [top] (while dragging). */
    fun scrollY(top: Int, range: Int, trackPx: Int, thumbPx: Int): Int {
        val travel = trackPx - thumbPx
        if (range <= 0 || travel <= 0) return 0
        return (range.toLong() * top.coerceIn(0, travel) / travel).toInt()
    }
}

/**
 * A draggable thumb on the edge of a [ScrollView], for long texts. It shows while the text scrolls and for a moment
 * after, and is hidden when the text fits. Dragging it scrolls the text in proportion. The grab area is 48dp wide
 * (the bar itself is thin) and only the thumb's own height grabs: other touches go to the text, so tapping words
 * still works. The bar sits on the layout's end side: the left in Persian, where Android also puts scrollbars.
 *
 * Use [wrap]: it returns a frame to add in place of the scroll view.
 */
class FastScrollThumb private constructor(private val scroll: ScrollView, private val scrolled: () -> Unit) {
    private val density = scroll.resources.displayMetrics.density
    private val grabPx = (48 * density).toInt()
    private val barPx = (5 * density).toInt()
    private val insetPx = (4 * density).toInt()
    private val minThumbPx = (40 * density).toInt()
    private val slopPx = (10 * density).toInt()
    private val handler = Handler(Looper.getMainLooper())
    private val hideLater = Runnable { setShown(false) }

    private var thumbTop = 0
    private var thumbLen = 0
    private var range = 0
    private var shown = false
    private var dragging = false
    private var grabOffset = 0

    private val bar = object : View(scroll.context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            if (thumbLen <= 0) return
            paint.color = MirzaTokens.alpha(MirzaTokens.textSecondary, if (dragging) 0.8f else 0.5f)
            // The frame lays the bar out on the end side of appLayoutDirection; draw it on that same side.
            val rtl = appLayoutDirection == View.LAYOUT_DIRECTION_RTL
            val left = if (rtl) insetPx.toFloat() else (width - insetPx - barPx).toFloat()
            val r = barPx / 2f
            canvas.drawRoundRect(RectF(left, thumbTop.toFloat(), left + barPx, (thumbTop + thumbLen).toFloat()), r, r, paint)
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    // Only a touch on the thumb itself is taken; anything else falls through to the text.
                    if (!shown || thumbLen <= 0 || e.y < thumbTop - slopPx || e.y > thumbTop + thumbLen + slopPx) return false
                    dragging = true
                    grabOffset = e.y.toInt() - thumbTop
                    parent?.requestDisallowInterceptTouchEvent(true)
                    handler.removeCallbacks(hideLater)
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging) return false
                    thumbTop = (e.y.toInt() - grabOffset).coerceIn(0, (height - thumbLen).coerceAtLeast(0))
                    scroll.scrollTo(0, FastScrollMath.scrollY(thumbTop, range, height, thumbLen))
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (!dragging) return false
                    dragging = false
                    invalidate()
                    scheduleHide()
                    return true
                }
            }
            return dragging
        }
    }

    init {
        bar.alpha = 0f // [shown] is false until the first scroll
        bar.contentDescription = tr("نوار پیمایش سریع متن", "Fast scroll bar for the text")
        bar.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                handler.removeCallbacks(hideLater)
            }
        })
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> onScrolled() }
        scroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refresh() }
        scroll.getChildAt(0)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> refresh() }
    }

    /** The scroll view inside a frame with the thumb on its edge; add this frame where the scroll view was. */
    private fun frame(): FrameLayout = FrameLayout(scroll.context).apply {
        layoutDirection = appLayoutDirection
        addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        addView(bar, FrameLayout.LayoutParams(grabPx, MATCH, Gravity.END))
    }

    private fun onScrolled() {
        scrolled()
        refresh()
        if (range > 0) {
            setShown(true)
            // While the thumb is dragged, its own scrolling must not start the hide timer.
            if (!dragging) scheduleHide()
        }
    }

    /** Recomputes the thumb from the text's size and scroll position. */
    private fun refresh() {
        val track = scroll.height
        val child = scroll.getChildAt(0)?.height ?: 0
        val content = child + scroll.paddingTop + scroll.paddingBottom
        range = FastScrollMath.range(content, track)
        thumbLen = FastScrollMath.thumbLength(track, track, content, minThumbPx)
        if (!dragging) thumbTop = FastScrollMath.thumbTop(scroll.scrollY, range, track, thumbLen)
        if (range <= 0) setShown(false)
        bar.invalidate()
    }

    private fun setShown(on: Boolean) {
        if (on && range <= 0) return
        if (shown == on) return
        shown = on
        bar.animate().cancel()
        bar.animate().alpha(if (on) 1f else 0f).setDuration(if (on) 0L else FADE_MS).start()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideLater)
        handler.postDelayed(hideLater, SHOW_MS)
    }

    companion object {
        /** How long the thumb stays after the text stops moving. */
        const val SHOW_MS = 1500L
        private const val FADE_MS = 200L
        private const val MATCH = android.view.ViewGroup.LayoutParams.MATCH_PARENT

        /** Puts a draggable thumb on [scroll]'s edge; returns the frame to add in place of [scroll] (not yet attached). */
        /** [scrolled]: on every move; a scroll view tells only one listener, and the thumb is it. */
        fun wrap(scroll: ScrollView, scrolled: () -> Unit = {}): FrameLayout = FastScrollThumb(scroll, scrolled).frame()
    }
}
