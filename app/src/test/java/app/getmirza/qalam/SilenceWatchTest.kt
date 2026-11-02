package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Android hands the microphone to a meeting app (Meet, WhatsApp) and gives every other app exact zeros
 * ("silenced"). A real quiet room is never exactly zero, so two seconds of zeros means the microphone was taken.
 */
class SilenceWatchTest {
    private val changes = mutableListOf<Boolean>()
    private val watch = SilenceWatch { changes += it }
    private val zeros = ByteArray(3_200) // 100 ms of 16 kHz mono 16-bit
    private val quietRoom = ByteArray(3_200).also { it[100] = 3; it[2_001] = -2 }

    @Test
    fun `two seconds of exact zeros says the microphone was taken`() {
        repeat(19) { watch.frame(zeros, zeros.size) }
        assertEquals(emptyList<Boolean>(), changes)
        watch.frame(zeros, zeros.size)
        assertEquals(listOf(true), changes)
        repeat(10) { watch.frame(zeros, zeros.size) }
        assertEquals(listOf(true), changes) // said once, not every frame
    }

    @Test
    fun `a quiet room is not silence, and sound coming back clears it`() {
        repeat(40) { watch.frame(quietRoom, quietRoom.size) }
        assertEquals(emptyList<Boolean>(), changes)
        repeat(25) { watch.frame(zeros, zeros.size) }
        watch.frame(quietRoom, quietRoom.size)
        assertEquals(listOf(true, false), changes)
    }

    @Test
    fun `only the bytes given are looked at`() {
        val tail = ByteArray(6_400).also { it[5_000] = 9 } // sound only after the first 3200 bytes
        repeat(20) { watch.frame(tail, 3_200) }
        assertEquals(listOf(true), changes)
    }
}
