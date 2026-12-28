package app.getmirza.qalam

/** Monotonic time in ms. Tests inject a fake one. */
interface QualityClock {
    fun nowMs(): Long
}

object SystemQualityClock : QualityClock {
    override fun nowMs(): Long = System.nanoTime() / 1_000_000
}

/** Keyboard quality telemetry constants (keyboard/QUALITY_TELEMETRY.md). */
object QualityConfig {
    const val PAUSE_MS = 2_000L
    const val REWRITE_MS = 3_000L
    const val IMMEDIATE_FIX_MS = 5_000L
    const val IMMEDIATE_FIX_KEYS = 3
    const val MAX_QUEUE = 50
    const val BATCH = 20
    const val IDLE_FLUSH_MS = 60_000L
    const val TRACE_MAX_EVENTS = 200
    const val BACKOFF_MIN_MS = 30_000L
    const val BACKOFF_MAX_MS = 3_600_000L
    /** The random id of the detailed trace is replaced at least this often (and always when the box is unticked). */
    const val TRACE_ID_MAX_AGE_MS = 30L * 24 * 3600 * 1000
    const val KEYBOARD_FULL = "full"
    const val KEYBOARD_VOICE = "voice"
}
