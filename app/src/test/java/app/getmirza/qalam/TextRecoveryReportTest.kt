package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.UnknownHostException

/** GlitchTip holds faults: the account not reached over the phone's network is not one (MIRZA-QALAM-1B). */
class TextRecoveryReportTest {
    private val reports = mutableListOf<String>()

    init {
        Report.sink = Report.Sink { kind, _, _, _ -> reports.add(kind) }
    }

    @After fun reset() { Report.sink = null }

    @Test
    fun `the account not reached over the network is not reported`() {
        TextRecovery.reportFailure(UnknownHostException("Unable to resolve host"))
        TextRecovery.reportFailure(IOException("request failed", UnknownHostException("Unable to resolve host")))
        assertTrue(reports.toString(), reports.isEmpty())
    }

    @Test
    fun `an answer the server should not give is reported`() {
        TextRecovery.reportFailure(ApiException(404, "Not found; try again."))
        assertEquals(listOf("text_recovery_failed"), reports)
    }
}
