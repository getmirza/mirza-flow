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
 * Owner, 27 Dec 2026: a sentence the recogniser closed with a full stop ends sooner, one left open (a comma, «که»,
 * «و») waits longer; and a noisy room does not count as speech, as the floor also follows the quietest sound of the
 * last [FLOOR_BLOCKS] half seconds.
 *
 * Owner, 28 Dec 2026: a pause in the middle of a sentence never ends the recording. The recogniser closes a finished
 * sentence with a mark, so words with none wait [MAX_UNFINISHED_MS] (it may be late with the mark, or write none, as
 * the phone's own engine), and words that plainly go on wait [MAX_OPEN_MS], only against a forgotten microphone.
 *
 * [feed] runs on the microphone's thread only; [silenceMs] may be read from any thread.
 */
class EndOfSpeech(sampleRate: Int = 16_000) {
    /** How the words heard so far stop ([endingOf]); set from the thread that gets the text. */
    enum class Ending { UNKNOWN, CLOSED, UNFINISHED, OPEN }

    @Volatile var ending = Ending.UNKNOWN

    private val minima = ArrayDeque<Double>()
    private var blockMin = Double.MAX_VALUE
    private var blockWindows = 0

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
        val byRun = (if (runMs < SHORT_RUN_MS) need * 3 / 2 else need).coerceIn(MIN_END_MS, MAX_END_MS)
        return when (ending) {
            Ending.CLOSED -> (byRun * 3 / 4).coerceAtLeast(MIN_CLOSED_MS)
            Ending.UNFINISHED -> MAX_UNFINISHED_MS
            Ending.OPEN -> MAX_OPEN_MS
            Ending.UNKNOWN -> byRun
        }
    }

    /** The quietest window of the last few seconds: the room, when it is loud all the time. 0 until known. */
    private fun room(rms: Double): Double {
        blockMin = minOf(blockMin, rms)
        if (++blockWindows == BLOCK_WINDOWS) {
            minima.addLast(blockMin)
            if (minima.size > FLOOR_BLOCKS) minima.removeFirst()
            blockMin = Double.MAX_VALUE
            blockWindows = 0
        }
        return if (minima.size < FLOOR_BLOCKS) 0.0 else (minima.minOrNull() ?: 0.0).coerceAtMost(MAX_ROOM)
    }

    private fun window(rms: Double) {
        val room = room(rms)
        if (rms > maxOf(MIN_SPEECH_RMS, noiseFloor * NOISE_FACTOR, room * ROOM_FACTOR)) {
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
        /** After a finished sentence, or with no words yet, the end is held back for no more than [MAX_END_MS]. */
        val MIN_END_MS: Int get() = RemoteFlags.number(RemoteFlags.SILENCE_MIN_MS)
        val MAX_END_MS: Int get() = RemoteFlags.number(RemoteFlags.SILENCE_MAX_MS)
        /** Words with no closing mark. */
        val MAX_UNFINISHED_MS: Int get() = RemoteFlags.number(RemoteFlags.SILENCE_UNFINISHED_MS)
        /** Words that go on: a comma, «که», «و», «از». */
        val MAX_OPEN_MS: Int get() = RemoteFlags.number(RemoteFlags.SILENCE_OPEN_MS)
        const val BASE_MS = 1_500
        const val PAUSE_FACTOR = 2
        const val DEFAULT_PAUSE_MS = 500
        const val RECENT_PAUSES = 4
        const val SHORT_RUN_MS = 600
        private const val PAUSE_MIN_MS = 200
        const val MIN_CLOSED_MS = 1_500
        private const val FLOOR_BLOCKS = 6
        private const val BLOCK_WINDOWS = 25
        private const val MAX_ROOM = 1_200.0
        private const val ROOM_FACTOR = 2.0

        private val OPEN_WORDS = setOf("و", "که", "اگر", "اگه", "ولی", "اما", "چون", "تا", "یا", "مثلا", "یعنی", "از", "به", "برای", "رو", "را", "یه", "یک", "مثل",
            "می", "نمی", "the", "a", "to", "of", "in", "for", "with", "and", "but", "because", "or", "so")

        /** Whether [text] reads as a finished sentence, one with no closing mark, or one that plainly goes on; UNKNOWN with no words yet. */
        fun endingOf(text: String): Ending {
            val t = text.trimEnd()
            if (t.isEmpty()) return Ending.UNKNOWN
            if (t.endsWith("...") || t.last() in "،,؛:…") return Ending.OPEN
            if (t.last() in ".!?؟") return Ending.CLOSED
            return if (t.substringAfterLast(' ').lowercase() in OPEN_WORDS) Ending.OPEN else Ending.UNFINISHED
        }
        private const val MIN_SPEECH_MS = 300
        private const val WINDOW_MS = 20
        // As [SegmentCutter].
        private const val MIN_SPEECH_RMS = 300.0
        private const val NOISE_FACTOR = 3.0
        private const val MAX_FLOOR = 1_500.0
    }
}
