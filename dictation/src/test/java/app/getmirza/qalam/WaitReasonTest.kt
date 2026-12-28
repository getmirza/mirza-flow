package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WaitReasonTest {
    private val recording = DictationState.Recording("")

    private fun of(
        state: DictationState = recording,
        offline: Boolean = false,
        noInternet: Boolean = false,
        serverFallback: Boolean = false,
        afterNoCredit: Boolean = false,
        slowLink: Boolean = false,
    ) = WaitReason.of(state, offline, noInternet, serverFallback, afterNoCredit, slowLink)

    @Test fun `a usual dictation shows no line`() = assertNull(of())

    @Test fun `the phone's model after a server failure says the server is down`() =
        assertEquals(WaitReason.SERVER_DOWN, of(offline = true, serverFallback = true, noInternet = true))

    @Test fun `no internet says so`() = assertEquals(WaitReason.NO_INTERNET, of(offline = true, noInternet = true))

    @Test fun `the free model after the credit ran out says so`() =
        assertEquals(WaitReason.NO_CREDIT, of(offline = true, afterNoCredit = true))

    @Test fun `a chosen offline model is usual`() = assertNull(of(offline = true))

    @Test fun `a slow link while sending says wait`() =
        assertEquals(WaitReason.SLOW_LINK, of(state = DictationState.Finishing("x"), slowLink = true))

    @Test fun `idle and failed show no line`() {
        assertNull(of(state = DictationState.Idle, offline = true, noInternet = true))
        assertNull(of(state = DictationState.Failed("x"), slowLink = true))
    }
}
