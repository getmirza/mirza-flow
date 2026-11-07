package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class LiveTextFeedTest {
    @Test
    fun `reconnecting waits longer each time but never more than thirty seconds`() {
        assertEquals(2_000L, LiveTextFeed.backoffMs(1))
        assertEquals(4_000L, LiveTextFeed.backoffMs(2))
        assertEquals(8_000L, LiveTextFeed.backoffMs(3))
        assertEquals(30_000L, LiveTextFeed.backoffMs(5))
        assertEquals(30_000L, LiveTextFeed.backoffMs(50))
    }

    @Test
    fun `sign-in, credit and service errors stop the draft, a dropped network does not`() {
        assertNotNull(LiveTextFeed.giveUpNote(ApiException(401, "x")))
        assertTrue(LiveTextFeed.giveUpNote(ApiException(402, "x"))!!.contains("اعتبار"))
        assertNotNull(LiveTextFeed.giveUpNote(ApiException(403, "x")))
        assertNull(LiveTextFeed.giveUpNote(ApiException(500, "x")))
        assertNull(LiveTextFeed.giveUpNote(IOException("connection reset")))
    }

    @Test
    fun `a short draft is shown whole and a long one is cut at a word`() {
        assertEquals("سلام دنیا", LiveTextFeed.tail("سلام دنیا"))
        val long = "کلمه ".repeat(1000)
        val shown = LiveTextFeed.tail(long)
        assertTrue(shown.startsWith("…"))
        assertTrue(shown.length <= 1_201)
        assertTrue(shown.trimEnd().endsWith("کلمه"))
        assertTrue(!shown.drop(1).startsWith("له")) // never starts in the middle of a word
    }
}
