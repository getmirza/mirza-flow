package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReportTest {
    @After fun reset() { Report.sink = null }

    @Test fun `without a sink nothing happens and nothing throws`() {
        Report.sink = null
        Report.problem("dictation_failed", "x")
    }

    @Test fun `detail is scrubbed before it reaches the sink`() {
        var seen: String? = null
        Report.sink = Report.Sink { _, detail, _, _ -> seen = detail }
        Report.problem("dictation_failed", "failed for user@example.com with Bearer abc.def")
        assertEquals("failed for [redacted] with Bearer [redacted]", seen)
    }

    @Test fun `a failing sink never breaks the caller`() {
        Report.sink = Report.Sink { _, _, _, _ -> error("boom") }
        Report.problem("dictation_failed", "x")
    }

    @Test fun `tags and error are passed through`() {
        var tags: Map<String, String>? = null
        var err: Throwable? = null
        val boom = RuntimeException("net")
        Report.sink = Report.Sink { _, _, e, t -> tags = t; err = e }
        Report.problem("k", "d", boom, mapOf("operation_id" to "1"))
        assertEquals(mapOf("operation_id" to "1"), tags)
        assertEquals(boom, err)
        assertNull(null)
    }
}
