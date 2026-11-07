package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextUtils
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The recording laid out in time: sections on top, the waveform with the playhead and the user's
 * marks, a time ruler, and below it the lane of voice notes. Drag to move along it, pinch to zoom,
 * tap to jump. Time always runs left to right, as in every audio tool.
 */
class TimelineView(context: Context) : View(context) {
    interface Listener {
        fun onSeek(ms: Long)
        fun onMark(mark: Mark)
        fun onNote(note: VoiceNote)
        fun onSection(section: Section)
        fun onViewportChanged()
    }

    val viewport = Viewport(0)
    var listener: Listener? = null
    var peaks: Peaks? = null
        set(value) { field = value; invalidate() }
    var review: Review = Review()
        set(value) { field = value; invalidate() }
    var playheadMs: Long = 0
        set(value) { field = value; invalidate() }
    var playingNoteId: String? = null
        set(value) { field = value; invalidate() }
    /** A recording in progress: the view only shows, it does not pan, zoom or seek, and drops the empty-lane hints. */
    var live: Boolean = false
    var emptyMessage: String = tr("در حال آماده‌سازی موج صدا…", "Preparing the waveform…")
        set(value) { field = value; invalidate() }

    private val d = resources.displayMetrics.density
    private fun dp(v: Float) = v * d

    private val chipH = dp(22f)
    private val sectionsH = dp(24f)
    private val rulerH = dp(16f)
    private val voiceH = dp(28f)
    private val gap = dp(6f)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = UiStyle.typeface(600) }
    private val rect = RectF()
    private val dash = DashPathEffect(floatArrayOf(dp(4f), dp(3f)), 0f)

    private val sectionColors = intArrayOf(
        MirzaTokens.primary.main, MirzaTokens.info.main, MirzaTokens.success.main, MirzaTokens.warning.main,
    )

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            viewport.zoom(detector.scaleFactor, viewport.xToMs(detector.focusX, width.toFloat()))
            invalidate(); listener?.onViewportChanged()
            return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (live || scale.isInProgress || !viewport.zoomed) return false
            viewport.panBy((dx * viewport.spanMs / width.coerceAtLeast(1)).toLong())
            invalidate(); listener?.onViewportChanged()
            return true
        }
        override fun onSingleTapUp(e: MotionEvent): Boolean { tapped(e.x, e.y); return true }
    })

    init { layoutDirection = LAYOUT_DIRECTION_LTR }

    fun setDuration(ms: Long) {
        viewport.setDuration(ms)
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true)
        if (!live) scale.onTouchEvent(e)
        gestures.onTouchEvent(e)
        return true
    }

    // ---- Geometry -------------------------------------------------------------------------

    private val sectionsTop get() = chipH
    private val waveTop get() = sectionsTop + sectionsH + gap
    private val voiceTop get() = height - voiceH
    private val rulerTop get() = voiceTop - rulerH - gap / 2
    private val waveBottom get() = rulerTop - gap / 2

    private fun x(ms: Long) = viewport.msToX(ms, width.toFloat())

    private fun tapped(px: Float, py: Float) {
        val slop = dp(18f)
        if (py >= voiceTop) {
            review.notes.firstOrNull { n -> px in x(n.atMs) - slop / 2..x(n.atMs + n.durationMs).coerceAtLeast(x(n.atMs) + slop) + slop / 2 }
                ?.let { listener?.onNote(it); return }
        }
        if (py in sectionsTop..sectionsTop + sectionsH) {
            review.sections.firstOrNull { abs(x(it.atMs) - px) < slop }?.let { listener?.onSection(it); return }
        }
        if (py in sectionsTop..rulerTop) {
            review.marks.firstOrNull { abs(x(it.atMs) - px) < slop }?.let { listener?.onMark(it); return }
        }
        listener?.onSeek(viewport.xToMs(px, width.toFloat()))
    }

    // ---- Drawing --------------------------------------------------------------------------

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        if (w <= 0 || viewport.durationMs <= 0) return
        drawSections(c, w)
        drawWave(c, w)
        drawRuler(c, w)
        drawNotes(c, w)
        drawMarks(c, w)
        drawPlayhead(c, w)
    }

    private fun drawSections(c: Canvas, w: Float) {
        val list = review.sections
        text.textSize = dp(11f)
        list.forEachIndexed { i, s ->
            val end = list.getOrNull(i + 1)?.atMs ?: viewport.durationMs
            val left = x(s.atMs).coerceAtLeast(0f)
            val right = x(end).coerceAtMost(w)
            if (right <= 0f || left >= w || right - left < 2f) return@forEachIndexed
            val color = sectionColors[i % sectionColors.size]
            rect.set(left + dp(1f), sectionsTop, right - dp(1f), sectionsTop + sectionsH)
            paint.style = Paint.Style.FILL
            paint.color = MirzaTokens.alpha(color, 0.28f)
            c.drawRoundRect(rect, dp(6f), dp(6f), paint)
            paint.color = color
            c.drawRoundRect(rect.left, rect.top, rect.left + dp(3f), rect.bottom, dp(1.5f), dp(1.5f), paint)
            text.color = MirzaTokens.textPrimary
            val room = right - left - dp(14f)
            if (room > dp(24f)) {
                val label = TextUtils.ellipsize(s.title, android.text.TextPaint(text), room, TextUtils.TruncateAt.END).toString()
                c.drawText(label, left + dp(9f), sectionsTop + sectionsH / 2 + dp(4f), text)
            }
        }
        if (list.isEmpty() && !live) {
            text.color = MirzaTokens.grey500
            text.textSize = dp(11f)
            c.drawText(tr("بخش‌ها اینجا نشان داده می‌شوند", "Sections show here"), dp(4f), sectionsTop + sectionsH / 2 + dp(4f), text)
        }
    }

    private fun drawWave(c: Canvas, w: Float) {
        val p = peaks
        val top = waveTop
        val bottom = waveBottom
        val mid = (top + bottom) / 2
        val half = (bottom - top) / 2
        paint.style = Paint.Style.FILL
        // faint centre line so silence still reads as a timeline
        paint.color = MirzaTokens.alpha(MirzaTokens.grey500, 0.25f)
        c.drawRect(0f, mid - dp(0.5f), w, mid + dp(0.5f), paint)
        if (p == null) {
            text.color = MirzaTokens.textSecondary
            text.textSize = dp(12f)
            c.drawText(emptyMessage, (w / 2 - text.measureText(emptyMessage) / 2).coerceAtLeast(0f), mid + dp(4f), text)
            return
        }
        val barW = dp(2.5f)
        val step = barW + dp(1.5f)
        val playedX = x(playheadMs)
        var px = 0f
        while (px < w) {
            val from = viewport.xToMs(px, w)
            val to = viewport.xToMs(px + step, w)
            val v = p.maxBetween(from, to)
            val h = maxOf(dp(1.5f), sqrt(v) * half * 0.95f)
            paint.color = if (px + barW / 2 <= playedX) MirzaTokens.Accent.primary else MirzaTokens.alpha(MirzaTokens.grey400, 0.55f)
            c.drawRoundRect(px, mid - h, px + barW, mid + h, barW / 2, barW / 2, paint)
            px += step
        }
    }

    private fun drawRuler(c: Canvas, w: Float) {
        val step = Viewport.tickStepMs(viewport.spanMs, w, dp(64f))
        text.textSize = dp(10f)
        text.color = MirzaTokens.textSecondary
        paint.style = Paint.Style.FILL
        paint.color = MirzaTokens.alpha(MirzaTokens.grey500, 0.5f)
        var t = (viewport.startMs / step) * step
        while (t <= viewport.endMs) {
            val px = x(t)
            if (px in 0f..w) {
                c.drawRect(px - dp(0.5f), rulerTop, px + dp(0.5f), rulerTop + dp(4f), paint)
                val label = Dates.clock(t)
                val lw = text.measureText(label)
                c.drawText(label, (px - lw / 2).coerceIn(0f, w - lw), rulerTop + rulerH - dp(2f), text)
            }
            t += step
        }
    }

    private fun drawNotes(c: Canvas, w: Float) {
        paint.style = Paint.Style.FILL
        text.textSize = dp(10f)
        review.notes.forEach { n ->
            val left = x(n.atMs)
            val right = maxOf(x(n.atMs + n.durationMs), left + dp(34f))
            if (right < 0f || left > w) return@forEach
            val playing = n.id == playingNoteId
            rect.set(left, voiceTop + dp(2f), right, voiceTop + voiceH - dp(2f))
            paint.color = MirzaTokens.alpha(MirzaTokens.info.main, if (playing) 0.55f else 0.32f)
            c.drawRoundRect(rect, dp(7f), dp(7f), paint)
            paint.color = MirzaTokens.Accent.info
            c.drawCircle(left + dp(10f), rect.centerY(), dp(3.5f), paint)
            text.color = MirzaTokens.info.lighter
            c.drawText(Dates.clock(n.durationMs), left + dp(18f), rect.centerY() + dp(3.5f), text)
        }
        if (review.notes.isEmpty() && !live) {
            text.color = MirzaTokens.grey500
            text.textSize = dp(11f)
            c.drawText(tr("یادداشت‌های صوتی شما اینجا می‌نشینند", "Your voice notes show here"), dp(4f), voiceTop + voiceH / 2 + dp(4f), text)
        }
    }

    private fun drawMarks(c: Canvas, w: Float) {
        review.marks.forEach { m ->
            val px = x(m.atMs)
            if (px < -dp(10f) || px > w + dp(10f)) return@forEach
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1.5f)
            paint.color = MirzaTokens.Accent.warning
            paint.pathEffect = dash
            val path = Path().apply { moveTo(px, sectionsTop + sectionsH); lineTo(px, rulerTop) }
            c.drawPath(path, paint)
            paint.pathEffect = null
            paint.style = Paint.Style.FILL
            c.drawCircle(px, sectionsTop + sectionsH + dp(2f), dp(5f), paint)
            if (m.note.isNotBlank()) {
                paint.color = MirzaTokens.warning.dark
                c.drawCircle(px, sectionsTop + sectionsH + dp(2f), dp(2f), paint)
            }
        }
    }

    private fun drawPlayhead(c: Canvas, w: Float) {
        val px = x(playheadMs)
        if (px < -dp(2f) || px > w + dp(2f)) return
        paint.style = Paint.Style.FILL
        paint.color = MirzaTokens.textPrimary
        c.drawRect(px - dp(1f), chipH - dp(2f), px + dp(1f), rulerTop, paint)
        val label = Dates.clock(playheadMs)
        text.textSize = dp(11f)
        text.color = MirzaTokens.background
        val cw = text.measureText(label) + dp(14f)
        val left = (px - cw / 2).coerceIn(0f, w - cw)
        rect.set(left, 0f, left + cw, chipH - dp(2f))
        c.drawRoundRect(rect, dp(7f), dp(7f), paint)
        c.drawText(label, left + dp(7f), chipH - dp(8f), text)
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val h = MeasureSpec.getSize(heightSpec).takeIf { MeasureSpec.getMode(heightSpec) != MeasureSpec.UNSPECIFIED } ?: dp(240f).toInt()
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), h.coerceAtLeast(dp(180f).toInt()))
    }
}

/** The whole recording in one thin strip, with the part the timeline shows outlined; drag to jump around. */
class OverviewView(context: Context) : View(context) {
    var peaks: Peaks? = null
        set(value) { field = value; invalidate() }
    var viewport: Viewport? = null
    var playheadMs: Long = 0
        set(value) { field = value; invalidate() }
    var onMove: ((centerMs: Long) -> Unit)? = null
    /** Instants the user flagged, drawn as thin ticks. */
    var markTimes: List<Long> = emptyList()
        set(value) { field = value; invalidate() }

    private val d = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init { layoutDirection = LAYOUT_DIRECTION_LTR }

    override fun onDraw(c: Canvas) {
        val vp = viewport ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0 || vp.durationMs <= 0) return
        rect.set(0f, 0f, w, h)
        paint.style = Paint.Style.FILL
        paint.color = MirzaTokens.alpha(MirzaTokens.grey500, 0.14f)
        c.drawRoundRect(rect, 6 * d, 6 * d, paint)
        peaks?.let { p ->
            val step = 3 * d
            var px = 0f
            paint.color = MirzaTokens.alpha(MirzaTokens.grey400, 0.7f)
            while (px < w) {
                val v = p.maxBetween((px / w * vp.durationMs).toLong(), ((px + step) / w * vp.durationMs).toLong())
                val bh = maxOf(1.5f * d, sqrt(v) * h * 0.8f)
                c.drawRect(px, (h - bh) / 2, px + 2 * d, (h + bh) / 2, paint)
                px += step
            }
        }
        paint.color = MirzaTokens.Accent.warning
        markTimes.forEach { m -> val mx = m.toFloat() / vp.durationMs * w; c.drawRect(mx - d, 0f, mx + d, h, paint) }
        val left = vp.startMs.toFloat() / vp.durationMs * w
        val right = vp.endMs.toFloat() / vp.durationMs * w
        rect.set(left, 1.5f * d, maxOf(right, left + 6 * d), h - 1.5f * d)
        paint.color = MirzaTokens.alpha(MirzaTokens.primary.main, 0.25f)
        c.drawRoundRect(rect, 5 * d, 5 * d, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * d
        paint.color = MirzaTokens.Accent.primary
        c.drawRoundRect(rect, 5 * d, 5 * d, paint)
        paint.style = Paint.Style.FILL
        paint.color = MirzaTokens.textPrimary
        val ph = playheadMs.toFloat() / vp.durationMs * w
        c.drawRect(ph - d, 0f, ph + d, h, paint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val vp = viewport ?: return false
        parent?.requestDisallowInterceptTouchEvent(true)
        if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE) {
            onMove?.invoke((e.x / width.coerceAtLeast(1) * vp.durationMs).toLong().coerceIn(0, vp.durationMs))
        }
        return true
    }
}
