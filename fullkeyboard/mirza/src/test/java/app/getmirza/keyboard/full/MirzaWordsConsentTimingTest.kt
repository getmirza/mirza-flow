package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Owner, 1 Dec (flow screen 11): the long «کمک به بهتر شدن کیبورد» page no longer comes right after the first run. A
 * short card at the top of Settings asks, once, after a few days of use.
 */
class MirzaWordsConsentTimingTest {
    private val day = 24 * 60 * 60 * 1000L
    private val first = 1_000_000_000L

    @Test fun `not on the first days`() {
        assertEquals(false, MirzaWordReports.cardDue(asked = false, firstOpenMs = first, nowMs = first))
        assertEquals(false, MirzaWordReports.cardDue(asked = false, firstOpenMs = first, nowMs = first + 3 * day - 1))
    }

    @Test fun `after three days, once`() {
        assertEquals(true, MirzaWordReports.cardDue(asked = false, firstOpenMs = first, nowMs = first + 3 * day))
        assertEquals(false, MirzaWordReports.cardDue(asked = true, firstOpenMs = first, nowMs = first + 30 * day))
    }

    @Test fun `an unknown first open waits`() {
        assertEquals(false, MirzaWordReports.cardDue(asked = false, firstOpenMs = 0L, nowMs = first))
    }
}
