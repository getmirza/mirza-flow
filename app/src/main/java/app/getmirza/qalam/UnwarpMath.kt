package app.getmirza.qalam

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A sheet of knots laid evenly over the flat page, [columns] across and [rows] down: knot (c, r) says where that place
 * of the page is on a picture ([x] and [y], row by row). Between knots the place is blended from the four around it.
 */
class Knots(val columns: Int, val rows: Int, val x: FloatArray, val y: FloatArray) {
    init {
        require(columns >= 2 && rows >= 2 && x.size == columns * rows && y.size == columns * rows)
    }

    fun scaled(sx: Float, sy: Float) = Knots(columns, rows, FloatArray(x.size) { x[it] * sx }, FloatArray(y.size) { y[it] * sy })
}

/**
 * The plain arithmetic of «صاف‌کردن خودکار خمیدگی» ([PageUnwarp]), kept apart from Android so it is tested on the
 * computer. It does what the UVDoc code does with the model's answer (`bilinear_unwarping` in its utils.py): the
 * knots are spread over the page with `interpolate(bilinear, align_corners=True)` and the picture is read with
 * `grid_sample(align_corners=True)`; outside the picture its edge repeats.
 */
object UnwarpMath {
    /** Paper whose lines bow less than this share of their length is flat: the model would only add a slight wobble. */
    const val BENT_FROM = 0.01f

    /** The model's answer ([grid]: all x, then all y, each in -1..1 of its picture) as knots in 0..1 of that picture. */
    fun knots(grid: FloatArray, columns: Int, rows: Int): Knots {
        val n = columns * rows
        require(grid.size == 2 * n)
        return Knots(columns, rows, FloatArray(n) { (grid[it] + 1) / 2 }, FloatArray(n) { (grid[n + it] + 1) / 2 })
    }

    /**
     * How bent the paper is: for each line of knots, how far it stands off the straight line between its two ends, as
     * a share of that length; averaged over the lines across and over the lines down, the larger of the two. A flat
     * sheet seen at any angle gives straight lines, so about 0. [k] in pixels (not 0..1, which would stretch one way).
     */
    fun bow(k: Knots): Float {
        fun line(first: Int, step: Int, count: Int): Float {
            val last = first + step * (count - 1)
            val dx = k.x[last] - k.x[first]
            val dy = k.y[last] - k.y[first]
            val length = hypot(dx, dy)
            if (length == 0f) return 0f
            var worst = 0f
            for (i in 1 until count - 1) {
                val at = first + step * i
                worst = max(worst, abs((k.x[at] - k.x[first]) * dy - (k.y[at] - k.y[first]) * dx) / length)
            }
            return worst / length
        }
        var across = 0f
        for (r in 0 until k.rows) across += line(r * k.columns, 1, k.columns)
        var down = 0f
        for (c in 0 until k.columns) down += line(c, k.columns, k.rows)
        return max(across / k.rows, down / k.columns)
    }

    fun isBent(k: Knots): Boolean = bow(k) >= BENT_FROM

    /** The room [widened] leaves on each side, as a share of the wider picture. */
    fun margin(times: Float): Float = (1 - 1 / times) / 2

    /**
     * The size of the flat page: as wide as its lines of knots are long on the picture (the average), and as tall,
     * made smaller when its long side would pass [maxSide]. [k] in pixels.
     */
    fun flatSize(k: Knots, maxSide: Int): Pair<Int, Int> {
        var width = 0f
        for (r in 0 until k.rows) for (c in 1 until k.columns) {
            val i = r * k.columns + c
            width += hypot(k.x[i] - k.x[i - 1], k.y[i] - k.y[i - 1])
        }
        var height = 0f
        for (c in 0 until k.columns) for (r in 1 until k.rows) {
            val i = r * k.columns + c
            height += hypot(k.x[i] - k.x[i - k.columns], k.y[i] - k.y[i - k.columns])
        }
        width /= k.rows
        height /= k.columns
        val shrink = min(1f, maxSide / max(width, height))
        return (width * shrink).roundToInt().coerceAtLeast(1) to (height * shrink).roundToInt().coerceAtLeast(1)
    }

    /** The sheet at ([s], [t]) in 0..1 of the flat page; past its edge the last step goes on straight. */
    fun at(k: Knots, s: Float, t: Float): PagePoint {
        val gx = s * (k.columns - 1)
        val gy = t * (k.rows - 1)
        val i = kotlin.math.floor(gx).toInt().coerceIn(0, k.columns - 2)
        val j = kotlin.math.floor(gy).toInt().coerceIn(0, k.rows - 2)
        val a = gx - i
        val b = gy - j
        val p = j * k.columns + i
        val q = p + k.columns
        return PagePoint(
            (k.x[p] * (1 - a) + k.x[p + 1] * a) * (1 - b) + (k.x[q] * (1 - a) + k.x[q + 1] * a) * b,
            (k.y[p] * (1 - a) + k.y[p + 1] * a) * (1 - b) + (k.y[q] * (1 - a) + k.y[q + 1] * a) * b,
        )
    }

    /**
     * The model's sheet made to end at the user's corners. The model saw the page with [margin] of room on every side
     * ([k] in 0..1 of that picture, so the user's corners are at [margin] and 1 - [margin]) and chose the page's edge
     * itself: usually the same edge, but when the user cut a strip off on purpose the model would bring it back. So
     * the part of the sheet between the user's corners is taken; the model only says how the paper is bent.
     *
     * Null when the model's page is another page than the user's (its corners are farther from the user's than the
     * room it was given: a small part of a page, or a page it could not make out). Then its sheet says nothing about
     * the user's cut, and the plain cut is used.
     */
    fun fitted(k: Knots, margin: Float): Knots? {
        val last = k.x.size - 1
        val want = listOf(PagePoint(margin, margin), PagePoint(1 - margin, margin), PagePoint(1 - margin, 1 - margin), PagePoint(margin, 1 - margin))
        val got = listOf(0, k.columns - 1, last, last - (k.columns - 1))
        for (c in 0 until 4) {
            if (max(abs(k.x[got[c]] - want[c].x), abs(k.y[got[c]] - want[c].y)) > margin) return null
        }
        // Where on the flat page each of the user's corners is: step towards it until the sheet lands on it.
        val across = FloatArray(4)
        val down = FloatArray(4)
        for (c in 0 until 4) {
            var s = if (c == 0 || c == 3) 0f else 1f
            var t = if (c < 2) 0f else 1f
            repeat(30) {
                val p = at(k, s, t)
                s = (s + (want[c].x - p.x) / (1 - 2 * margin)).coerceIn(-0.5f, 1.5f)
                t = (t + (want[c].y - p.y) / (1 - 2 * margin)).coerceIn(-0.5f, 1.5f)
            }
            val p = at(k, s, t)
            if (!(hypot(p.x - want[c].x, p.y - want[c].y) < 0.002f)) return null // never settled
            across[c] = s
            down[c] = t
        }
        val left = (across[0] + across[3]) / 2
        val right = (across[1] + across[2]) / 2
        val top = (down[0] + down[1]) / 2
        val bottom = (down[3] + down[2]) / 2
        val x = FloatArray(k.x.size)
        val y = FloatArray(k.y.size)
        for (r in 0 until k.rows) for (c in 0 until k.columns) {
            val p = at(k, left + (right - left) * c / (k.columns - 1), top + (bottom - top) * r / (k.rows - 1))
            x[r * k.columns + c] = p.x
            y[r * k.columns + c] = p.y
        }
        return Knots(k.columns, k.rows, x, y)
    }

    /** The same sheet with [times] as many steps between knots; the places between the old knots do not move. */
    fun finer(k: Knots, times: Int): Knots {
        val columns = (k.columns - 1) * times + 1
        val rows = (k.rows - 1) * times + 1
        val x = FloatArray(columns * rows)
        val y = FloatArray(columns * rows)
        for (r in 0 until rows) for (c in 0 until columns) {
            val i = min(c / times, k.columns - 2)
            val j = min(r / times, k.rows - 2)
            val s = (c - i * times).toFloat() / times
            val t = (r - j * times).toFloat() / times
            val a = j * k.columns + i
            val b = a + k.columns
            x[r * columns + c] = (k.x[a] * (1 - s) + k.x[a + 1] * s) * (1 - t) + (k.x[b] * (1 - s) + k.x[b + 1] * s) * t
            y[r * columns + c] = (k.y[a] * (1 - s) + k.y[a + 1] * s) * (1 - t) + (k.y[b] * (1 - s) + k.y[b + 1] * s) * t
        }
        return Knots(columns, rows, x, y)
    }

    /**
     * Knots in 0..1 of the page cut straight along [corners] become knots on the photo itself, so the photo is read
     * only once (no first cut that a second step would blur again).
     */
    fun onPhoto(k: Knots, corners: List<PagePoint>): Knots {
        val x = FloatArray(k.x.size)
        val y = FloatArray(k.y.size)
        for (i in k.x.indices) {
            val p = PageCorners.bentPoint(corners, PageCorners.Bend.NONE, k.x[i], k.y[i])
            x[i] = p.x
            y[i] = p.y
        }
        return Knots(k.columns, k.rows, x, y)
    }

    /** [corners] moved away from their middle: [times] 1.1 leaves a twentieth of the page free on every side. */
    fun widened(corners: List<PagePoint>, times: Float): List<PagePoint> {
        val cx = corners.map { it.x }.average().toFloat()
        val cy = corners.map { it.y }.average().toFloat()
        return corners.map { PagePoint(cx + (it.x - cx) * times, cy + (it.y - cy) * times) }
    }

    /**
     * The part of a [photoWidth] x [photoHeight] photo that rows [top] until [top] + [count] of the flat page
     * ([height] rows in all) are read from: left, top, right, bottom, the last two not included.
     */
    fun window(k: Knots, height: Int, top: Int, count: Int, photoWidth: Int, photoHeight: Int): IntArray {
        val step = if (height > 1) (k.rows - 1f) / (height - 1) else 0f
        val first = (top * step).toInt().coerceIn(0, k.rows - 2)
        val last = min(((top + count - 1) * step).toInt() + 1, k.rows - 1)
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in first * k.columns until (last + 1) * k.columns) {
            minX = min(minX, k.x[i]); maxX = max(maxX, k.x[i])
            minY = min(minY, k.y[i]); maxY = max(maxY, k.y[i])
        }
        // One pixel more on each side: the neighbour that is blended in, and a hair of rounding.
        fun low(v: Float, size: Int) = (v.coerceIn(0f, size - 1f).toInt() - 1).coerceAtLeast(0)
        fun high(v: Float, size: Int) = (v.coerceIn(0f, size - 1f).toInt() + 3).coerceAtMost(size)
        return intArrayOf(low(minX, photoWidth), low(minY, photoHeight), high(maxX, photoWidth), high(maxY, photoHeight))
    }

    /**
     * Fills [out] ([width] pixels a row) with rows [top] until [top] + [count] of the flat page of [width] x [height]:
     * every pixel is read from the photo at the place the knots give, blended from the four pixels around it.
     * [photo] holds the photo's pixels inside [window] (from [window] for the same rows), row by row.
     */
    fun remapRows(k: Knots, width: Int, height: Int, top: Int, count: Int, photo: IntArray, window: IntArray, photoWidth: Int, photoHeight: Int, out: IntArray) {
        val left = window[0]
        val up = window[1]
        val stride = window[2] - left
        val lastX = photoWidth - 1
        val lastY = photoHeight - 1
        val stepX = if (width > 1) (k.columns - 1f) / (width - 1) else 0f
        val stepY = if (height > 1) (k.rows - 1f) / (height - 1) else 0f
        val xs = FloatArray(k.columns)
        val ys = FloatArray(k.columns)
        var at = 0
        for (row in top until top + count) {
            // This row's own line of knots, blended from the line above and the line below it.
            val gy = row * stepY
            val j = min(gy.toInt(), k.rows - 2)
            val t = gy - j
            for (c in 0 until k.columns) {
                val a = j * k.columns + c
                val b = a + k.columns
                xs[c] = k.x[a] + (k.x[b] - k.x[a]) * t
                ys[c] = k.y[a] + (k.y[b] - k.y[a]) * t
            }
            for (column in 0 until width) {
                val gx = column * stepX
                val i = min(gx.toInt(), k.columns - 2)
                val s = gx - i
                val px = min(max(xs[i] + (xs[i + 1] - xs[i]) * s, 0f), lastX.toFloat())
                val py = min(max(ys[i] + (ys[i + 1] - ys[i]) * s, 0f), lastY.toFloat())
                val x0 = px.toInt()
                val y0 = py.toInt()
                val fx = ((px - x0) * 256 + 0.5f).toInt()
                val fy = ((py - y0) * 256 + 0.5f).toInt()
                val row0 = (y0 - up) * stride - left
                val row1 = (min(y0 + 1, lastY) - up) * stride - left
                val x1 = min(x0 + 1, lastX)
                val a = photo[row0 + x0]
                val b = photo[row0 + x1]
                val c = photo[row1 + x0]
                val d = photo[row1 + x1]
                val wa = (256 - fx) * (256 - fy)
                val wb = fx * (256 - fy)
                val wc = (256 - fx) * fy
                val wd = fx * fy
                val red = ((a shr 16 and 255) * wa + (b shr 16 and 255) * wb + (c shr 16 and 255) * wc + (d shr 16 and 255) * wd + 32768) shr 16
                val green = ((a shr 8 and 255) * wa + (b shr 8 and 255) * wb + (c shr 8 and 255) * wc + (d shr 8 and 255) * wd + 32768) shr 16
                val blue = ((a and 255) * wa + (b and 255) * wb + (c and 255) * wc + (d and 255) * wd + 32768) shr 16
                out[at++] = -0x1000000 or (red shl 16) or (green shl 8) or blue
            }
        }
    }
}
