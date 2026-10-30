package app.getmirza.qalam

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.view.View
import kotlin.math.abs
import kotlin.math.sqrt

/** Loudest sample of a block, 0..1. */
fun peakOf(samples: ShortArray): Float {
    var max = 0
    for (s in samples) max = maxOf(max, abs(s.toInt()))
    return max / 32768f
}

/**
 * The sound other apps play (the other side of an online meeting), taken through the screen-share
 * permission and mixed into the microphone stream of a recording.
 *
 * The microphone clock drives the recording: [mix] is called for every microphone block and takes
 * whatever playback sound has arrived so far (silence for the rest). So if this source stalls or the
 * share ends, the recording simply carries on with the microphone alone.
 */
class OnlineSource(private val projection: MediaProjection, private val onEnded: () -> Unit) {
    private val buffer = PlaybackBuffer(MicRecorder.SAMPLE_RATE * 2) // two seconds of slack
    private val capture = PlaybackCapture(projection) { buffer.write(it) }
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() = onEnded()
    }

    /** How loud the meeting's sound was in the last block, 0..1. */
    @Volatile var systemPeak = 0f
        private set

    /** False when the playback capture cannot start; the recording then stays microphone only. */
    fun start(): Boolean {
        runCatching { projection.registerCallback(callback, Handler(Looper.getMainLooper())) }
        return capture.start().also { if (!it) runCatching { projection.unregisterCallback(callback) } }
    }

    fun stop() {
        runCatching { capture.stop() }
        runCatching { projection.unregisterCallback(callback) }
        systemPeak = 0f
    }

    /** Throws away sound gathered while the microphone was paused, so it does not leak into the resumed recording. */
    fun flush() {
        buffer.read(buffer.size)
    }

    /** The microphone block with the meeting's sound added. [size] is in bytes. */
    fun mix(frame: ByteArray, size: Int): ByteArray {
        val mic = pcm16ToShorts(frame, size)
        val playback = buffer.read(mic.size)
        systemPeak = peakOf(playback)
        return shortsToPcm16(mixPcm16(mic, playback))
    }
}

/**
 * Decides when to tell the user that the meeting's sound is not arriving: some apps (Meet, Bale
 * in a live call) forbid capturing their sound. It warns when the microphone has been heard
 * recently but the meeting has been silent for [quietMs]; it clears itself when sound arrives.
 */
class SourceWatch(private val quietMs: Long = 10_000) {
    private var lastSystemHeard = 0L
    private var lastMicHeard = 0L

    /** Call with every block's time and loudness; true while the warning should show. */
    fun update(elapsedMs: Long, mic: Float, system: Float): Boolean {
        if (system > HEARD) lastSystemHeard = elapsedMs
        if (mic > VOICE) lastMicHeard = elapsedMs
        return elapsedMs - lastSystemHeard >= quietMs && elapsedMs - lastMicHeard < quietMs
    }

    private companion object {
        const val HEARD = 0.004f
        const val VOICE = 0.02f
    }
}

/** A thin bar showing how loud a source is right now. */
class MeterBar(context: Context) : View(context) {
    var level = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }
    var tint = MirzaTokens.Accent.primary
        set(value) { field = value; invalidate() }
    var dimmed = false
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init { layoutDirection = LAYOUT_DIRECTION_LTR }

    override fun onDraw(c: Canvas) {
        val r = height / 2f
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        paint.color = MirzaTokens.alpha(MirzaTokens.grey500, 0.2f)
        c.drawRoundRect(rect, r, r, paint)
        // Speech sits low on a linear scale, so the bar follows the square root to stay readable.
        val w = width * sqrt(level)
        if (w <= 0f) return
        rect.set(0f, 0f, maxOf(w, height.toFloat()), height.toFloat())
        paint.color = if (dimmed) MirzaTokens.alpha(MirzaTokens.grey500, 0.5f) else tint
        c.drawRoundRect(rect, r, r, paint)
    }
}
