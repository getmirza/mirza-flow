package app.getmirza.qalam

/**
 * The four page looks as colour matrices (Android's ColorMatrix layout: 4 rows of 5, red-green-blue-alpha,
 * the fifth column adds 0..255). Pure numbers, so they are unit-tested; the screen wraps them in a
 * ColorMatrixColorFilter. Filters are only for looking and for the PDF: text reading gets the colour page.
 */
object ScanFilters {
    /**
     * [paper] is the page's own paper colour (see [paperColour]); every filter but «اصلی» first scales the
     * three colours so that paper becomes white. That removes the yellow of a lamp or the blue of daylight,
     * which a fixed matrix would only make stronger.
     */
    fun matrix(filter: ScanFilter, paper: FloatArray? = null): FloatArray {
        val balance = if (paper == null) identity() else whiteBalance(paper)
        return when (filter) {
            ScanFilter.ORIGINAL -> identity()
            // Paper white, ink darker, colours a little stronger.
            ScanFilter.CLEAN -> contrast(1.3f, lift = 0f).times(saturation(1.1f)).times(balance)
            ScanFilter.GRAY -> contrast(1.2f, lift = 0f).times(saturation(0f)).times(balance)
            // Very strong contrast on grey: paper goes white, ink black, like a photocopy.
            ScanFilter.BLACK_WHITE -> contrast(3f, lift = 40f).times(saturation(0f)).times(balance)
        }
    }

    /**
     * The paper's colour from samples of a page ([red], [green], [blue], 0..255 each): per colour, the value
     * 90% of the samples are below. Text and pictures are darker than paper, so they do not pull it down.
     */
    fun paperColour(red: IntArray, green: IntArray, blue: IntArray): FloatArray =
        floatArrayOf(percentile90(red), percentile90(green), percentile90(blue))

    private fun percentile90(values: IntArray): Float {
        if (values.isEmpty()) return 255f
        val sorted = values.sorted()
        return sorted[((sorted.size - 1) * 0.9f).toInt()].toFloat()
    }

    /** Scales each colour so [paper] lands on near-white; limited, so a coloured page is not wrecked. */
    private fun whiteBalance(paper: FloatArray): FloatArray {
        fun gain(v: Float) = (PAPER_WHITE / v.coerceAtLeast(1f)).coerceIn(0.8f, 2.5f)
        val (r, g, b) = Triple(gain(paper[0]), gain(paper[1]), gain(paper[2]))
        return floatArrayOf(r, 0f, 0f, 0f, 0f, 0f, g, 0f, 0f, 0f, 0f, 0f, b, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
    }

    private const val PAPER_WHITE = 245f

    /** What a colour (0..255 each) becomes under [m]. */
    fun apply(m: FloatArray, r: Float, g: Float, b: Float): Triple<Float, Float, Float> {
        fun row(i: Int) = (m[i * 5] * r + m[i * 5 + 1] * g + m[i * 5 + 2] * b + m[i * 5 + 4]).coerceIn(0f, 255f)
        return Triple(row(0), row(1), row(2))
    }

    private fun identity() = floatArrayOf(1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)

    /** Spreads colours away from mid-grey by [factor], then brightens by [lift]. */
    private fun contrast(factor: Float, lift: Float): FloatArray {
        val shift = (1 - factor) * 128f + lift
        return floatArrayOf(factor, 0f, 0f, 0f, shift, 0f, factor, 0f, 0f, shift, 0f, 0f, factor, 0f, shift, 0f, 0f, 0f, 1f, 0f)
    }

    /** 0 = grey (by how bright each colour looks), 1 = unchanged, above 1 = stronger colour. */
    private fun saturation(s: Float): FloatArray {
        val lr = 0.299f * (1 - s)
        val lg = 0.587f * (1 - s)
        val lb = 0.114f * (1 - s)
        return floatArrayOf(lr + s, lg, lb, 0f, 0f, lr, lg + s, lb, 0f, 0f, lr, lg, lb + s, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
    }

    /** this, applied after [first]. */
    private fun FloatArray.times(first: FloatArray): FloatArray {
        val out = FloatArray(20)
        for (row in 0 until 4) {
            for (col in 0 until 5) {
                var v = if (col == 4) this[row * 5 + 4] else 0f
                for (k in 0 until 4) v += this[row * 5 + k] * first[k * 5 + col]
                out[row * 5 + col] = v
            }
        }
        return out
    }
}
