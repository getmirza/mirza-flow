package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rule of [LiveTextStabiliser] by itself; whole dictations are replayed in DictationStableTextTest. */
class LiveTextStabiliserTest {
    private val s = LiveTextStabiliser()
    private fun partial(text: String, at: Long = 0) = s.offer(text, partial = true, nowMs = at)
    private fun final(text: String, at: Long = 0) = s.offer(text, partial = false, nowMs = at)

    @Test
    fun `what counts as shorter - fewer words or letters cut from the end, never a changed word or a space at the end`() {
        assertTrue(LiveTextStabiliser.shrinks("یک دو سه", "یک دو"))
        assertTrue(LiveTextStabiliser.shrinks("یک دو سه", ""))
        assertTrue(LiveTextStabiliser.shrinks("می‌خواهم", "می‌خوا"))
        assertTrue("fewer words, though more letters", LiveTextStabiliser.shrinks("a b c", "abcdefgh"))
        assertFalse(LiveTextStabiliser.shrinks("یک دو سه", "یک دو سی"))
        assertFalse("a changed word of fewer letters", LiveTextStabiliser.shrinks("یک دو می‌خواهم", "یک دو رفت"))
        assertFalse(LiveTextStabiliser.shrinks("یک دو ", "یک دو"))
        assertFalse(LiveTextStabiliser.shrinks("یک دو", "یک دو سه"))
        assertFalse("a half-space joins one word", LiveTextStabiliser.shrinks("می‌خواهم", "می‌خواهیم"))
        assertFalse(LiveTextStabiliser.shrinks("", "یک"))
    }

    @Test
    fun `what is shown is always a text that was offered, whole`() {
        val offered = listOf("a b c d", "a b", "a b x", "a", "a", "a b c d e", "q")
        val seen = offered.map { partial(it) }
        assertTrue("$seen", seen.all { it in offered })
        assertEquals(listOf("a b c d", "a b c d", "a b x", "a b x", "a", "a b c d e", "a b c d e"), seen)
        assertEquals("held back: a b, a, q", 3, s.held)
        assertEquals("shown in the end: a b x, a", 2, s.applied)
    }

    @Test
    fun `a final message never takes words out by itself - its partial does, or a quiet link`() {
        partial("a b c d")
        assertEquals("a b c d", final("a b"))
        assertEquals("the same answer", "a b c d", partial("a b c"))
        assertEquals("a second answer, but its partial may still come", "a b c d", final("a b c", at = 100))
        assertFalse(s.tick(LiveTextStabiliser.SETTLE_MS - 1))
        assertEquals("a b c d", s.shown)
        assertTrue(s.tick(LiveTextStabiliser.SETTLE_MS))
        assertEquals("a b c", s.shown)
        assertFalse("nothing is held back any more", s.tick(10 * LiveTextStabiliser.SETTLE_MS))
    }

    @Test
    fun `a new link - the words stay until its text is as long, or the time is over`() {
        final("a b c d ")
        s.restarted(1_000)
        assertEquals("a b c d ", partial("a", at = 1_100))
        assertFalse("a quiet new link takes nothing out in that time", s.tick(1_000 + LiveTextStabiliser.CATCH_UP_MS - 1))
        assertEquals("a b c d ", partial("a b", at = 2_000))
        assertEquals("as long: shown", "a b c e", partial("a b c e", at = 3_000))
        assertEquals("the usual rule again", "a b c e", partial("a b", at = 3_100))
        assertEquals("a b", partial("a b", at = 3_200))

        s.restarted(5_000)
        assertEquals("a b", partial("a", at = 5_100))
        assertEquals("the time is over", "a", partial("a", at = 5_101 + LiveTextStabiliser.CATCH_UP_MS))
        assertEquals("one hold for each link, and the one between", 3, s.held)
    }

    @Test
    fun `a new link with nothing shown yet holds nothing back`() {
        s.restarted(0)
        assertEquals("a", partial("a"))
        assertEquals(0, s.held)
    }

    // Review of 19214b52: a new link that has sent no words yet has nothing to show, however long it is quiet.
    @Test
    fun `a new link that has sent no words never empties the words shown`() {
        final("a b")
        s.restarted(0)
        assertFalse(s.tick(LiveTextStabiliser.CATCH_UP_MS + LiveTextStabiliser.SETTLE_MS + 1))
        assertEquals("a b", s.shown)
        assertEquals(0, s.applied)
    }

    // Review of 19214b52: the time alone never cuts the words while the new link's text still grows.
    @Test
    fun `a new link whose text still grows keeps the words past the time, and a text that stops growing shorter is counted`() {
        val cap = LiveTextStabiliser.CATCH_UP_MS
        final("a b c d e ")
        s.restarted(0)
        assertEquals("a b c d e ", partial("a", at = 100))
        assertEquals("a b c d e ", partial("a b", at = cap - 1))
        assertEquals("grew a moment ago", "a b c d e ", partial("a b c", at = cap + 5_000))
        assertFalse(s.tick(cap + 6_000))
        assertEquals("a changed word is no growth", "a b c d e ", partial("a b x", at = cap + 7_000))
        assertEquals("no growth for the whole time: the new link's text", "a b x", partial("a b x", at = 2 * cap + 5_001))
        assertEquals(1, s.held)
        assertEquals(1, s.applied)
    }
}
