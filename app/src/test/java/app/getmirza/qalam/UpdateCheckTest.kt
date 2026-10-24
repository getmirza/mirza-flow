package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    private val url = "https://getmirza.ir/app/mirza-qalam.apk"

    @Test fun comparesVersions() {
        assertTrue(UpdateCheck.isNewer("0.9.32", "0.9.31"))
        assertTrue(UpdateCheck.isNewer("0.10.0", "0.9.31"))
        assertTrue(UpdateCheck.isNewer("1.0", "0.9.99"))
        assertFalse(UpdateCheck.isNewer("0.9.31", "0.9.31"))
        assertFalse(UpdateCheck.isNewer("0.9.0", "0.9.31"))
    }

    @Test fun offersNewerVersion() {
        val o = UpdateCheck.offer("0.9.32", "0.6.0", url, " fixes ", "0.9.31")!!
        assertEquals("0.9.32", o.version)
        assertEquals(url, o.url)
        assertEquals("fixes", o.changelog)
        assertFalse(o.required)
    }

    @Test fun requiredBelowMinVersion() {
        assertTrue(UpdateCheck.offer("0.9.32", "0.9.32", url, null, "0.9.31")!!.required)
    }

    @Test fun noOfferWhenCurrentOrMissing() {
        assertNull(UpdateCheck.offer("0.9.31", null, url, null, "0.9.31"))
        assertNull(UpdateCheck.offer("", null, url, null, "0.9.31"))
        assertNull(UpdateCheck.offer("0.9.32", null, null, null, "0.9.31"))
    }

    @Test fun rejectsUntrustedUrls() {
        assertNull(UpdateCheck.offer("0.9.32", null, "http://getmirza.ir/app/x.apk", null, "0.9.31"))
        assertNull(UpdateCheck.offer("0.9.32", null, "https://evil.example/x.apk", null, "0.9.31"))
        assertNull(UpdateCheck.offer("0.9.32", null, "https://getmirza.ir.evil.example/x.apk", null, "0.9.31"))
        assertNull(UpdateCheck.offer("0.9.32", null, "https://getmirza.ir/app/page", null, "0.9.31"))
    }
}
