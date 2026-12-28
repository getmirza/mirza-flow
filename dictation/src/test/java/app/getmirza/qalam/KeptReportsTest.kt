package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class KeptReportsTest {
    private var saved = ""
    private val kept = KeptReports({ saved }, { saved = it })
    private val sent = ArrayList<String>()

    @Test
    fun `a report that did not arrive goes later, once, in order`() {
        kept.add("a")
        kept.drain({ true }) { throw IOException("no line") }
        kept.add("b")
        assertEquals("a\nb", saved)
        // A new process reads the same store.
        KeptReports({ saved }, { saved = it }).drain({ true }) { sent += it; 204 }
        assertEquals(listOf("a", "b"), sent)
        assertEquals("", saved)
    }

    @Test
    fun `a busy server gets it later, a refused one does not hold the others`() {
        kept.add("a"); kept.add("b")
        kept.drain({ true }) { 503 }
        assertEquals("a\nb", saved)
        kept.drain({ true }) { sent += it; if (it == "a") 422 else 204 }
        assertEquals(listOf("a", "b"), sent)
        assertEquals("", saved)
    }

    @Test
    fun `with the usage switch off they are dropped`() {
        kept.add("a")
        kept.drain({ false }) { sent += it; 204 }
        assertTrue(sent.isEmpty())
        assertEquals("", saved)
    }

    @Test
    fun `one added while another is sent stays, and only the last fifty are kept`() {
        kept.add("a")
        kept.drain({ true }) { if (it == "a") { kept.add("b"); 204 } else throw IOException() }
        assertEquals("b", saved)
        repeat(60) { kept.add("n$it") }
        assertEquals(KeptReports.KEEP, saved.lines().size)
        assertEquals("n59", saved.lines().last())
    }

    @Test
    fun `only link records and bad ways are kept`() {
        assertTrue(KeptReports.keeps("dictation_timing", mapOf("path" to "live")))
        assertTrue(KeptReports.keeps("dictation_route_poor", emptyMap()))
        assertFalse(KeptReports.keeps("dictation_timing", mapOf("tail_writes" to 0)))
        assertFalse(KeptReports.keeps("dictation_error", emptyMap()))
    }
}
