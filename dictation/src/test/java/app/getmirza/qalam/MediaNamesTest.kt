package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MediaNamesTest {
    @Test fun `upload name has no spaces`() {
        assertEquals("ضبط_2026-10-30_13.12.ogg", MediaNames.uploadName("ضبط 2026-10-30 13.12.ogg"))
        assertEquals("recording", MediaNames.uploadName("   "))
    }

    @Test fun `an old link with spaces is made valid`() {
        val fixed = MediaNames.safeUrl("https://mirza.uln.me/api/media/v1/f/01a/ضبط 2026-10-30 13.12.ogg")
        assertEquals("https://mirza.uln.me/api/media/v1/f/01a/ضبط%202026-10-30%2013.12.ogg", fixed)
        assertFalse(fixed.any { it.isWhitespace() })
    }
}
