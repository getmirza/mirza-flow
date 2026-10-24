package app.getmirza.qalam

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Little-endian PCM16 bytes → samples; a trailing odd byte and anything past [len] is ignored. */
fun pcm16ToShorts(buf: ByteArray, len: Int): ShortArray {
    val n = minOf(len, buf.size) / 2
    return ShortArray(n) { i -> ((buf[2 * i + 1].toInt() shl 8) or (buf[2 * i].toInt() and 0xFF)).toShort() }
}

fun shortsToPcm16(samples: ShortArray): ByteArray {
    val bb = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
    bb.asShortBuffer().put(samples)
    return bb.array()
}

/**
 * Sums the microphone with captured playback. The result is as long as [mic]; missing
 * playback samples count as silence, and the sum saturates instead of wrapping.
 */
fun mixPcm16(mic: ShortArray, playback: ShortArray): ShortArray = ShortArray(mic.size) { i ->
    val sum = mic[i] + if (i < playback.size) playback[i] else 0
    sum.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
}

/**
 * Bounded FIFO between the playback-capture thread (writer) and the microphone thread
 * (reader). The microphone clock drives the mix, so a full buffer drops the oldest audio
 * rather than letting playback drift behind, and an empty buffer reads as silence.
 */
class PlaybackBuffer(private val capacity: Int) {
    private val data = ShortArray(capacity)
    private var head = 0
    private var count = 0

    val size: Int
        @Synchronized get() = count

    @Synchronized
    fun write(samples: ShortArray) {
        val start = (samples.size - capacity).coerceAtLeast(0)
        for (i in start until samples.size) {
            if (count == capacity) {
                head = (head + 1) % capacity
                count--
            }
            data[(head + count) % capacity] = samples[i]
            count++
        }
    }

    /** Always returns [n] samples; the part not yet captured is zero. */
    @Synchronized
    fun read(n: Int): ShortArray {
        val out = ShortArray(n)
        val take = minOf(n, count)
        for (i in 0 until take) out[i] = data[(head + i) % capacity]
        head = (head + take) % capacity
        count -= take
        return out
    }

    @Synchronized
    fun clear() {
        head = 0
        count = 0
    }
}
