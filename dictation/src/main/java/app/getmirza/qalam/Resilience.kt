package app.getmirza.qalam

/** A device buffer holds well under a second; this only guards against a drain that never ends. */
private const val MAX_DRAIN_READS = 20

/**
 * Capture loop of [MicRecorder], free of Android types so it can be tested.
 * It never throws: a bad read, a revoked microphone or a failing consumer is
 * reported through [onError] and ends the loop. Without this the exception
 * escapes the capture thread and kills the process, and a negative read code
 * (for example when another app such as a phone call takes the microphone)
 * would otherwise spin the CPU forever.
 */
fun runCaptureLoop(
    buffer: ByteArray,
    isRunning: () -> Boolean,
    read: (ByteArray) -> Int,
    onFrame: (ByteArray, Int) -> Unit,
    onError: (Throwable) -> Unit,
    /** Reads what the device already holds without waiting; returns 0 when empty. Called once after a normal stop. */
    drain: (ByteArray) -> Int = { 0 },
) {
    try {
        while (isRunning()) {
            val n = read(buffer)
            if (n < 0) throw IllegalStateException("audio read failed ($n)")
            if (n > 0) onFrame(buffer, n)
        }
        // Stopping must not cut the last words still inside the device's buffer.
        repeat(MAX_DRAIN_READS) {
            val n = drain(buffer)
            if (n <= 0) return
            onFrame(buffer, n)
        }
    } catch (t: Throwable) {
        onError(t)
    }
}

/** Runs the socket set-up of a background thread; any exception becomes a listener failure instead of a crash. */
fun connectGuarded(listener: RealtimeListener, block: () -> Unit) {
    try {
        block()
    } catch (t: Throwable) {
        listener.onFailure(t)
    }
}

/** Screen-on window flag lifecycle of the floating bubble. Only recording/connecting holds it. */
class KeepAwakeFlags(initial: Int, private val apply: (Int) -> Unit) {
    var flags = initial
        private set

    fun update(state: DictationState) = set(keepsScreenAwake(state))

    /** Stop, cancel, error, detach and destroy all end here. */
    fun release() = set(false)

    private fun set(on: Boolean) {
        val next = withKeepScreenOn(flags, on)
        if (next == flags) return
        flags = next
        apply(next)
    }
}
