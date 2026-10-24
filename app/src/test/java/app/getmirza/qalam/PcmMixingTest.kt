package app.getmirza.qalam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmMixingTest {
    @Test
    fun `mix adds samples`() {
        assertArrayEquals(
            shortArrayOf(110, -20, 5),
            mixPcm16(shortArrayOf(100, -50, 5), shortArrayOf(10, 30, 0)),
        )
    }

    @Test
    fun `mix saturates instead of wrapping`() {
        val mixed = mixPcm16(shortArrayOf(30_000, -30_000), shortArrayOf(30_000, -30_000))
        assertArrayEquals(shortArrayOf(Short.MAX_VALUE, Short.MIN_VALUE), mixed)
    }

    @Test
    fun `mix keeps the mic length and treats a short playback as silence`() {
        assertArrayEquals(
            shortArrayOf(1, 2, 3),
            mixPcm16(shortArrayOf(1, 2, 3), shortArrayOf()),
        )
        assertArrayEquals(
            shortArrayOf(2, 2, 3),
            mixPcm16(shortArrayOf(1, 2, 3), shortArrayOf(1)),
        )
    }

    @Test
    fun `bytes round trip little endian`() {
        val samples = shortArrayOf(0, 1, -1, 12_345, Short.MIN_VALUE)
        val bytes = shortsToPcm16(samples)
        assertEquals(samples.size * 2, bytes.size)
        assertEquals(0x39, bytes[6].toInt())
        assertEquals(0x30, bytes[7].toInt())
        assertArrayEquals(samples, pcm16ToShorts(bytes, bytes.size))
    }

    @Test
    fun `pcm16ToShorts ignores a trailing odd byte and honours len`() {
        assertArrayEquals(shortArrayOf(1), pcm16ToShorts(byteArrayOf(1, 0, 9, 9), 3))
    }

    @Test
    fun `playback buffer returns written samples in order then zero padding`() {
        val buf = PlaybackBuffer(capacity = 8)
        buf.write(shortArrayOf(1, 2, 3))
        assertArrayEquals(shortArrayOf(1, 2), buf.read(2))
        assertArrayEquals(shortArrayOf(3, 0, 0), buf.read(3))
        assertArrayEquals(shortArrayOf(0, 0), buf.read(2))
    }

    @Test
    fun `playback buffer drops the oldest samples when full`() {
        val buf = PlaybackBuffer(capacity = 4)
        buf.write(shortArrayOf(1, 2, 3))
        buf.write(shortArrayOf(4, 5, 6))
        assertEquals(4, buf.size)
        assertArrayEquals(shortArrayOf(3, 4, 5, 6), buf.read(4))
    }

    @Test
    fun `playback buffer keeps only the tail of an oversized write`() {
        val buf = PlaybackBuffer(capacity = 3)
        buf.write(shortArrayOf(1, 2, 3, 4, 5))
        assertArrayEquals(shortArrayOf(3, 4, 5), buf.read(3))
    }

    @Test
    fun `playback buffer clear empties it`() {
        val buf = PlaybackBuffer(capacity = 4)
        buf.write(shortArrayOf(1, 2))
        buf.clear()
        assertEquals(0, buf.size)
    }
}
