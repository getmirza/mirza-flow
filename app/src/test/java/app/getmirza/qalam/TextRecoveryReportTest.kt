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

    private val events = mutableListOf<String>()
    private val errorsBefore = Monitoring.errors

    init {
        Report.sink = Report.Sink { kind, _, _, _ -> reports.add(kind) }
        // Every usage event leaves its name and properties here first.
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) = Unit
            override fun setTag(key: String, value: String) = Unit
            override fun breadcrumb(category: String, message: String) { events.add(message) }
        }
    }

    @After fun reset() { Report.sink = null; Monitoring.errors = errorsBefore }

    @Test
    fun `the account not reached over the network, or a sign-in that ended, is not reported`() {
        TextRecovery.reportFailure(UnknownHostException("Unable to resolve host"))
        TextRecovery.reportFailure(IOException("request failed", UnknownHostException("Unable to resolve host")))
        TextRecovery.reportFailure(ApiException(401, "signed out"))
        assertTrue(reports.toString(), reports.isEmpty())
        assertEquals(listOf("UnknownHostException", "IOException", "http_401"), events.map { it.substringAfter("reason=") })
        assertTrue(events.toString(), events.all { it.startsWith("text_recovery_deferred ") })
    }

    @Test
    fun `an answer the server should not give is reported`() {
        TextRecovery.reportFailure(ApiException(404, "Not found; try again."))
        assertEquals(listOf("text_recovery_failed"), reports)
    }
}
