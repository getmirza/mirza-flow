package ir.getmirza.flow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class AuthTest {
    private fun jwt(payload: String): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        return enc.encodeToString("""{"alg":"none"}""".toByteArray()) + "." +
            enc.encodeToString(payload.toByteArray()) + ".sig"
    }

    @Test
    fun `reads exp from jwt`() {
        assertEquals(1_800_000_000L, jwtExpiry(jwt("""{"sub":"u1","exp":1800000000}""")))
    }

    @Test
    fun `missing or broken exp is null`() {
        assertNull(jwtExpiry(jwt("""{"sub":"u1"}""")))
        assertNull(jwtExpiry("not-a-jwt"))
        assertNull(jwtExpiry(""))
    }

    @Test
    fun `parses tokens from refresh response`() {
        val tokens = parseRefreshTokens("""{"status":"refreshed","tokens":{"access":"a1","refresh":"r1"}}""")
        assertEquals(UssoTokens("a1", "r1"), tokens)
    }

    @Test
    fun `refresh response without tokens is null`() {
        assertNull(parseRefreshTokens("""{"status":"refreshed"}"""))
        assertNull(parseRefreshTokens("oops"))
    }

    @Test
    fun `finds cookie values`() {
        val jar = "a=1; usso-access-token=eyJ.a.b; usso-refresh-token=\"eyJ.r.s\""
        assertEquals("eyJ.a.b", cookieValue(jar, "usso-access-token"))
        assertEquals("eyJ.r.s", cookieValue(jar, "usso-refresh-token"))
        assertNull(cookieValue(jar, "missing"))
        assertNull(cookieValue(null, "a"))
    }
}
