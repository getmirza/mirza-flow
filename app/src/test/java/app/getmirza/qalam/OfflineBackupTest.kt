package app.getmirza.qalam

import app.getmirza.qalam.OfflineBackup.Action
import app.getmirza.qalam.OfflineBackup.Input
import app.getmirza.qalam.OfflineBackup.Part
import app.getmirza.qalam.OfflineBackup.Phase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** «پشتیبان بدون اینترنت»: one state and one card from the speech model and the picture model together. */
class OfflineBackupTest {
    private var previousLang = Lang.FA

    @Before fun setUp() { previousLang = AppLanguage.current; AppLanguage.current = Lang.FA }
    @After fun tearDown() { AppLanguage.current = previousLang }

    private fun input(speech: Part = Part.MISSING, ocr: Part = Part.MISSING, speechFraction: Float? = null, ocrFraction: Float? = null,
                      wifiOnly: Boolean = true, online: Boolean = true, error: String? = null, hadOnlineResult: Boolean = false, dismissed: Boolean = false,
                      language: String? = null, speechInUse: Boolean = false) =
        Input(speech, speechMb = 60, speechFraction = speechFraction, ocr = ocr, ocrMb = 15, ocrFraction = ocrFraction,
            wifiOnly = wifiOnly, online = online, error = error, hadOnlineResult = hadOnlineResult, dismissed = dismissed,
            language = language, speechInUse = speechInUse)

    @Test
    fun `delete takes the speech model only when it is just a backup, and says exactly what goes`() {
        val backup = OfflineBackup.decide(input(speech = Part.READY, ocr = Part.READY))
        assertTrue(backup.deletesSpeech)
        assertTrue(OfflineBackup.deleteWarning(backup).contains("مدل گفتار این پشتیبان"))
        assertTrue(OfflineBackup.deleteWarning(backup).contains("«صدای من» می‌مانند"))

        val dictating = OfflineBackup.decide(input(speech = Part.READY, ocr = Part.READY, speechInUse = true))
        assertFalse(dictating.deletesSpeech)
        assertTrue(OfflineBackup.deleteWarning(dictating).contains("مدل گفتار می‌ماند"))
        assertEquals(Action.DELETE, OfflineBackup.look(dictating, library = false)!!.link!!.action)

        // Only the model dictation runs on: the card has nothing of its own to delete.
        val only = OfflineBackup.decide(input(speech = Part.READY, ocr = Part.ABSENT, speechInUse = true))
        assertNull(OfflineBackup.look(only, library = false)!!.link)
        // A speech model that is not on the phone yet is never said to be deleted.
        assertFalse(OfflineBackup.decide(input(speech = Part.MISSING, ocr = Part.READY)).deletesSpeech)
    }

    @Test
    fun `the card says which spoken language the phone writes, and nothing when it has no speech part`() {
        val fa = OfflineBackup.look(OfflineBackup.decide(input(language = "fa")), library = false)!!
        assertTrue(fa.body.contains("زبان گفتار: فارسی"))
        val en = OfflineBackup.look(OfflineBackup.decide(input(speech = Part.READY, ocr = Part.READY, language = "en")), library = false)!!
        assertTrue(en.body.contains("زبان گفتار: English"))
        val noSpeech = OfflineBackup.look(OfflineBackup.decide(input(speech = Part.ABSENT, language = "fa")), library = false)!!
        assertFalse(noSpeech.body.contains("زبان گفتار"))
    }

    @Test
    fun `nothing on the phone, the offer is for both and the size is their sum`() {
        val state = OfflineBackup.decide(input())
        assertEquals(Phase.OFFER, state.phase)
        assertEquals(75, state.mb)
    }

    @Test
    fun `what is on the phone already is not counted again`() {
        val state = OfflineBackup.decide(input(speech = Part.READY))
        assertEquals(Phase.OFFER, state.phase)
        assertEquals(15, state.mb)
    }

    @Test
    fun `it is ready only when every part of it is on the phone, and then the size is all of it`() {
        assertEquals(Phase.OFFER, OfflineBackup.decide(input(speech = Part.MISSING, ocr = Part.READY)).phase)
        val ready = OfflineBackup.decide(input(speech = Part.READY, ocr = Part.READY))
        assertEquals(Phase.READY, ready.phase)
        assertEquals(75, ready.mb)
    }

    @Test
    fun `a part this phone or account does not have is left out, and with no part there is no card`() {
        // Signed out: the speech backup needs an account; the picture model alone is the backup.
        val ocrOnly = OfflineBackup.decide(input(speech = Part.ABSENT))
        assertEquals(Phase.OFFER, ocrOnly.phase)
        assertEquals(15, ocrOnly.mb)
        assertEquals(Phase.READY, OfflineBackup.decide(input(speech = Part.ABSENT, ocr = Part.READY)).phase)
        assertEquals(Phase.HIDDEN, OfflineBackup.decide(input(speech = Part.ABSENT, ocr = Part.ABSENT)).phase)
        assertNull(OfflineBackup.look(OfflineBackup.decide(input(speech = Part.ABSENT, ocr = Part.ABSENT)), library = false))
    }

    @Test
    fun `downloading wins over queued, queued over failed, failed over a plain offer`() {
        assertEquals(Phase.DOWNLOADING, OfflineBackup.decide(input(speech = Part.QUEUED, ocr = Part.DOWNLOADING)).phase)
        assertEquals(Phase.QUEUED, OfflineBackup.decide(input(speech = Part.QUEUED, ocr = Part.FAILED)).phase)
        assertEquals(Phase.FAILED, OfflineBackup.decide(input(speech = Part.FAILED, ocr = Part.MISSING)).phase)
        // One part came, the other failed: still not ready.
        assertEquals(Phase.FAILED, OfflineBackup.decide(input(speech = Part.READY, ocr = Part.FAILED)).phase)
    }

    @Test
    fun `the bar is the share of everything, so it does not jump back when the first part is done`() {
        // 60 MB of speech half way, 15 MB of pictures not started: 30 of 75.
        assertEquals(40, OfflineBackup.decide(input(speech = Part.DOWNLOADING, speechFraction = 0.5f, ocr = Part.QUEUED)).percent)
        // Speech is there, pictures at a third: 65 of 75.
        assertEquals(86, OfflineBackup.decide(input(speech = Part.READY, ocr = Part.DOWNLOADING, ocrFraction = 1f / 3)).percent)
        // No size known yet: the bar only moves.
        val unknown = OfflineBackup.decide(input(speech = Part.DOWNLOADING, ocr = Part.MISSING))
        assertNull(unknown.percent)
        assertEquals(-1, OfflineBackup.look(unknown, library = false)!!.percent)
    }

    @Test
    fun `the main button waits for Wi-Fi and the second one starts now`() {
        val look = OfflineBackup.look(OfflineBackup.decide(input()), library = false)!!
        assertEquals(Action.WIFI, look.primary!!.action)
        assertEquals("با وای‌فای دانلود کن (۷۵ مگابایت)", look.primary!!.label)
        assertEquals(Action.NOW, look.link!!.action)
        assertNull(look.secondary)
    }

    @Test
    fun `without internet there is nothing to start now, only the Wi-Fi queue`() {
        val look = OfflineBackup.look(OfflineBackup.decide(input(online = false)), library = false)!!
        assertEquals(Action.WIFI, look.primary!!.action)
        assertNull(look.link)
    }

    @Test
    fun `queued for Wi-Fi it can be cancelled or started now, queued for any internet only cancelled`() {
        val wifi = OfflineBackup.look(OfflineBackup.decide(input(speech = Part.QUEUED, ocr = Part.QUEUED)), library = false)!!
        assertEquals(Action.STOP, wifi.secondary!!.action)
        assertEquals(Action.NOW, wifi.link!!.action)
        assertNull(wifi.primary)
        val any = OfflineBackup.look(OfflineBackup.decide(input(speech = Part.QUEUED, ocr = Part.QUEUED, wifiOnly = false)), library = false)!!
        assertNull(any.link)
        assertEquals(Action.STOP, any.secondary!!.action)
    }

    @Test
    fun `a download can be stopped, a failed one says why and is offered again`() {
        val down = OfflineBackup.look(OfflineBackup.decide(input(speech = Part.DOWNLOADING, speechFraction = 0.1f)), library = false)!!
        assertEquals(Action.STOP, down.secondary!!.action)
        assertNull(down.primary)
        val failed = OfflineBackup.look(OfflineBackup.decide(input(speech = Part.FAILED, error = "جا نیست")), library = false)!!
        assertEquals("جا نیست", failed.body)
        assertTrue(failed.errorTone)
        assertEquals(Action.WIFI, failed.primary!!.action)
    }

    @Test
    fun `delete is offered only once the backup is on the phone, and only in Settings`() {
        val ready = OfflineBackup.decide(input(speech = Part.READY, ocr = Part.READY, hadOnlineResult = true))
        assertEquals(Action.DELETE, OfflineBackup.look(ready, library = false)!!.link!!.action)
        assertNull(OfflineBackup.look(ready, library = true))
        val offer = OfflineBackup.look(OfflineBackup.decide(input()), library = false)!!
        assertFalse(listOfNotNull(offer.primary, offer.link, offer.secondary).any { it.action == Action.DELETE })
    }

    @Test
    fun `the library offers it only after the first online text, and never again once closed`() {
        assertNull(OfflineBackup.look(OfflineBackup.decide(input()), library = true))
        val offered = OfflineBackup.look(OfflineBackup.decide(input(hadOnlineResult = true)), library = true)
        assertNotNull(offered)
        assertEquals(Action.DISMISS, offered!!.secondary!!.action)
        assertEquals(Action.WIFI, offered.primary!!.action)
        assertNull(OfflineBackup.look(OfflineBackup.decide(input(hadOnlineResult = true, dismissed = true)), library = true))
        // Closing it on the library does not take the card out of Settings.
        assertNotNull(OfflineBackup.look(OfflineBackup.decide(input(hadOnlineResult = true, dismissed = true)), library = false))
    }

    @Test
    fun `once asked for on the library, the same card shows the queue and the download there`() {
        val queued = OfflineBackup.look(OfflineBackup.decide(input(speech = Part.QUEUED, ocr = Part.QUEUED, hadOnlineResult = true)), library = true)!!
        assertEquals(Action.STOP, queued.secondary!!.action)
        assertNotNull(OfflineBackup.look(OfflineBackup.decide(input(speech = Part.DOWNLOADING, hadOnlineResult = true)), library = true))
    }

    @Test
    fun `the words say only what this backup holds`() {
        val both = OfflineBackup.look(OfflineBackup.decide(input()), library = false)!!.body
        assertTrue(both.contains("ضبط‌ها و عکس‌ها"))
        val speechOnly = OfflineBackup.look(OfflineBackup.decide(input(ocr = Part.ABSENT)), library = false)!!.body
        assertTrue(speechOnly.contains("ضبط‌ها") && !speechOnly.contains("عکس"))
        val ocrOnly = OfflineBackup.look(OfflineBackup.decide(input(speech = Part.ABSENT)), library = false)!!.body
        assertTrue(ocrOnly.contains("عکس‌ها") && ocrOnly.contains("انتخاب مدل‌ها"))
    }
}
