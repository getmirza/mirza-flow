package app.getmirza.qalam

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * How loud the recording is, in decibels, every 50 ms (plan §5.3). Two numbers per slice: the peak (the loudest
 * sample) and the RMS (the average energy, closer to what the ear hears). Decibels, not a straight 0..1 line:
 * on a straight line a voice across the room and silence look the same; in decibels they are clearly apart.
 */
object Loudness {
    /** The bottom of the scale: anything quieter is drawn as silence. */
    const val FLOOR_DB = -60f
    /** 50 ms of 16 kHz audio. */
    const val SLICE_SAMPLES = MicRecorder.SAMPLE_RATE / 20
    const val SLICE_MS = 50L
    /** A slice is speech when it is this much louder than the room's own noise. */
    const val VOICE_ABOVE_FLOOR_DB = 6f

    data class Level(val peakDb: Float, val rmsDb: Float)

    /** The 50 ms slices of a block of 16-bit little-endian PCM ([size] bytes of [pcm]); a short last slice counts too. */
    fun slices(pcm: ByteArray, size: Int, sliceSamples: Int = SLICE_SAMPLES): List<Level> {
        val samples = size / 2
        val out = ArrayList<Level>(samples / sliceSamples + 1)
        var start = 0
        while (start < samples) {
            val end = minOf(samples, start + sliceSamples)
            var peak = 0
            var sum = 0.0
            for (i in start until end) {
                val s = ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort().toInt()
                val a = abs(s)
                if (a > peak) peak = a
                sum += s.toDouble() * s
            }
            out += Level(db(peak / 32768.0), db(sqrt(sum / (end - start)) / 32768.0))
            start = end
        }
        return out
    }

    /** A level 0..1 as decibels, never below [FLOOR_DB]. */
    fun db(level: Double): Float = if (level <= 0.0) FLOOR_DB else (20 * log10(level)).toFloat().coerceIn(FLOOR_DB, 0f)

    /** Where [db] sits on the drawn scale: 0 at [FLOOR_DB], 1 at 0 dB. */
    fun height(db: Float): Float = ((db - FLOOR_DB) / -FLOOR_DB).coerceIn(0f, 1f)

    fun isVoice(level: Level, floorDb: Float) = level.rmsDb >= floorDb + VOICE_ABOVE_FLOOR_DB
}

/**
 * The levels of the recording in progress, one per 50 ms from its start. The recorder adds to it from the
 * microphone thread; the live timeline reads it 30 times a second. A one-hour meeting is 72 000 slices, about
 * half a megabyte, so the whole recording is kept and the user can drag back to any moment.
 */
class LiveLevels(initial: Int = 4096) {
    private var peak = FloatArray(initial)
    private var rms = FloatArray(initial)
    var size = 0
        private set

    val durationMs: Long @Synchronized get() = size * Loudness.SLICE_MS

    @Synchronized fun add(atMs: Long, level: Loudness.Level) {
        val i = (atMs / Loudness.SLICE_MS).toInt().coerceAtLeast(0)
        if (i >= peak.size) {
            val grown = maxOf(peak.size * 2, i + 1)
            peak = peak.copyOf(grown).also { it.fill(Loudness.FLOOR_DB, peak.size, grown) }
            rms = rms.copyOf(grown).also { it.fill(Loudness.FLOOR_DB, rms.size, grown) }
        }
        // Slices the recorder skipped (none normally) stay silent instead of reading as 0 dB.
        for (j in size until i) { peak[j] = Loudness.FLOOR_DB; rms[j] = Loudness.FLOOR_DB }
        peak[i] = level.peakDb
        rms[i] = level.rmsDb
        if (i + 1 > size) size = i + 1
    }

    @Synchronized fun at(ms: Long): Loudness.Level? {
        val i = (ms / Loudness.SLICE_MS).toInt()
        return if (ms < 0 || i >= size) null else Loudness.Level(peak[i], rms[i])
    }

    /** Copies up to [count] slices from slice [from] into the two arrays; returns how many there were. */
    @Synchronized fun read(from: Int, count: Int, peaks: FloatArray, rmss: FloatArray): Int {
        if (from >= size || count <= 0) return 0
        val start = from.coerceAtLeast(0)
        val n = minOf(count - (start - from), size - start)
        if (n <= 0) return 0
        System.arraycopy(peak, start, peaks, start - from, n)
        System.arraycopy(rms, start, rmss, start - from, n)
        return n
    }

    /** The room's own noise: the quiet tenth (10th percentile) of the RMS of the ten seconds before [nowMs]. */
    @Synchronized fun noiseFloor(nowMs: Long): Float {
        val end = minOf(size, (nowMs / Loudness.SLICE_MS).toInt())
        val start = (end - (FLOOR_WINDOW_MS / Loudness.SLICE_MS).toInt()).coerceAtLeast(0)
        if (end <= start) return Loudness.FLOOR_DB
        val window = rms.copyOfRange(start, end)
        window.sort()
        return window[(window.size - 1) / 10]
    }

    @Synchronized fun clear() {
        size = 0
    }

    companion object {
        const val FLOOR_WINDOW_MS = 10_000L
    }
}
