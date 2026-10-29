package app.getmirza.qalam

import java.nio.ByteBuffer

/** Loudness of a recording over time: [perSecond] values in 0..1, each the loudest sample of its slice. */
class Peaks(val perSecond: Int, val values: FloatArray) {
    val durationMs: Long get() = values.size * 1000L / perSecond

    /** Loudest value between two instants (clamped to the recording). */
    fun maxBetween(fromMs: Long, toMs: Long): Float {
        if (values.isEmpty()) return 0f
        val a = (fromMs * perSecond / 1000).toInt().coerceIn(0, values.size - 1)
        val b = (toMs * perSecond / 1000).toInt().coerceIn(a, values.size - 1)
        var m = 0f
        for (i in a..b) if (values[i] > m) m = values[i]
        return m
    }

    /**
     * Instant at which [fraction] (0..1) of the time spent speaking has passed. Silence does not
     * count, so text spread over this clock lines up with the voice better than one spread over wall time.
     */
    fun timeAtSpeechFraction(fraction: Float): Long {
        if (values.isEmpty()) return 0L
        val voiced = values.count { it > SPEECH_LEVEL }
        if (voiced == 0) return (durationMs * fraction.coerceIn(0f, 1f)).toLong()
        val target = fraction.coerceIn(0f, 1f) * voiced
        var seen = 0
        for (i in values.indices) {
            if (values[i] > SPEECH_LEVEL) seen++
            if (seen >= target.coerceAtLeast(1f)) return i * 1000L / perSecond
        }
        return durationMs
    }

    fun toBytes(): ByteArray {
        val buf = ByteBuffer.allocate(8 + values.size)
        buf.putInt(MAGIC).putInt(perSecond)
        values.forEach { buf.put((it.coerceIn(0f, 1f) * 255f).toInt().toByte()) }
        return buf.array()
    }

    companion object {
        const val PER_SECOND = 20
        const val SPEECH_LEVEL = 0.04f
        private const val MAGIC = 0x504B3031 // "PK01"

        fun fromBytes(bytes: ByteArray): Peaks? {
            if (bytes.size < 8) return null
            val buf = ByteBuffer.wrap(bytes)
            if (buf.int != MAGIC) return null
            val rate = buf.int
            if (rate <= 0) return null
            val values = FloatArray(bytes.size - 8) { (bytes[8 + it].toInt() and 0xFF) / 255f }
            return Peaks(rate, values)
        }
    }
}

/** Turns decoded PCM16 (any rate and channel count) into [Peaks]. */
class PeakBuilder(private val sampleRate: Int, private val channels: Int, private val perSecond: Int = Peaks.PER_SECOND) {
    private val out = ArrayList<Float>()
    private val frameSize = (sampleRate / perSecond).coerceAtLeast(1)
    private var inSlice = 0
    private var sliceMax = 0

    /** [count] interleaved samples of [pcm]. */
    fun add(pcm: ShortArray, count: Int) {
        var i = 0
        while (i + channels <= count) {
            var m = 0
            for (c in 0 until channels) {
                val v = kotlin.math.abs(pcm[i + c].toInt())
                if (v > m) m = v
            }
            if (m > sliceMax) sliceMax = m
            if (++inSlice == frameSize) flush()
            i += channels
        }
    }

    private fun flush() {
        out.add((sliceMax / 32768f).coerceIn(0f, 1f))
        inSlice = 0
        sliceMax = 0
    }

    fun build(): Peaks {
        if (inSlice > 0) flush()
        return Peaks(perSecond, out.toFloatArray())
    }
}

/** Loudness of a recording that is still being made; the recorder adds to it, screens read a copy. */
class LivePeaks(private val perSecond: Int = Peaks.PER_SECOND) {
    private var values = FloatArray(4096)
    private var size = 0

    @Synchronized fun add(elapsedMs: Long, level: Float) {
        val i = (elapsedMs * perSecond / 1000).toInt().coerceAtLeast(0)
        if (i >= values.size) values = values.copyOf(maxOf(values.size * 2, i + 1))
        if (i + 1 > size) size = i + 1
        if (level > values[i]) values[i] = level
    }

    @Synchronized fun snapshot() = Peaks(perSecond, values.copyOf(size))

    @Synchronized fun clear() {
        values.fill(0f)
        size = 0
    }
}
