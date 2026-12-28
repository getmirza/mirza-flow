package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Test

/** Owner, 22 Dec 2026: word reports are on by default; the notice shows from the first run until it is answered. */
class MirzaWordsConsentTimingTest {
    @Test fun `from the first run, until answered`() {
        assertEquals(true, MirzaWordReports.cardDue(asked = false))
        assertEquals(false, MirzaWordReports.cardDue(asked = true))
    }
}
