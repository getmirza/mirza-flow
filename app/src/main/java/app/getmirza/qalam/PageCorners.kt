package app.getmirza.qalam

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** A point on a photo, in pixels. */
data class PagePoint(val x: Float, val y: Float)

/**
 * The plain arithmetic of the document scanner, kept apart from Android so it is tested on the
 * computer. Mirrors `lab/scanner/edges_litert.py` and `flatten.py` line by line.
 */
object PageCorners {
    /** Heat above this counts as "a corner is here" (the model's own setting). */
    const val HEAT_THRESHOLD = 0.3f

    /** Returns the 4 points as top-left, top-right, bottom-right, bottom-left. */
    fun order(points: List<PagePoint>): List<PagePoint> {
        require(points.size == 4) { "a page has 4 corners, got ${points.size}" }
        val cx = points.sumOf { it.x.toDouble() } / 4
        val cy = points.sumOf { it.y.toDouble() } / 4
        // Clockwise on screen (y grows downwards), starting anywhere...
        val around = points.sortedBy { kotlin.math.atan2(it.y - cy, it.x - cx) }
        // ...then start at the top-left, which has the smallest x + y.
        val start = around.indices.minBy { around[it].x + around[it].y }
        return List(4) { around[(start + it) % 4] }
    }

    /**
     * Weighted centre of the biggest patch hotter than [threshold] in one corner's heat map
     * ([heat] is [width] x [height], row by row), in heat-map pixels. Null when nothing is hot:
     * the model does not see that corner.
     */
    fun hottestPatchCentre(heat: FloatArray, width: Int, height: Int, threshold: Float = HEAT_THRESHOLD): PagePoint? {
        require(heat.size == width * height)
        val patchOf = IntArray(heat.size) { -1 } // which patch each pixel belongs to; -1 = cold or not seen yet
        val queue = IntArray(heat.size)
        var bestPatch = -1
        var bestSize = 0
        var patches = 0
        for (seed in heat.indices) {
            if (heat[seed] <= threshold || patchOf[seed] != -1) continue
            // Flood-fill one patch (8 neighbours), counting its pixels.
            val patch = patches++
            var head = 0
            var tail = 0
            queue[tail++] = seed
            patchOf[seed] = patch
            while (head < tail) {
                val at = queue[head++]
                val x = at % width
                val y = at / width
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx
                    val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= width || ny >= height) continue
                    val next = ny * width + nx
                    if (heat[next] > threshold && patchOf[next] == -1) {
                        patchOf[next] = patch
                        queue[tail++] = next
                    }
                }
            }
            if (tail > bestSize) {
                bestSize = tail
                bestPatch = patch
            }
        }
        if (bestPatch < 0) return null
        var sum = 0.0
        var sx = 0.0
        var sy = 0.0
        for (i in heat.indices) {
            if (patchOf[i] != bestPatch) continue
            sum += heat[i]
            sx += (i % width) * heat[i].toDouble()
            sy += (i / width) * heat[i].toDouble()
        }
        return PagePoint((sx / sum).toFloat(), (sy / sum).toFloat())
    }

    /** Size of the flat page cut out along [corners] (tl, tr, br, bl): the longer of each pair of sides. */
    fun flatSize(corners: List<PagePoint>): Pair<Int, Int> {
        val (tl, tr, br, bl) = corners
        val width = max(distance(tl, tr), distance(bl, br))
        val height = max(distance(tl, bl), distance(tr, br))
        return width.roundToInt().coerceAtLeast(1) to height.roundToInt().coerceAtLeast(1)
    }

    /** How far the middle of the top and of the bottom edge stand off the straight line between their corners. */
    data class Bend(val top: PagePoint, val bottom: PagePoint) {
        fun scaled(s: Float) = Bend(PagePoint(top.x * s, top.y * s), PagePoint(bottom.x * s, bottom.y * s))
        val isFlat: Boolean get() = hypot(top.x, top.y) < 1f && hypot(bottom.x, bottom.y) < 1f

        companion object {
            val NONE = Bend(PagePoint(0f, 0f), PagePoint(0f, 0f))
        }
    }

    /**
     * Where each point of the flat page is found on the photo, for paper that bows (a book, a curled sheet).
     * [u] runs left to right and [v] top to bottom, 0..1. The flat perspective of the four corners, plus the
     * bow of the top and bottom edges blended between them (a parabola, highest in the middle).
     */
    fun bentPoint(corners: List<PagePoint>, bend: Bend, u: Float, v: Float): PagePoint {
        val (p0, p1, p2, p3) = corners
        // Perspective map of the unit square onto the four corners (Heckbert).
        val sx = p0.x - p1.x + p2.x - p3.x
        val sy = p0.y - p1.y + p2.y - p3.y
        val dx1 = p1.x - p2.x
        val dx2 = p3.x - p2.x
        val dy1 = p1.y - p2.y
        val dy2 = p3.y - p2.y
        val det = dx1 * dy2 - dx2 * dy1
        val g = if (det == 0f) 0f else (sx * dy2 - dx2 * sy) / det
        val h = if (det == 0f) 0f else (dx1 * sy - sx * dy1) / det
        val w = g * u + h * v + 1
        val x = ((p1.x - p0.x + g * p1.x) * u + (p3.x - p0.x + h * p3.x) * v + p0.x) / w
        val y = ((p1.y - p0.y + g * p1.y) * u + (p3.y - p0.y + h * p3.y) * v + p0.y) / w
        val bow = 4 * u * (1 - u)
        return PagePoint(
            x + bow * ((1 - v) * bend.top.x + v * bend.bottom.x),
            y + bow * ((1 - v) * bend.top.y + v * bend.bottom.y),
        )
    }

    /**
     * The size of the flat page of bent paper, and for [columns] + 1 evenly spaced places across it the [bentPoint]
     * `u` to take. Even steps along the paper, not along the photo: the print crowded into the bow opens up again.
     */
    fun bentColumns(corners: List<PagePoint>, bend: Bend, columns: Int): Pair<Pair<Int, Int>, FloatArray> {
        val samples = 200
        fun along(v: Float): FloatArray {
            val out = FloatArray(samples + 1)
            var last = bentPoint(corners, bend, 0f, v)
            for (i in 1..samples) {
                val next = bentPoint(corners, bend, i.toFloat() / samples, v)
                out[i] = out[i - 1] + distance(last, next)
                last = next
            }
            return out
        }
        val top = along(0f)
        val bottom = along(1f)
        val middle = along(0.5f)
        val width = max(top[samples], bottom[samples]).roundToInt().coerceAtLeast(1)
        var i = 0
        val us = FloatArray(columns + 1) { c ->
            val want = middle[samples] * c / columns
            while (i < samples - 1 && middle[i + 1] < want) i++
            val step = middle[i + 1] - middle[i]
            ((i + if (step > 0) ((want - middle[i]) / step).coerceIn(0f, 1f) else 0f) / samples)
        }
        us[columns] = 1f
        return (width to flatSize(corners).second) to us
    }

    fun distance(a: PagePoint, b: PagePoint): Float = hypot(a.x - b.x, a.y - b.y)

    /**
     * A point of a camera frame ([width] x [height], as the sensor gives it) on the same frame turned
     * upright by [degrees] clockwise (0, 90, 180 or 270), as the person sees it.
     */
    fun rotate(p: PagePoint, width: Int, height: Int, degrees: Int): PagePoint = when ((degrees % 360 + 360) % 360) {
        90 -> PagePoint(height - p.y, p.x)
        180 -> PagePoint(width - p.x, height - p.y)
        270 -> PagePoint(p.y, width - p.x)
        else -> p
    }

    /** Where a picture of [width] x [height] lands when it fills a [viewWidth] x [viewHeight] view, cropped in the middle. */
    fun fillCenter(p: PagePoint, width: Int, height: Int, viewWidth: Int, viewHeight: Int): PagePoint {
        val scale = max(viewWidth.toFloat() / width, viewHeight.toFloat() / height)
        return PagePoint(p.x * scale + (viewWidth - width * scale) / 2, p.y * scale + (viewHeight - height * scale) / 2)
    }
}
