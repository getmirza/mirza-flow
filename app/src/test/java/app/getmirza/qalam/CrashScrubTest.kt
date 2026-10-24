package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CrashScrubTest {
    private val m = CrashScrub.MASK

    @Test fun keepsPlainText() {
        assertEquals("WebSocket closed: code 1006", CrashScrub.scrub("WebSocket closed: code 1006"))
        assertNull(CrashScrub.scrub(null))
        assertEquals("", CrashScrub.scrub(""))
    }

    @Test fun masksBearerAndJwt() {
        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjMifQ.abc_DEF-123"
        assertEquals("Authorization: Bearer $m", CrashScrub.scrub("Authorization: Bearer $jwt"))
        assertFalse(CrashScrub.scrub("failed for $jwt")!!.contains("eyJ"))
    }

    @Test fun masksTokenFields() {
        assertEquals("{\"refresh_token\":\"$m\"}", CrashScrub.scrub("{\"refresh_token\":\"r-123.abc\"}"))
        assertEquals("usso-access-token=$m; path=/", CrashScrub.scrub("usso-access-token=xyz789; path=/"))
        assertEquals("?api_key=$m&x=1", CrashScrub.scrub("?api_key=k1&x=1"))
    }

    @Test fun masksEmailAndPhone() {
        assertEquals("user $m not found", CrashScrub.scrub("user ali@example.com not found"))
        assertEquals("phone $m", CrashScrub.scrub("phone 09121234567"))
        assertEquals("phone $m", CrashScrub.scrub("phone +989121234567"))
        assertEquals("id 1909121234567", CrashScrub.scrub("id 1909121234567"))
    }
}
