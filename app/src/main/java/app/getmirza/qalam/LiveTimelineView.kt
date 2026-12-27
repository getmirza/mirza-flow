package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs

/**
 * Which stretch of the recording the live timeline shows (plan §5.3). "Now" sits at three quarters of the width:
 * the past slides left and the empty quarter on the right shows that time is moving. The window is 30 seconds
 * by default; a pinch makes it 10 to 120 seconds, which also changes how fast the bars move. Dragging to the right
 * looks back in time and stops following "now" until [backToNow].
 */
class LiveWindow {
    var spanMs = DEFAULT_SPAN_MS
        private set
    var following = true
        private set
    /** The moment drawn at the "now" line: the present while following, otherwise where the user dragged to. */
    var endMs = 0L
        private set
    private var nowMs = 0L

    fun update(nowMs: Long) {
        this.nowMs = nowMs
        if (following) endMs = nowMs
    }

    private val leftMs get() = endMs - (spanMs * NOW_AT).toLong()

    fun xOf(ms: Long, widthPx: Float): Float = (ms - leftMs).toFloat() / spanMs * widthPx
    fun msAt(xPx: Float, widthPx: Float): Long = leftMs + (xPx / widthPx * spanMs).toLong()

    fun zoomBy(factor: Float) {
        spanMs = (spanMs * factor).toLong().coerceIn(MIN_SPAN_MS, MAX_SPAN_MS)
    }

    /** A drag of [dxPx] (to the right is positive: back in time). Past "now" it follows again. */
    fun dragBy(dxPx: Float, widthPx: Float) {
        val moved = endMs - (dxPx / widthPx * spanMs).toLong()
        if (moved >= nowMs) return backToNow()
        endMs = moved.coerceAtLeast(0)
        following = false
    }

    fun backToNow() {
        following = true
        endMs = nowMs
    }

    companion object {
        const val DEFAULT_SPAN_MS = 30_000L
        const val MIN_SPAN_MS = 10_000L
        const val MAX_SPAN_MS = 120_000L
        const val NOW_AT = 0.75f

        /** The ruler's step: 5 seconds when zoomed in, 10 normally, 30 when zoomed out. */
        fun tickStep(spanMs: Long): Long = when {
            spanMs <= 15_000 -> 5_000
            spanMs <= 60_000 -> 10_000
            else -> 30_000
        }
    }
}

/**
 * The live timeline of the recording page (plan §5.3): one bar every few pixels, mirrored around the middle, its
 * height the loudness in decibels. Bars under the room's noise + 6 dB are grey (silence); louder ones take the five
 * colours of the app icon, from quiet to loud. The room's noise is a faint dashed line; a ruler with times runs
 * along the bottom; marks are yellow lines with a bookmark, voice notes a green stretch.
 *
 * A tap on the wave puts a mark at that moment; a tap near a mark opens it. Time runs left to right, as in every
 * audio tool, also in the Persian page. It redraws about 30 times a second while it is on screen.
 */
class LiveTimelineView(context: Context, private val levels: LiveLevels, private val nowMs: () -> Long) : View(context) {
    interface Listener {
        fun onMarkAt(ms: Long)
        fun onMark(mark: Mark)
        fun onFollowChanged(following: Boolean)
    }

    var listener: Listener? = null
    var marks: List<Mark> = emptyList()
        set(value) { field = value; invalidate() }
    var notes: List<VoiceNote> = emptyList()
        set(value) { field = value; invalidate() }
    /** False while paused or ended: the picture stops moving, but can still be dragged and zoomed. */
    var running = true

    val window = LiveWindow()

    private val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val floorLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(context.dp(4).toFloat(), context.dp(4).toFloat()), 0f)
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = context.dp(10).toFloat()
    }
    private val step = context.dp(4).toFloat()
    private val rulerHeight = context.dp(16).toFloat()
    private val markIconSize = context.dp(14)
    private val markIcon = context.getDrawable(Icon.MARK.res)?.mutate()?.apply {
        colorFilter = android.graphics.PorterDuffColorFilter(MirzaTokens.Accent.warning, android.graphics.PorterDuff.Mode.SRC_IN)
    }
    private var peakBuf = FloatArray(0)
    private var rmsBuf = FloatArray(0)
    private var wasFollowing = true

    init {
        layoutDirection = LAYOUT_DIRECTION_LTR
        contentDescription = tr("موج زنده‌ی ضبط؛ برای گذاشتن نشانه روی آن بزنید", "Live waveform of the recording; tap it to add a mark")
    }

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            // Fingers apart (factor > 1) = zoom in = fewer seconds.
            window.zoomBy(1f / d.scaleFactor)
            invalidate()
            return true
        }
    })

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (scale.isInProgress) return false
            window.dragBy(-dx, width.toFloat())
            notifyFollow()
            invalidate()
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val w = width.toFloat()
            val near = marks.minByOrNull { abs(window.xOf(it.atMs, w) - e.x) }
            if (near != null && abs(window.xOf(near.atMs, w) - e.x) <= context.dp(16)) {
                listener?.onMark(near)
                return true
            }
            val ms = window.msAt(e.x, w)
            if (ms in 0..nowMs()) listener?.onMarkAt(ms)
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        scale.onTouchEvent(event)
        gestures.onTouchEvent(event)
        return true
    }

    fun backToNow() {
        window.backToNow()
        notifyFollow()
        invalidate()
    }

    private fun notifyFollow() {
        if (window.following != wasFollowing) {
            wasFollowing = window.following
            listener?.onFollowChanged(window.following)
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val now = nowMs()
        window.update(now)
        val waveH = height - rulerHeight
        val mid = waveH / 2

        // The bars: each covers as many 50 ms slices as fall under its few pixels.
        val bars = (w / step).toInt()
        val firstMs = window.msAt(0f, w).coerceAtLeast(0)
        val lastMs = minOf(window.msAt(w, w), now)
        val from = (firstMs / Loudness.SLICE_MS).toInt()
        val count = ((lastMs / Loudness.SLICE_MS).toInt() - from + 1).coerceAtLeast(0)
        if (peakBuf.size < count) { peakBuf = FloatArray(count); rmsBuf = FloatArray(count) }
        val n = levels.read(from, count, peakBuf, rmsBuf)
        val floorDb = levels.noiseFloor(window.endMs)
        bar.strokeWidth = context.dp(2).toFloat()
        for (b in 0 until bars) {
            val x = step * (b + 0.5f)
            val a = window.msAt(step * b, w)
            val z = window.msAt(step * (b + 1), w)
            if (z <= 0 || a > lastMs) continue
            val i0 = ((a.coerceAtLeast(0) / Loudness.SLICE_MS).toInt() - from).coerceIn(0, maxOf(0, n - 1))
            val i1 = ((z / Loudness.SLICE_MS).toInt() - from).coerceIn(i0, maxOf(0, n - 1))
            if (n == 0) break
            var peak = Loudness.FLOOR_DB
            var rms = Loudness.FLOOR_DB
            for (i in i0..i1) { if (peakBuf[i] > peak) peak = peakBuf[i]; if (rmsBuf[i] > rms) rms = rmsBuf[i] }
            val h = maxOf(bar.strokeWidth, Loudness.height(peak) * (waveH - context.dp(4)))
            val voice = rms >= floorDb + Loudness.VOICE_ABOVE_FLOOR_DB
            bar.color = if (!voice) MirzaTokens.divider else MirzaTokens.wave[(Loudness.height(rms) * 4.99f).toInt().coerceIn(0, 4)]
            c.drawLine(x, mid - h / 2, x, mid + h / 2, bar)
        }

        // The room's noise, mirrored like the bars.
        val floorH = Loudness.height(floorDb) * (waveH - context.dp(4)) / 2
        if (floorH > context.dp(1)) {
            floorLine.color = MirzaTokens.alpha(MirzaTokens.textSecondary, 0.35f)
            floorLine.strokeWidth = context.dp(1).toFloat()
            c.drawLine(0f, mid - floorH, w, mid - floorH, floorLine)
            c.drawLine(0f, mid + floorH, w, mid + floorH, floorLine)
        }

        // Voice notes: a green stretch; marks: a yellow line with a bookmark on top.
        line.color = MirzaTokens.alpha(MirzaTokens.success.main, 0.22f)
        notes.forEach { note ->
            val x0 = window.xOf(note.atMs, w)
            val x1 = window.xOf(note.atMs + note.durationMs, w).coerceAtLeast(x0 + context.dp(2))
            if (x1 >= 0 && x0 <= w) c.drawRect(x0, 0f, x1, waveH, line)
        }
        line.color = MirzaTokens.Accent.warning
        line.strokeWidth = context.dp(2).toFloat()
        marks.forEach { m ->
            val x = window.xOf(m.atMs, w)
            if (x < -markIconSize || x > w + markIconSize) return@forEach
            c.drawLine(x, markIconSize.toFloat(), x, waveH, line)
            markIcon?.let { d -> val left = (x - markIconSize / 2f).toInt(); d.setBounds(left, 0, left + markIconSize, markIconSize); d.draw(c) }
        }

        // "Now": a thin line; while looking back it is where the present would be, if on screen.
        line.color = MirzaTokens.alpha(MirzaTokens.textPrimary, if (window.following) 0.7f else 0.35f)
        line.strokeWidth = context.dp(1).toFloat()
        val nowX = window.xOf(now, w)
        if (nowX in 0f..w) c.drawLine(nowX, 0f, nowX, waveH, line)

        // The ruler: a tick and a time every 5, 10 or 30 seconds.
        val tick = LiveWindow.tickStep(window.spanMs)
        label.color = MirzaTokens.textSecondary
        line.color = MirzaTokens.divider
        var t = (maxOf(0L, window.msAt(0f, w)) / tick) * tick
        while (t <= window.msAt(w, w)) {
            val x = window.xOf(t, w)
            if (x >= 0) {
                c.drawLine(x, waveH, x, waveH + context.dp(4), line)
                val text = Dates.clock(t)
                val tw = label.measureText(text)
                c.drawText(text, (x - tw / 2).coerceIn(0f, w - tw), height.toFloat() - context.dp(2), label)
            }
            t += tick
        }

        if (running && isShown) postInvalidateDelayed(FRAME_MS)
    }

    companion object {
        /** About 30 frames a second: enough for bars moving a few pixels a frame. */
        private const val FRAME_MS = 33L
    }
}
