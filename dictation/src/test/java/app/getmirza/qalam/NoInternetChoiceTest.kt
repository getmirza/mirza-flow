package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

/** Owner, 4 Dec: with no internet and the offline model on the phone, dictation is written on the phone. */
class NoInternetChoiceTest {
    @Test
    fun `no internet and the model on the phone - the phone writes it, whatever the person chose`() {
        assertEquals(Engine.OFFLINE, chooseEngine(preferOffline = false, modelReady = true, signedIn = true, online = false))
        assertEquals(Engine.OFFLINE, chooseEngine(preferOffline = false, modelReady = true, signedIn = false, online = false))
        assertEquals(Engine.OFFLINE, chooseEngine(preferOffline = true, modelReady = true, signedIn = true, online = false))
    }

    @Test
    fun `internet and a signed-in account - the server writes it unless the person chose the phone`() {
        assertEquals(Engine.ONLINE, chooseEngine(preferOffline = false, modelReady = true, signedIn = true, online = true))
        assertEquals(Engine.OFFLINE, chooseEngine(preferOffline = true, modelReady = true, signedIn = true, online = true))
    }

    @Test
    fun `no internet and no model - the server is tried, and the panel says what to do`() {
        assertEquals(Engine.ONLINE, chooseEngine(preferOffline = false, modelReady = false, signedIn = true, online = false))
        assertEquals("اینترنت نیست. برای دیکته‌ی بدون اینترنت، مدل آفلاین را از تنظیمات بگیرید.", NoInternet.needsModel())
    }

    @Test
    fun `the offline line says the text was written offline`() {
        assertEquals("اینترنت نیست؛ آفلاین نوشته شد.", NoInternet.offlineWritten())
    }
}
