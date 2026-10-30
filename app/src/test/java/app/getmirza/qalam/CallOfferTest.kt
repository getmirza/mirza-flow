package app.getmirza.qalam

import android.media.AudioManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallOfferTest {
    @Test
    fun `no call means no offer, even with a meeting app open`() {
        val offer = CallOffer()
        assertFalse(offer.shouldOffer(inCall = false, recording = false, enabled = true))
    }

    @Test
    fun `a call is offered once`() {
        val offer = CallOffer()
        assertTrue(offer.shouldOffer(inCall = true, recording = false, enabled = true))
        assertFalse(offer.shouldOffer(inCall = true, recording = false, enabled = true))
        assertFalse(offer.shouldOffer(inCall = true, recording = false, enabled = true))
    }

    @Test
    fun `the next call is offered again`() {
        val offer = CallOffer()
        assertTrue(offer.shouldOffer(inCall = true, recording = false, enabled = true))
        assertFalse(offer.shouldOffer(inCall = false, recording = false, enabled = true))
        assertTrue(offer.shouldOffer(inCall = true, recording = false, enabled = true))
    }

    @Test
    fun `never while recording or when turned off`() {
        assertFalse(CallOffer().shouldOffer(inCall = true, recording = true, enabled = true))
        assertFalse(CallOffer().shouldOffer(inCall = true, recording = false, enabled = false))
    }

    @Test
    fun `a call that starts while recording is not offered after the recording ends mid-call`() {
        // Recording ended during the call: the user already chose; the call was seen, but not offered yet.
        val offer = CallOffer()
        assertFalse(offer.shouldOffer(inCall = true, recording = true, enabled = true))
        assertTrue(offer.shouldOffer(inCall = true, recording = false, enabled = true))
    }

    @Test
    fun `the offer leaves when the call ends or a recording starts`() {
        val offer = CallOffer()
        assertTrue(offer.shouldHide(inCall = false, recording = false))
        assertTrue(offer.shouldHide(inCall = true, recording = true))
        assertFalse(offer.shouldHide(inCall = true, recording = false))
    }

    @Test
    fun `phone and app calls both count, ordinary sound does not`() {
        assertTrue(CallOffer.isCallMode(AudioManager.MODE_IN_CALL))
        assertTrue(CallOffer.isCallMode(AudioManager.MODE_IN_COMMUNICATION))
        assertFalse(CallOffer.isCallMode(AudioManager.MODE_NORMAL))
        assertFalse(CallOffer.isCallMode(AudioManager.MODE_RINGTONE))
    }
}
