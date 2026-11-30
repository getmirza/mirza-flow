package com.anysoftkeyboard.mirza

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/**
 * KS-8: the key-reaction measurement starts at the touch that goes down and closes at the next drawn frame. A touch
 * going up, or a switch tap in between, must not replace it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MirzaSpeedTest {
    private var summary: Array<LongArray>? = null

    @Before
    fun setUp() {
        MirzaSpeed.reset()
        MirzaSpeed.sPaused = false
        MirzaSpeed.sink = MirzaSpeed.Sink { _, stats -> summary = stats }
    }

    @After
    fun tearDown() {
        MirzaSpeed.sink = null
        MirzaSpeed.reset()
    }

    private fun advance(ms: Long) = ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(ms))

    @Test
    fun `KS-8 a key reaction runs from the touch down to the frame, not from the touch up`() {
        val down = android.os.SystemClock.uptimeMillis()
        MirzaSpeed.touched(down) // DOWN
        advance(30)
        MirzaSpeed.touchUp(android.os.SystemClock.uptimeMillis()) // UP: must not restart the measurement
        advance(20)
        MirzaSpeed.frameDrawn()
        MirzaSpeed.report()
        val reaction = requireNotNull(summary)[MirzaSpeed.KEY_REACTION]
        assertEquals("one reaction measured", 1L, reaction[0])
        assertEquals("from the DOWN: 50 ms, not 20 ms from the UP", 50L, reaction[1])
    }

    @Test
    fun `KS-8 a switch tap between a touch and its frame replaces the wait and is counted`() {
        val down = android.os.SystemClock.uptimeMillis()
        MirzaSpeed.touched(down)
        advance(5)
        MirzaSpeed.waitForFrame(MirzaSpeed.SWITCH, android.os.SystemClock.uptimeMillis())
        assertEquals("the replaced key reaction is counted", 1L, MirzaSpeed.replacedWaits())
    }

    @Test
    fun `KS-8 a letter is measured from the touch that typed it, and the touch ends with it`() {
        val down = android.os.SystemClock.uptimeMillis()
        MirzaSpeed.touched(down)
        advance(40)
        MirzaSpeed.charWritten()
        advance(70)
        MirzaSpeed.charWritten() // no touch since: nothing to measure from
        MirzaSpeed.report()
        val written = requireNotNull(summary)[MirzaSpeed.CHAR_WRITTEN]
        assertEquals("one letter measured", 1L, written[0])
        assertEquals(40L, written[1])
    }
}
