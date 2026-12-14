package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Card 117 (14 Dec): on one phone 55 of about 100 dictations in two weeks ended while recording as «taken by the app»
 * (telemetry `taken_by_app`, `accepted_during=recording`), the recording stopped and the raw live text, never cleaned,
 * stayed in the field. An app that only settles the composing text, with the words still in the field, has not taken
 * them: the dictation goes on, as it already did during the wait.
 */
class LiveTextSettledTest {
    @Test
    fun `recording, the app settled the live text and it is still in the field - the dictation goes on`() {
        assertEquals(LiveTextReport.SETTLED, liveTextReport(DictationState.Recording("سلام"), fieldHoldsLive = true))
    }

    @Test
    fun `recording, the live text is gone from the field - the app took it`() {
        assertEquals(LiveTextReport.TAKEN, liveTextReport(DictationState.Recording("سلام"), fieldHoldsLive = false))
    }

    @Test
    fun `waiting for the text, as before - settled when it is still there, else taken`() {
        assertEquals(LiveTextReport.SETTLED, liveTextReport(DictationState.Finishing("سلام"), fieldHoldsLive = true))
        assertEquals(LiveTextReport.SETTLED, liveTextReport(DictationState.Cleaning, fieldHoldsLive = true))
        assertEquals(LiveTextReport.TAKEN, liveTextReport(DictationState.Cleaning, fieldHoldsLive = false))
    }

    @Test
    fun `no dictation under way - taken, as before`() {
        assertEquals(LiveTextReport.TAKEN, liveTextReport(DictationState.Idle, fieldHoldsLive = true))
    }
}
