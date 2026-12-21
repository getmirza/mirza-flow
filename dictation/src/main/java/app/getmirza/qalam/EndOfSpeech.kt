package app.getmirza.qalam

import kotlin.math.sqrt

/**
 * Tells from the silence that the speaker has finished (card 141; owner, 21 Dec 2026), from 16-bit mono PCM. The same
 * plain energy rule against an adaptive noise floor as [SegmentCutter]; no model, nothing of the sound is kept.
 *
 * The end is told once the silence after the last speech is as long as [needMs]:
 * [BASE_MS] plus [PAUSE_FACTOR] times the longest of this speaker's last [RECENT_PAUSES] pauses ([DEFAULT_PAUSE_MS]
 * before the first one), half as long again when the last run of speech was under [SHORT_RUN_MS] (a word or an «اِ…»
 * is more often the middle of a thought than its end), and never under [MIN_END_MS] or over [MAX_END_MS]. Any loud
 * window starts the silence again, and before [MIN_SPEECH_MS] of speech nothing is ever the end.
 *
 * [feed] runs on the microphone's thread only; [silenceMs] may be read from any thread.
 */
class EndOfSpeech(sampleRate: Int = 16_000) {
    private val windowSamples = sampleRate * WINDOW_MS / 1000
    private var sumSquares = 0.0
    private var filled = 0
    private var noiseFloor = 150.0
    private var speechMs = 0
    /** The length of the run of speech before the silence; gaps under [PAUSE_MIN_MS] are part of the run. */
    private var runMs = 0
    private val pauses = ArrayDeque<Int>()

    /** The silence since the last speech, in ms; 0 before any speech. */
    @Volatile var silenceMs = 0
        private set

    /** Feeds PCM bytes (little endian). True while the speaker has finished. */
    fun feed(pcm: ByteArray, length: Int): Boolean {
        var i = 0
        while (i + 1 < length) {
            val s = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort().toDouble()
            sumSquares += s * s
            i += 2
            if (++filled == windowSamples) {
                window(sqrt(sumSquares / windowSamples))
                sumSquares = 0.0
                filled = 0
            }
        }
        return speechMs >= MIN_SPEECH_MS && silenceMs >= needMs()
    }

    /** The silence that ends this speaker's speech now, in ms. */
    fun needMs(): Int {
        val need = BASE_MS + PAUSE_FACTOR * (pauses.maxOrNull() ?: DEFAULT_PAUSE_MS)
        return (if (runMs < SHORT_RUN_MS) need * 3 / 2 else need).coerceIn(MIN_END_MS, MAX_END_MS)
    }

    private fun window(rms: Double) {
        if (rms > maxOf(MIN_SPEECH_RMS, noiseFloor * NOISE_FACTOR)) {
            if (speechMs > 0 && silenceMs >= PAUSE_MIN_MS) {
                pauses.addLast(silenceMs)
                if (pauses.size > RECENT_PAUSES) pauses.removeFirst()
                runMs = 0
            }
            silenceMs = 0
            speechMs += WINDOW_MS
            runMs += WINDOW_MS
        } else {
            noiseFloor = (noiseFloor * 0.95 + rms * 0.05).coerceIn(50.0, MAX_FLOOR)
            if (speechMs > 0) silenceMs += WINDOW_MS
        }
    }

    companion object {
        /** The end is never told after less silence than this, nor held back for more than [MAX_END_MS]. */
        const val MIN_END_MS = 2_000
        const val MAX_END_MS = 5_000
        const val BASE_MS = 1_500
        const val PAUSE_FACTOR = 2
        const val DEFAULT_PAUSE_MS = 500
        const val RECENT_PAUSES = 4
        const val SHORT_RUN_MS = 600
        private const val PAUSE_MIN_MS = 200
        private const val MIN_SPEECH_MS = 300
        private const val WINDOW_MS = 20
        // As [SegmentCutter].
        private const val MIN_SPEECH_RMS = 300.0
        private const val NOISE_FACTOR = 3.0
        private const val MAX_FLOOR = 1_500.0
    }
}
