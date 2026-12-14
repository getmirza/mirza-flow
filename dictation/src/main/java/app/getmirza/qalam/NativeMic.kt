package app.getmirza.qalam

import android.os.Build

/**
 * The microphone through AAudio, Android's native low-latency audio (dictation/native/voice-core,
 * libmirza_voice_core.so). Owner, 14 Dec 2026: the voice path native and as fast as possible. Android 9+ only: the
 * session id that [MicRecorder] gives Android's silencing check needs it. Without the library or the stream, [open]
 * returns 0 and [MicRecorder] keeps AudioRecord.
 */
internal object NativeMic {
    private val loaded: Boolean by lazy {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && runCatching { System.loadLibrary("mirza_voice_core") }.isSuccess
    }

    fun open(sampleRate: Int): Long = if (loaded) runCatching { nativeOpen(sampleRate) }.getOrDefault(0L) else 0L

    /** Bytes read (whole samples), 0 when [timeoutMs] passed with nothing, negative on an error. */
    fun read(handle: Long, buffer: ByteArray, timeoutMs: Int): Int = nativeRead(handle, buffer, timeoutMs)

    fun sessionId(handle: Long): Int = nativeSessionId(handle)

    fun close(handle: Long) = nativeClose(handle)

    @JvmStatic private external fun nativeOpen(sampleRate: Int): Long
    @JvmStatic private external fun nativeRead(handle: Long, buffer: ByteArray, timeoutMs: Int): Int
    @JvmStatic private external fun nativeSessionId(handle: Long): Int
    @JvmStatic private external fun nativeClose(handle: Long)
}
