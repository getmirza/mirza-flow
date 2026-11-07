package app.getmirza.qalam

/**
 * The part of a recording the timeline shows: [spanMs] starting at [startMs]. Zooming keeps the
 * instant under the fingers still; nothing leaves 0..[durationMs].
 */
class Viewport(durationMs: Long) {
    var durationMs: Long = durationMs.coerceAtLeast(0)
        private set
    var startMs: Long = 0
        private set
    var spanMs: Long = durationMs.coerceAtLeast(1)
        private set

    val endMs get() = startMs + spanMs
    val minSpanMs get() = minOf(MIN_SPAN_MS, durationMs.coerceAtLeast(1))
    val zoomed get() = spanMs < durationMs

    fun setDuration(ms: Long) {
        durationMs = ms.coerceAtLeast(0)
        if (spanMs > durationMs || spanMs <= 1) spanMs = durationMs.coerceAtLeast(1)
        clamp()
    }

    fun msToX(ms: Long, widthPx: Float): Float = (ms - startMs) * widthPx / spanMs
    fun xToMs(x: Float, widthPx: Float): Long = (startMs + (x * spanMs / widthPx)).toLong().coerceIn(0, durationMs)

    /** [factor] > 1 zooms in. [anchorMs] stays at the same place on screen. */
    fun zoom(factor: Float, anchorMs: Long) {
        if (factor <= 0f) return
        val anchorFraction = (anchorMs - startMs).toFloat() / spanMs
        spanMs = (spanMs / factor).toLong().coerceIn(minSpanMs, durationMs.coerceAtLeast(1))
        startMs = anchorMs - (anchorFraction * spanMs).toLong()
        clamp()
    }

    /** Slider position 0..1 (0 = whole recording, 1 = closest). */
    fun setZoomLevel(level: Float, anchorMs: Long) {
        val whole = durationMs.coerceAtLeast(1).toDouble()
        val closest = minSpanMs.toDouble()
        val span = whole * Math.pow(closest / whole, level.coerceIn(0f, 1f).toDouble())
        val anchorFraction = (anchorMs - startMs).toFloat() / spanMs
        spanMs = span.toLong().coerceIn(minSpanMs, durationMs.coerceAtLeast(1))
        startMs = anchorMs - (anchorFraction * spanMs).toLong()
        clamp()
    }

    fun zoomLevel(): Float {
        val whole = durationMs.coerceAtLeast(1).toDouble()
        val closest = minSpanMs.toDouble()
        if (whole <= closest) return 0f
        return (Math.log(spanMs / whole) / Math.log(closest / whole)).toFloat().coerceIn(0f, 1f)
    }

    fun panBy(deltaMs: Long) {
        startMs += deltaMs
        clamp()
    }

    fun moveTo(startMs: Long) {
        this.startMs = startMs
        clamp()
    }

    /** Scrolls only when [ms] is outside the middle of the view, so playback does not jitter the picture. */
    fun follow(ms: Long) {
        if (!zoomed) return
        if (ms < startMs || ms > startMs + spanMs * 8 / 10) moveTo(ms - spanMs / 5)
    }

    /** Puts back a view saved earlier (e.g. before the screen turned). */
    fun restore(startMs: Long, spanMs: Long) {
        this.spanMs = spanMs.coerceIn(minSpanMs, durationMs.coerceAtLeast(1))
        this.startMs = startMs
        clamp()
    }

    fun centerOn(ms: Long) = moveTo(ms - spanMs / 2)

    private fun clamp() {
        startMs = startMs.coerceIn(0, (durationMs - spanMs).coerceAtLeast(0))
    }

    companion object {
        const val MIN_SPAN_MS = 5_000L

        private val STEPS = longArrayOf(
            1_000, 2_000, 5_000, 10_000, 15_000, 30_000, 60_000, 120_000, 300_000,
            600_000, 900_000, 1_800_000, 3_600_000, 7_200_000,
        )

        /** Spacing of ruler ticks so that neighbours are at least [minPx] apart. */
        fun tickStepMs(spanMs: Long, widthPx: Float, minPx: Float): Long {
            val needed = spanMs * minPx / widthPx.coerceAtLeast(1f)
            return STEPS.firstOrNull { it >= needed } ?: STEPS.last()
        }
    }
}

/** Splits text into sentences and places each at the time it is probably spoken. */
object TranscriptSync {
    private val end = Regex("(?<=[.!?؟!۔\\n])\\s*")

    fun sentences(text: String): List<String> =
        text.trim().split(end).map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * For each of [sentences] (as [sentences] returns them for [text]), whether it starts a new line in [text], so the
     * page keeps the writer's lines: a heading, a list item or a checklist item each stays on its own line.
     */
    fun startsLine(text: String, sentences: List<String>): BooleanArray {
        var from = 0
        return BooleanArray(sentences.size) { i ->
            val at = text.indexOf(sentences[i], from).takeIf { it >= 0 } ?: return@BooleanArray false
            val before = text.substring(from, at)
            from = at + sentences[i].length
            i > 0 && before.contains('\n')
        }
    }

    /**
     * Start time of each sentence. Characters are spread over the time the speaker was talking
     * ([peaks]) or, when there is no loudness data, over the whole recording. It is an estimate until the
     * server returns real word times.
     */
    fun starts(sentences: List<String>, durationMs: Long, peaks: Peaks?): LongArray {
        val total = sentences.sumOf { it.length }.coerceAtLeast(1)
        var before = 0
        return LongArray(sentences.size) { i ->
            val fraction = before.toFloat() / total
            before += sentences[i].length
            if (peaks != null && peaks.values.isNotEmpty()) peaks.timeAtSpeechFraction(fraction) else (durationMs * fraction).toLong()
        }
    }

    /** Index of the sentence being spoken at [ms], or -1 with no sentences. */
    fun indexAt(starts: LongArray, ms: Long): Int {
        if (starts.isEmpty()) return -1
        var lo = 0
        var hi = starts.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (starts[mid] <= ms) lo = mid else hi = mid - 1
        }
        return lo
    }
}
