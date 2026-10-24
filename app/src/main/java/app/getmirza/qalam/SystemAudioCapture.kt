package app.getmirza.qalam

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlin.concurrent.thread

/**
 * Process-wide handoff of the MediaProjection from [MeetingRecordingService] (which must own it:
 * Android 14+ requires a running mediaProjection foreground service) to the recorder.
 * Listener calls are posted to the main thread.
 */
object SystemAudioHub {
    interface Listener {
        fun onServiceReady(ok: Boolean)
        fun onProjectionStopped()
    }

    @Volatile var projection: MediaProjection? = null
        private set

    @Volatile var listener: Listener? = null
    private val main = Handler(Looper.getMainLooper())

    fun publish(p: MediaProjection) {
        projection = p
        main.post { listener?.onServiceReady(true) }
    }

    fun fail() {
        projection = null
        main.post { listener?.onServiceReady(false) }
    }

    /** Called from the projection's own stop callback. */
    fun projectionEnded(p: MediaProjection) {
        if (projection !== p) return
        projection = null
        main.post { listener?.onProjectionStopped() }
    }

    /** Service teardown: releases the projection without notifying anyone. */
    fun clear() {
        val p = projection
        projection = null
        try { p?.stop() } catch (_: Exception) {}
    }
}

/**
 * Captures what other apps play (AudioPlaybackCapture, API 29+) and feeds 16 kHz mono PCM16
 * to [onSamples]. Android only delivers audio from apps whose capture policy allows it
 * (media/game/unknown usages; apps may opt out, and voice-call streams are not capturable),
 * so a silent result is possible even when this starts successfully.
 */
class PlaybackCapture(private val projection: MediaProjection, private val onSamples: (ShortArray) -> Unit) {
    @Volatile private var running = false
    private var worker: Thread? = null

    /** Returns false when unsupported (below API 29) or the capture AudioRecord cannot initialise. */
    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (running) return true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val record = try {
            val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(SOURCE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val min = AudioRecord.getMinBufferSize(SOURCE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            AudioRecord.Builder()
                .setAudioFormat(format)
                .setBufferSizeInBytes(maxOf(min, FRAME_BYTES * 4))
                .setAudioPlaybackCaptureConfig(config)
                .build()
        } catch (_: Exception) {
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return false
        }
        running = true
        try {
            record.startRecording()
        } catch (_: Exception) {
            running = false
            record.release()
            return false
        }
        worker = thread(name = "mirza-playback") {
            val buffer = ByteArray(FRAME_BYTES)
            try {
                while (running) {
                    val read = record.read(buffer, 0, buffer.size)
                    if (read < 0) break // projection revoked or device error
                    if (read > 0) onSamples(toMono16k(pcm16ToShorts(buffer, read), 2, SOURCE_RATE))
                }
            } finally {
                try { record.stop() } catch (_: Exception) {}
                record.release()
            }
        }
        return true
    }

    fun stop() {
        running = false
        worker?.join(500)
        worker = null
    }

    private companion object {
        const val SOURCE_RATE = 48_000
        const val FRAME_BYTES = SOURCE_RATE / 10 * 4 // 100 ms of stereo PCM16
    }
}
