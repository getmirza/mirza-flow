package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AudioFormatsTest {
    @Test fun wavHeaderDescribesPcm16Mono16k() {
        val h = wavHeader(32_000)
        val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(44, h.size)
        assertEquals("RIFF", String(h, 0, 4))
        assertEquals(36 + 32_000, b.getInt(4))
        assertEquals("WAVE", String(h, 8, 4))
        assertEquals(1, b.getShort(20).toInt())      // PCM
        assertEquals(1, b.getShort(22).toInt())      // mono
        assertEquals(16_000, b.getInt(24))            // sample rate
        assertEquals(32_000, b.getInt(28))            // byte rate
        assertEquals(16, b.getShort(34).toInt())     // bits
        assertEquals("data", String(h, 36, 4))
        assertEquals(32_000, b.getInt(40))
    }

    @Test fun parsesTaskStates() {
        assertEquals(TranscribeStatus.State.DONE, TranscribeStatus.parse("completed", "متن", null).state)
        assertEquals("متن", TranscribeStatus.parse("completed", "متن", null).text)
        assertEquals(TranscribeStatus.State.RUNNING, TranscribeStatus.parse("processing", null, null).state)
        assertEquals(TranscribeStatus.State.RUNNING, TranscribeStatus.parse(null, null, null).state)
        val failed = TranscribeStatus.parse("error", null, "provider down")
        assertEquals(TranscribeStatus.State.FAILED, failed.state)
        assertEquals("provider down", failed.error)
        assertNull(failed.text)
    }
}
