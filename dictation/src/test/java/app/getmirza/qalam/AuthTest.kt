package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `parses tokens from oauth standard response`() {
        val raw = """{"access_token":"at_123","token_type":"Bearer","expires_in":3600,"refresh_token":"rt_456"}"""
        val tokens = parseOAuthTokens(raw)
        assertEquals(UssoTokens("at_123", "rt_456"), tokens)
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
    fun `extracts user display name from jwt claims`() {
        val token = jwt("""{"sub":"usr_1","name":"علی احمدی","phone_number":"09121112233"}""")
        assertEquals("علی احمدی", extractUserDisplayName(token))

        val phoneToken = jwt("""{"sub":"usr_2","phone_number":"09121112233"}""")
        assertEquals("09121112233", extractUserDisplayName(phoneToken))
    }

    @Test
    fun `the account id is never a display name`() {
        // Owner, 18 Dec 2026: «وارد شده‌اید: 01a28a95-…» confuses people; a token with only an id has no name.
        assertNull(extractUserDisplayName(jwt("""{"sub":"01a28a95-adbe-7384-985b-5a96ab809ab5"}""")))
        assertNull(shownAccountName("01a28a95-adbe-7384-985b-5a96ab809ab5"))
        assertEquals("علی احمدی", shownAccountName(" علی احمدی "))
        assertNull(shownAccountName(""))
    }

    @Test
    fun `pkce verifier and challenge generate valid formats`() {
        val verifier = Pkce.generateVerifier()
        assertEquals(43, verifier.length)
        assertTrue(verifier.matches(Regex("[A-Za-z0-9_-]+")))

        val challenge = Pkce.generateChallenge(verifier)
        assertEquals(43, challenge.length)
        assertTrue(challenge.matches(Regex("[A-Za-z0-9_-]+")))

        val state = Pkce.generateState()
        assertTrue(state.length >= 16)
    }

    @Test
    fun `finds cookie values`() {
        val jar = "a=1; usso-access-token=eyJ.a.b; usso-refresh-token=\"eyJ.r.s\""
        assertEquals("eyJ.a.b", cookieValue(jar, "usso-access-token"))
        assertEquals("eyJ.r.s", cookieValue(jar, "usso-refresh-token"))
        assertNull(cookieValue(jar, "missing"))
        assertNull(cookieValue(null, "a"))
    }

    @Test
    fun `requests only scopes allowed by usso`() {
        assertEquals("openid profile read write", AuthManager.SCOPES)
    }

    @Test
    fun `uses registered usso redirect uri`() {
        assertEquals("app.getmirza.qalam:/oauth", AuthManager.REDIRECT_URI)
    }
}
