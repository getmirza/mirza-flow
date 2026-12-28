package app.getmirza.qalam

import kotlin.math.sqrt

/**
 * Cuts a stream of 16 kHz mono s16le audio into speech segments at pauses, so an offline model
 * (which decodes whole utterances) can type text while the user is still talking. Plain energy
 * detection against an adaptive noise floor: no model, no allocation per frame beyond the segment.
 */
class SegmentCutter(
    private val sampleRate: Int = 16_000,
    private val silenceMs: Int = 700,
    private val maxSegmentMs: Int = 15_000,
    private val preRollMs: Int = 200,
    private val minSpeechMs: Int = 150,
) {
    private val windowSamples = sampleRate / WINDOWS_PER_SECOND
    private val windowMs = 1000 / WINDOWS_PER_SECOND
    private val carry = ShortArray(windowSamples)
    private var carryLen = 0
    private val preRoll = ArrayDeque<ShortArray>()
    private val maxPreRoll = preRollMs / windowMs

    private var segment = ShortBuilder()
    private var inSpeech = false
    private var speechWindows = 0
    private var silentWindows = 0
    private var noiseFloor = 150.0

    /** Samples windowed so far, and where the open segment starts (in samples from the first fed). */
    private var position = 0L
    private var segmentStart = 0L
    private val starts = ArrayList<Long>(0)

    /** As [feed], each segment with where it starts, in samples from the first one fed ([OnlineVoiceFilter]). */
    fun feedTimed(pcm: ByteArray, length: Int): List<Pair<Long, ShortArray>> {
        starts.clear()
        val done = feed(pcm, length)
        return done.mapIndexed { i, seg -> starts[i] to seg }
    }

    /** Where the open segment starts (samples), or null between segments. */
    fun openStart(): Long? = if (inSpeech) segmentStart else null

    /** Samples fed so far (whole windows). */
    fun fed(): Long = position

    /** As [flush], with where the segment starts. */
    fun flushTimed(): Pair<Long, ShortArray>? { val start = segmentStart; return flush()?.let { start to it } }

    /** Feeds PCM bytes (little endian); returns the segments that just ended. */
    fun feed(pcm: ByteArray, length: Int): List<ShortArray> {
        val done = ArrayList<ShortArray>(0)
        var i = 0
        while (i + 1 < length) {
            carry[carryLen++] = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort()
            i += 2
            if (carryLen == windowSamples) {
                window(carry.copyOf(), done)
                carryLen = 0
            }
        }
        return done
    }

    /** Audio of the segment being spoken right now (empty between segments). */
    fun current(): ShortArray = if (inSpeech) segment.toArray() else ShortArray(0)

    /** Speech audio heard so far in the current segment, in milliseconds. */
    fun currentMs(): Int = if (inSpeech) segment.size * 1000 / sampleRate else 0

    /** The segment still open when the user stops, or null when it holds no real speech. */
    fun flush(): ShortArray? {
        if (!inSpeech) return null
        val out = if (speechWindows * windowMs >= minSpeechMs) segment.toArray() else null
        reset()
        return out
    }

    private fun window(w: ShortArray, done: MutableList<ShortArray>) {
        position += w.size
        val loud = rms(w) > maxOf(MIN_SPEECH_RMS, noiseFloor * NOISE_FACTOR)
        if (!inSpeech) {
            if (!loud) {
                noiseFloor = (noiseFloor * 0.95 + rms(w) * 0.05).coerceIn(50.0, MAX_FLOOR)
                preRoll.addLast(w)
                if (preRoll.size > maxPreRoll) preRoll.removeFirst()
                return
            }
            inSpeech = true
            segmentStart = position - w.size - preRoll.sumOf { it.size }
            preRoll.forEach { segment.add(it) }
            preRoll.clear()
            speechWindows = 0
            silentWindows = 0
        }
        segment.add(w)
        if (loud) {
            speechWindows++
            silentWindows = 0
        } else {
            silentWindows++
        }
        val tooLong = segment.size * 1000L / sampleRate >= maxSegmentMs
        if (silentWindows * windowMs >= silenceMs || tooLong) {
            // Keep only a short tail of the silence that ended the segment.
            val keepSilent = minOf(silentWindows, maxPreRoll)
            val all = segment.toArray()
            val end = all.size - (silentWindows - keepSilent) * windowSamples
            if (speechWindows * windowMs >= minSpeechMs) { done.add(all.copyOf(end)); starts.add(segmentStart) }
            reset()
        }
    }

    private fun reset() {
        segment = ShortBuilder()
        inSpeech = false
        speechWindows = 0
        silentWindows = 0
        preRoll.clear()
    }

    private fun rms(w: ShortArray): Double {
        var sum = 0.0
        for (s in w) sum += s.toDouble() * s
        return sqrt(sum / w.size)
    }

    private class ShortBuilder {
        private var data = ShortArray(16_000)
        var size = 0
            private set

        fun add(w: ShortArray) {
            if (size + w.size > data.size) data = data.copyOf(maxOf(data.size * 2, size + w.size))
            w.copyInto(data, size)
            size += w.size
        }

        fun toArray(): ShortArray = data.copyOf(size)
    }

    private companion object {
        const val WINDOWS_PER_SECOND = 50
        const val MIN_SPEECH_RMS = 300.0
        const val NOISE_FACTOR = 3.0
        const val MAX_FLOOR = 1_500.0
    }
}
