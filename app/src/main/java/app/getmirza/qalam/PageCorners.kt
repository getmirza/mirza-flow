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
