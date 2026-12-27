package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.FileNotFoundException
import java.io.IOException
import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import java.net.SocketException
import java.net.UnknownHostException

/** GlitchTip holds faults: expected ends (silence, no credit, no network) are counted as events, not reported. */
class ExpectedOutcomeReportTest {
    private val reports = mutableListOf<String>()
    private val details = mutableListOf<String>()
    private val tags = mutableListOf<Map<String, String>>()
    private val ports = FakePorts()
    private val controller = DictationController(ports, { false }, {})

    init {
        Report.sink = Report.Sink { kind, detail, _, t -> reports.add(kind); details.add(detail); tags.add(t) }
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
    }

    @Test
    fun `a cleanup refused after the raw text was written is still reported`() {
        val controller = DictationController(ports, { true }, {})
        controller.press()
        ports.listener!!.onOpen()
        controller.release()
        ports.listener!!.onMessage(ServerMessage.Final("سلام"))
        ports.listener!!.onMessage(ServerMessage.Finished("t"))
        ports.cleanupDone!!(Result.failure(ApiException(402, "no credit")))
        assertEquals(listOf("سلام"), ports.committed)
        assertTrue(reports.toString(), "dictation_failed" in reports)
    }

    @Test
    fun `a long recording with no speech heard is reported with its length`() {
        open()
        ports.frameSink!!(ByteArray(640_000), 640_000)
        controller.release()
        ports.listener!!.onMessage(ServerMessage.Finished("t"))
        assertEquals("no_speech", (controller.state as DictationState.Failed).code)
        assertTrue(details.toString(), details.any { it.endsWith("recorded 20 s") })
    }

    @Test
    fun `a later try refused for no credit or sign-in is not a fault`() {
        DictationRecovery.reportFailure("a", ApiException(402, "no credit"))
        DictationRecovery.reportFailure("b", ApiException(401, "signed out"))
        assertTrue(reports.toString(), reports.isEmpty())
    }

    @Test
    fun `only the phone's network counts as network`() {
        assertTrue(DictationRecovery.isNetwork(SSLHandshakeException("connection closed")))
        assertTrue(DictationRecovery.isNetwork(IOException("unexpected end of stream", java.io.EOFException())))
        assertTrue(DictationRecovery.isNetwork(java.net.SocketTimeoutException()))
        val certificate = SSLHandshakeException("Trust anchor not found").apply { initCause(CertificateException()) }
        assertTrue(!DictationRecovery.isNetwork(certificate))
        assertTrue(!DictationRecovery.isNetwork(IOException("write failed: ENOSPC (No space left on device)")))
        assertTrue(!DictationRecovery.isNetwork(IOException("no proof for the sign-in server (KeyStoreException)")))
    }

    @Test
    fun `giving up names the last failure and its recording, and says nothing when only refusals are left`() {
        DictationRecovery.reportGaveUp(DictationRecovery.Outcome(0, 1, false))
        assertTrue(reports.toString(), reports.isEmpty())
        DictationRecovery.reportGaveUp(DictationRecovery.Outcome(0, 2, false, "op-9" to "UnknownHostException"))
        assertEquals(listOf("dictation_recovery_gave_up"), reports)
        assertEquals("op-9", tags.single()["operation_id"])
        assertTrue(details.single(), "UnknownHostException" in details.single())
    }
}
