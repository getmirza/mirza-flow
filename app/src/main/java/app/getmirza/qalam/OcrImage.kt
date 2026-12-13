package app.getmirza.qalam

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/*
 * The picture math of the on-phone OCR ([BinaOcr]): what the model's reference code (microscopy.py of Bina 0.4
 * Microscopy) does with OpenCV, in plain Kotlin so it runs in unit tests.
 */

/** 8-bit pixels, [channels] per pixel, rows from the top. */
class Pixels(val width: Int, val height: Int, val channels: Int, val data: ByteArray = ByteArray(width * height * channels)) {
    fun toGray(): Pixels {
        if (channels == 1) return this
        val out = Pixels(width, height, 1)
        for (i in 0 until width * height) {
            val r = data[3 * i].toInt() and 255
            val g = data[3 * i + 1].toInt() and 255
            val b = data[3 * i + 2].toInt() and 255
            out.data[i] = ((r * 19595 + g * 38470 + b * 7471 + 0x8000) shr 16).toByte() // as PIL's "L"
        }
        return out
    }
}

/** A box on the page: left, top, right, bottom. */
class Box(val x0: Double, val y0: Double, val x1: Double, val y1: Double) {
    val width get() = x1 - x0
    val height get() = y1 - y0
}

/** The rectangle of smallest area round a patch: its centre and its sides, [across] the more horizontal one. */
class TiltedRect(val cx: Double, val cy: Double, val across: Double, val down: Double)

/** A connected patch of the detector's map: its pixel count and the outer points of each of its rows (x, y pairs). */
class Patch(val area: Int, val outline: IntArray)

object OcrMath {
    /** For each target position: which source positions, with what weights. */
    private class Taps(val start: IntArray, val index: IntArray, val weight: FloatArray)

    /** OpenCV's resize weights: true area averaging when both sides shrink, else (area-flavoured) linear. */
    private fun taps(src: Int, dst: Int, average: Boolean, areaLinear: Boolean): Taps {
        val scale = src.toDouble() / dst
        val start = IntArray(dst + 1)
        var index = IntArray(dst * 3 + 8)
        var weight = FloatArray(index.size)
        var n = 0
        fun add(i: Int, w: Double) {
            if (n == index.size) { index = index.copyOf(n * 2); weight = weight.copyOf(n * 2) }
            index[n] = i; weight[n] = w.toFloat(); n++
        }
        for (d in 0 until dst) {
            start[d] = n
            if (average) {
                val from = d * scale
                val to = from + scale
                val cell = min(scale, src - from)
                var s1 = ceil(from).toInt()
                val s2 = min(floor(to).toInt(), src - 1)
                s1 = min(s1, s2)
                if (s1 - from > 1e-3) add(s1 - 1, (s1 - from) / cell)
                for (s in s1 until s2) add(s, 1.0 / cell)
                if (to - s2 > 1e-3) add(s2, min(min(to - s2, 1.0), cell) / cell)
            } else {
                var s: Int
                var f: Double
                if (areaLinear) {
                    s = floor(d * scale).toInt()
                    f = (d + 1) - (s + 1) / scale
                    f = if (f <= 0) 0.0 else f - floor(f)
                } else {
                    f = (d + 0.5) * scale - 0.5
                    s = floor(f).toInt()
                    f -= s
                }
                if (s < 0) { s = 0; f = 0.0 }
                if (s >= src - 1) { s = src - 1; f = 0.0 }
                add(s, 1 - f)
                if (f > 0) add(s + 1, f)
            }
        }
        start[dst] = n
        return Taps(start, index, weight)
    }

    /** cv2.resize with INTER_AREA ([area]) or INTER_LINEAR. */
    fun resize(src: Pixels, width: Int, height: Int, area: Boolean): Pixels {
        val average = area && src.width >= width && src.height >= height
        val tx = taps(src.width, width, average, area)
        val ty = taps(src.height, height, average, area)
        val c = src.channels
        val out = Pixels(width, height, c)
        val row = FloatArray(width * c)
        val sum = FloatArray(width * c)
        var rowOf = -1
        for (y in 0 until height) {
            sum.fill(0f)
            for (k in ty.start[y] until ty.start[y + 1]) {
                val sy = ty.index[k]
                if (sy != rowOf) {
                    val base = sy * src.width * c
                    for (x in 0 until width) {
                        for (ch in 0 until c) {
                            var v = 0f
                            for (j in tx.start[x] until tx.start[x + 1]) v += tx.weight[j] * (src.data[base + tx.index[j] * c + ch].toInt() and 255)
                            row[x * c + ch] = v
                        }
                    }
                    rowOf = sy
                }
                val w = ty.weight[k]
                for (i in sum.indices) sum[i] += w * row[i]
            }
            val base = y * width * c
            for (i in sum.indices) out.data[base + i] = round(sum[i].toDouble()).toInt().coerceIn(0, 255).toByte()
        }
        return out
    }

    /** 8-connected patches of [on] (width x height), in the order their first pixel appears. [on] is cleared. */
    fun patches(on: BooleanArray, width: Int, height: Int): List<Patch> {
        val found = ArrayList<Patch>()
        val stack = IntArray(width * height)
        val left = IntArray(height)
        val right = IntArray(height)
        for (first in 0 until width * height) {
            if (!on[first]) continue
            on[first] = false
            stack[0] = first
            var top = 1
            var area = 0
            var y0 = first / width
            var y1 = y0
            left.fill(Int.MAX_VALUE)
            right.fill(-1)
            while (top > 0) {
                val p = stack[--top]
                val x = p % width
                val y = p / width
                area++
                y0 = min(y0, y); y1 = max(y1, y)
                left[y] = min(left[y], x); right[y] = max(right[y], x)
                for (ny in max(0, y - 1)..min(height - 1, y + 1)) {
                    for (nx in max(0, x - 1)..min(width - 1, x + 1)) {
                        val q = ny * width + nx
                        if (on[q]) { on[q] = false; stack[top++] = q }
                    }
                }
            }
            val outline = IntArray((y1 - y0 + 1) * 4)
            var n = 0
            for (y in y0..y1) {
                outline[n++] = left[y]; outline[n++] = y
                outline[n++] = right[y]; outline[n++] = y
            }
            found += Patch(area, outline)
        }
        return found
    }

    /** cv2.minAreaRect of the points (x, y pairs): convex hull, then the best rectangle resting on a hull side. */
    fun minAreaRect(points: IntArray): TiltedRect {
        val hull = hull(points)
        var best: TiltedRect? = null
        var bestArea = Double.MAX_VALUE
        for (i in hull.indices) {
            val a = hull[i]
            val b = hull[(i + 1) % hull.size]
            val length = hypot((b.first - a.first).toDouble(), (b.second - a.second).toDouble())
            val ux = if (length == 0.0) 1.0 else (b.first - a.first) / length
            val uy = if (length == 0.0) 0.0 else (b.second - a.second) / length
            var u0 = Double.MAX_VALUE; var u1 = -Double.MAX_VALUE
            var v0 = Double.MAX_VALUE; var v1 = -Double.MAX_VALUE
            for ((x, y) in hull) {
                val u = x * ux + y * uy
                val v = y * ux - x * uy
                u0 = min(u0, u); u1 = max(u1, u); v0 = min(v0, v); v1 = max(v1, v)
            }
            val along = u1 - u0
            val normal = v1 - v0
            if (along * normal < bestArea - 1e-9) {
                bestArea = along * normal
                val u = (u0 + u1) / 2
                val v = (v0 + v1) / 2
                val flat = abs(ux) > abs(uy) + 1e-9
                best = TiltedRect(u * ux - v * uy, u * uy + v * ux, if (flat) along else normal, if (flat) normal else along)
            }
        }
        return best!!
    }

    /** Andrew's monotone chain. */
    private fun hull(points: IntArray): List<Pair<Int, Int>> {
        val sorted = (points.indices step 2).map { points[it] to points[it + 1] }
            .sortedWith(compareBy<Pair<Int, Int>> { it.first }.thenBy { it.second }).distinct()
        if (sorted.size < 3) return sorted
        fun turn(o: Pair<Int, Int>, a: Pair<Int, Int>, b: Pair<Int, Int>) =
            (a.first - o.first).toLong() * (b.second - o.second) - (a.second - o.second).toLong() * (b.first - o.first)
        fun half(list: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
            val out = ArrayList<Pair<Int, Int>>()
            for (p in list) {
                while (out.size > 1 && turn(out[out.size - 2], out.last(), p) <= 0) out.removeAt(out.lastIndex)
                out += p
            }
            out.removeAt(out.lastIndex)
            return out
        }
        return half(sorted) + half(sorted.asReversed())
    }

    /** The 2nd, 50th and 98th percentile of the grey values, from their histogram. */
    private fun percentiles(count: IntArray, n: Int): DoubleArray {
        fun at(rank: Int): Int {
            var seen = 0
            for (v in 0 until 256) { seen += count[v]; if (seen > rank) return v }
            return 255
        }
        return listOf(0.02, 0.5, 0.98).map { q ->
            val x = q * (n - 1)
            val i = floor(x).toInt()
            val lo = at(i).toDouble()
            lo + (x - i) * (at(min(i + 1, n - 1)) - lo)
        }.toDoubleArray()
    }

    /** Light text on a dark ground is read inverted. */
    fun isDarkLine(gray: Pixels, box: Box): Boolean {
        val x0 = max(0, box.x0.toInt()); val x1 = min(gray.width, box.x1.toInt() + 1)
        val y0 = max(0, box.y0.toInt()); val y1 = min(gray.height, box.y1.toInt() + 1)
        if (x1 <= x0 || y1 <= y0) return false
        val count = IntArray(256)
        for (y in y0 until y1) for (x in x0 until x1) count[gray.data[y * gray.width + x].toInt() and 255]++
        val (lo, mid, hi) = percentiles(count, (x1 - x0) * (y1 - y0))
        return hi - mid > 2 * (mid - lo) + 8
    }

    /** One line as the reader wants it: 64 pixels high, ink near 1 and ground near 0, with some room round it. */
    fun lineCrop(gray: Pixels, box: Box): LineCrop {
        val h = box.height
        val ix0 = floor(box.x0 - 0.3 * h).toInt(); val ix1 = ceil(box.x1 + 0.3 * h).toInt()
        val iy0 = floor(box.y0 - 0.2 * h).toInt(); val iy1 = ceil(box.y1 + 0.2 * h).toInt()
        val cw = ix1 - ix0
        val ch = iy1 - iy0
        val dark = isDarkLine(gray, box)
        val canvas = Pixels(cw, ch, 1)
        if (!dark) canvas.data.fill(255.toByte())
        val sx0 = max(0, ix0); val sy0 = max(0, iy0); val sx1 = min(gray.width, ix1); val sy1 = min(gray.height, iy1)
        if (sx1 > sx0) for (y in sy0 until sy1) System.arraycopy(gray.data, y * gray.width + sx0, canvas.data, (y - iy0) * cw + sx0 - ix0, sx1 - sx0)
        val width = max(1, round(cw * 64.0 / ch).toInt())
        val small = resize(canvas, width, 64, area = ch > 64)
        val values = FloatArray(width * 64) {
            val v = (small.data[it].toInt() and 255) / 255f
            if (dark) v else 1f - v
        }
        return LineCrop(width, values)
    }

    /** Right-to-left reading order: columns at gaps wider than 0.4 line heights, then rows. */
    fun readingOrder(boxes: List<Box>): List<Box> {
        if (boxes.size <= 1) return boxes
        val heights = boxes.map { it.height }.sorted()
        val line = (heights[(heights.size - 1) / 2] + heights[heights.size / 2]) / 2
        val columns = ArrayList<DoubleArray>()
        for (b in boxes.sortedWith(compareBy<Box> { it.x0 }.thenBy { it.x1 })) {
            val last = columns.lastOrNull()
            if (last != null && b.x0 <= last[1] + 0.4 * line) last[1] = max(last[1], b.x1) else columns += doubleArrayOf(b.x0, b.x1)
        }
        if (columns.size > 1) {
            return columns.sortedByDescending { it[0] }.flatMap { (a, b) -> readingOrder(boxes.filter { it.x0 >= a - 1 && it.x1 <= b + 1 }) }
        }
        fun middle(b: Box) = (b.y0 + b.y1) / 2
        val rows = ArrayList<MutableList<Box>>()
        var centre = 0.0
        for (b in boxes.sortedBy { middle(it) }) {
            if (rows.isNotEmpty() && middle(b) - centre < 0.55 * line) {
                rows.last() += b
                centre = rows.last().sumOf { middle(it) } / rows.last().size
            } else {
                rows += mutableListOf(b)
                centre = middle(b)
            }
        }
        return rows.flatMap { row -> row.sortedByDescending { it.x1 } }
    }
}

class LineCrop(val width: Int, val values: FloatArray)
