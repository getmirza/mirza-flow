package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateCheckTest {
    private val url = "https://getmirza.ir/app/mirza-qalam.apk"
    private val sha = "a".repeat(64)

    @Test fun comparesVersions() {
        assertTrue(UpdateCheck.isNewer("0.9.32", "0.9.31"))
        assertTrue(UpdateCheck.isNewer("0.10.0", "0.9.31"))
        assertTrue(UpdateCheck.isNewer("1.0", "0.9.99"))
        assertFalse(UpdateCheck.isNewer("0.9.31", "0.9.31"))
        assertFalse(UpdateCheck.isNewer("0.9.0", "0.9.31"))
    }

    @Test fun offersNewerVersion() {
        val o = UpdateCheck.offer("0.9.32", "0.6.0", url, " fixes ", "0.9.31", sha256 = sha)!!
        assertEquals("0.9.32", o.version)
        assertEquals(url, o.url)
        assertEquals("fixes", o.changelog)
        assertFalse(o.required)
    }

    @Test fun requiredBelowMinVersion() {
        assertTrue(UpdateCheck.offer("0.9.32", "0.9.32", url, null, "0.9.31", sha256 = sha)!!.required)
    }

    @Test fun noOfferWhenCurrentOrMissing() {
        assertNull(UpdateCheck.offer("0.9.31", null, url, null, "0.9.31", sha256 = sha))
        assertNull(UpdateCheck.offer("", null, url, null, "0.9.31", sha256 = sha))
        assertNull(UpdateCheck.offer("0.9.32", null, null, null, "0.9.31", sha256 = sha))
    }

    @Test fun rejectsUntrustedUrls() {
        assertNull(UpdateCheck.offer("0.9.32", null, "http://getmirza.ir/app/x.apk", null, "0.9.31", sha256 = sha))
        assertNull(UpdateCheck.offer("0.9.32", null, "https://evil.example/x.apk", null, "0.9.31", sha256 = sha))
        assertNull(UpdateCheck.offer("0.9.32", null, "https://getmirza.ir.evil.example/x.apk", null, "0.9.31", sha256 = sha))
        assertNull(UpdateCheck.offer("0.9.32", null, "https://getmirza.ir/app/page", null, "0.9.31", sha256 = sha))
    }

    @Test
    fun `the published hash is kept only when it is a real sha-256`() {
        val good = "a".repeat(64)
        assertEquals(good, UpdateCheck.offer("0.9.32", null, url, null, "0.9.31", sha256 = good.uppercase(), sizeBytes = 10)!!.sha256)
    }

    @Test
    fun `no offer without a real sha-256 - nothing is downloaded unchecked`() {
        assertNull(UpdateCheck.offer("0.9.32", null, url, null, "0.9.31", sha256 = "abc"))
        assertNull(UpdateCheck.offer("0.9.32", null, url, null, "0.9.31", sha256 = null))
        assertNull(UpdateCheck.offer("0.9.32", null, url, null, "0.9.31"))
    }

    @Test
    fun `a test build takes the newer of the test and public releases`() {
        val beta = UpdateCheck.offer("0.10.7", null, url, null, "0.10.5", channel = UpdateCheck.BETA, sha256 = sha)
        val stable = UpdateCheck.offer("0.10.6", null, url, null, "0.10.5", sha256 = sha)
        assertEquals("0.10.7", UpdateCheck.newest(stable, beta)!!.version)
        val laterStable = UpdateCheck.offer("0.11.0", null, url, null, "0.10.5", sha256 = sha)
        assertEquals(UpdateCheck.STABLE, UpdateCheck.newest(laterStable, beta)!!.channel)
        assertNull(UpdateCheck.newest(null, null))
    }
}

class UpdateStateTest {
    private val ready = UpdateDownloads.State(UpdateDownloads.Phase.READY, "0.3.4", 100)

    @Test fun aDownloadOfTheRunningVersionIsNotNews() {
        assertEquals(UpdateDownloads.State(), UpdateCheck.stillNews(ready, "0.3.4"))
    }

    @Test fun aDownloadOfAnOlderVersionIsNotNews() {
        assertEquals(UpdateDownloads.State(), UpdateCheck.stillNews(ready, "0.3.5"))
    }

    @Test fun aDownloadOfANewerVersionStays() {
        assertEquals(ready, UpdateCheck.stillNews(ready, "0.3.3"))
    }

    @Test fun aFailedDownloadOfTheRunningVersionGoesToo() {
        val failed = UpdateDownloads.State(UpdateDownloads.Phase.FAILED, "0.3.4", null, "x")
        assertEquals(UpdateDownloads.State(), UpdateCheck.stillNews(failed, "0.3.4"))
    }

    // Owner, 16 Nov: the keyboard's «بررسی به‌روزرسانی» said at once to check the internet: a keyboard build not
    // marked as a test build looked nowhere.
    @Test fun `an app with no public release always reads its own list`() {
        assertTrue(UpdateCheck.readsTestList(UpdateCheck.STABLE, hasPublicRelease = false))
        assertTrue(UpdateCheck.readsTestList(UpdateCheck.BETA, hasPublicRelease = false))
        assertTrue(UpdateCheck.readsTestList(UpdateCheck.BETA, hasPublicRelease = true))
        assertFalse(UpdateCheck.readsTestList(UpdateCheck.STABLE, hasPublicRelease = true))
    }
}
