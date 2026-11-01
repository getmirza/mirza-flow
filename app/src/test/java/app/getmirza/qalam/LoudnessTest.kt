package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** How loud the recording is, every 50 ms, in decibels: what the live timeline draws (plan §5.3). */
class LoudnessTest {
    private fun pcm(samples: ShortArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        samples.forEachIndexed { i, s -> out[2 * i] = (s.toInt() and 0xFF).toByte(); out[2 * i + 1] = (s.toInt() shr 8).toByte() }
        return out
    }

    private fun tone(amplitude: Double, count: Int) = ShortArray(count) { (amplitude * 32767 * sin(2 * PI * 440 * it / 16_000.0)).toInt().toShort() }

    @Test
    fun `a 100 ms block of 16 kHz audio gives two 50 ms slices`() {
        val levels = Loudness.slices(pcm(tone(0.5, 1600)), 3200)
        assertEquals(2, levels.size)
    }

    @Test
    fun `a full-scale tone is near 0 dB peak and -3 dB rms, half scale 6 dB lower`() {
        val full = Loudness.slices(pcm(tone(1.0, 800)), 1600).single()
        assertEquals(0f, full.peakDb, 0.5f)
        assertEquals(-3f, full.rmsDb, 0.5f)
        val half = Loudness.slices(pcm(tone(0.5, 800)), 1600).single()
        assertEquals(-6f, half.peakDb, 0.5f)
        assertEquals(-9f, half.rmsDb, 0.5f)
    }

    @Test
    fun `silence sits at the floor of the scale, never below it`() {
        val quiet = Loudness.slices(ByteArray(1600), 1600).single()
        assertEquals(Loudness.FLOOR_DB, quiet.peakDb, 0f)
        assertEquals(Loudness.FLOOR_DB, quiet.rmsDb, 0f)
    }

    @Test
    fun `the scale maps -60 dB to 0 and 0 dB to 1, so quiet and loud are far apart`() {
        assertEquals(0f, Loudness.height(-60f), 0f)
        assertEquals(1f, Loudness.height(0f), 0f)
        assertEquals(0.5f, Loudness.height(-30f), 0.001f)
        // A voice across the room (−40 dB) still shows a third of the height; on a linear scale it was 1 %.
        assertTrue(Loudness.height(-40f) > 0.3f)
    }

    @Test
    fun `levels are kept per 50 ms and read back by time`() {
        val levels = LiveLevels()
        levels.add(0, Loudness.Level(-20f, -30f))
        levels.add(50, Loudness.Level(-10f, -15f))
        assertEquals(2, levels.size)
        assertEquals(-10f, levels.at(60)!!.peakDb, 0f)
        assertEquals(null, levels.at(5_000))
        assertEquals(100L, levels.durationMs)
    }

    @Test
    fun `the noise floor is the quiet tenth of the last ten seconds`() {
        val levels = LiveLevels()
        // Ten seconds: mostly speech at −20 dB, with a quiet room at −50 dB a fifth of the time.
        for (i in 0 until 200) levels.add(i * 50L, Loudness.Level(-15f, if (i % 5 == 0) -50f else -20f))
        assertEquals(-50f, levels.noiseFloor(10_000), 0.5f)
        // Silence counts as a slice, not as a hole: nothing recorded yet means the bottom of the scale.
        assertEquals(Loudness.FLOOR_DB, LiveLevels().noiseFloor(0), 0f)
    }

    @Test
    fun `a slice is speech only when it is clearly above the room`() {
        assertTrue(Loudness.isVoice(Loudness.Level(-20f, -30f), floorDb = -50f))
        assertTrue(!Loudness.isVoice(Loudness.Level(-40f, -47f), floorDb = -50f))
    }

    @Test
    fun `the store grows past its first size without losing anything`() {
        val levels = LiveLevels(initial = 4)
        for (i in 0 until 1000) levels.add(i * 50L, Loudness.Level(-i / 20f, -i / 20f))
        assertEquals(1000, levels.size)
        assertEquals(-49.95f, levels.at(999 * 50L)!!.peakDb, 0.01f)
        levels.clear()
        assertEquals(0, levels.size)
    }
}
