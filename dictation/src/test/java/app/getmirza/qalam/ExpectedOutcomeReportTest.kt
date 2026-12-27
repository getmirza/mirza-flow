package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.net.SocketException
import java.net.UnknownHostException

/** GlitchTip holds faults: expected ends (silence, no credit, no network) are counted as events, not reported. */
class ExpectedOutcomeReportTest {
    private val reports = mutableListOf<String>()
    private val ports = FakePorts()
    private val controller = DictationController(ports, { false }, {})

    init {
        Report.sink = Report.Sink { kind, _, _, _ -> reports.add(kind) }
    }

    @After fun reset() { Report.sink = null }

    private fun open() {
        controller.press()
        ports.listener!!.onOpen()
    }

    @Test
    fun `silence is not a fault`() {
        open()
        controller.release()
        ports.listener!!.onMessage(ServerMessage.Finished("t"))
        assertEquals("no_speech", (controller.state as DictationState.Failed).code)
        assertTrue(reports.toString(), reports.isEmpty())
    }

    @Test
    fun `a refusal for no credit is not a fault`() {
        open()
        ports.listener!!.onMessage(ServerMessage.Error("You have only 0 coins", code = "insufficient_quota"))
        assertTrue((controller.state as DictationState.Failed).noCredit)
        assertTrue(reports.toString(), reports.isEmpty())
    }

    @Test
    fun `no internet and no model on the phone is not a fault of ours`() {
        ports.internet = false
        controller.press()
        ports.listener!!.onFailure(RuntimeException("no route to host"))
        assertEquals("no_internet", (controller.state as DictationState.Failed).code)
        assertTrue(reports.toString(), "dictation_failed" !in reports)
    }

    @Test
    fun `a server error is still reported`() {
        open()
        ports.listener!!.onMessage(ServerMessage.Error("Realtime session failed"))
        ports.listener!!.onMessage(ServerMessage.Error("Realtime session failed"))
        assertTrue(reports.toString(), "dictation_server_error" in reports)
    }

    @Test
    fun `a later try that fails on the network is not reported, any other failure is`() {
        DictationRecovery.reportFailure("a", UnknownHostException("Unable to resolve host"))
        DictationRecovery.reportFailure("b", SocketException("Connection reset"))
        assertTrue(reports.toString(), reports.isEmpty())
        DictationRecovery.reportFailure("c", ApiException(500, "server error"))
        DictationRecovery.reportFailure("d", FileNotFoundException("gone"))
        DictationRecovery.reportFailure("e", IllegalStateException("bug"))
        assertEquals(3, reports.size)
        assertTrue(DictationRecovery.isNetwork(IOException("unexpected end of stream")))
    }
}
