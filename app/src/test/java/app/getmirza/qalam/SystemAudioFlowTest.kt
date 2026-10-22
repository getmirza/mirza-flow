package app.getmirza.qalam

import app.getmirza.qalam.SystemAudioFlow.Action
import app.getmirza.qalam.SystemAudioFlow.Phase
import org.junit.Assert.assertEquals
import org.junit.Test

class SystemAudioFlowTest {
    @Test
    fun `mic already granted goes straight to consent`() {
        val f = SystemAudioFlow()
        assertEquals(Action.REQUEST_CONSENT, f.begin(micGranted = true))
        assertEquals(Phase.AWAITING_CONSENT, f.phase)
    }

    @Test
    fun `mic grant callback automatically requests consent`() {
        val f = SystemAudioFlow()
        assertEquals(Action.REQUEST_MIC, f.begin(micGranted = false))
        assertEquals(Action.REQUEST_CONSENT, f.onMicResult(granted = true))
        assertEquals(Phase.AWAITING_CONSENT, f.phase)
    }

    @Test
    fun `mic denial aborts and resets`() {
        val f = SystemAudioFlow()
        f.begin(micGranted = false)
        assertEquals(Action.ABORT_MIC_DENIED, f.onMicResult(granted = false))
        assertEquals(Phase.OFF, f.phase)
    }

    @Test
    fun `consent denial aborts without starting the service`() {
        val f = SystemAudioFlow()
        f.begin(micGranted = true)
        assertEquals(Action.ABORT_CONSENT_DENIED, f.onConsentResult(granted = false))
        assertEquals(Phase.OFF, f.phase)
    }

    @Test
    fun `consent then service ready starts recording`() {
        val f = SystemAudioFlow()
        f.begin(micGranted = true)
        assertEquals(Action.START_SERVICE, f.onConsentResult(granted = true))
        assertEquals(Phase.STARTING_SERVICE, f.phase)
        assertEquals(Action.START_RECORDING, f.onServiceReady(ok = true))
        assertEquals(Phase.READY, f.phase)
    }

    @Test
    fun `service failure stops the service and resets`() {
        val f = SystemAudioFlow()
        f.begin(micGranted = true)
        f.onConsentResult(granted = true)
        assertEquals(Action.ABORT_SERVICE_FAILED, f.onServiceReady(ok = false))
        assertEquals(Phase.OFF, f.phase)
    }

    @Test
    fun `stale callbacks are ignored`() {
        val f = SystemAudioFlow()
        assertEquals(Action.NONE, f.onMicResult(granted = true))
        assertEquals(Action.NONE, f.onConsentResult(granted = true))
        assertEquals(Action.NONE, f.onServiceReady(ok = true))
        assertEquals(Phase.OFF, f.phase)
    }

    @Test
    fun `begin while a flow is active is ignored`() {
        val f = SystemAudioFlow()
        f.begin(micGranted = true)
        assertEquals(Action.NONE, f.begin(micGranted = true))
        assertEquals(Phase.AWAITING_CONSENT, f.phase)
    }

    @Test
    fun `projection stop while ready turns capture off`() {
        val f = SystemAudioFlow()
        f.begin(micGranted = true)
        f.onConsentResult(granted = true)
        f.onServiceReady(ok = true)
        assertEquals(Action.NOTIFY_STOPPED, f.onProjectionStopped())
        assertEquals(Phase.OFF, f.phase)
        assertEquals(Action.NONE, f.onProjectionStopped())
    }

    @Test
    fun `reset returns to off from any phase`() {
        val f = SystemAudioFlow()
        f.begin(micGranted = false)
        f.reset()
        assertEquals(Phase.OFF, f.phase)
        assertEquals(Action.REQUEST_CONSENT, f.begin(micGranted = true))
    }
}
