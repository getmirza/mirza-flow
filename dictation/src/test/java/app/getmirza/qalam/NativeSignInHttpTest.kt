package app.getmirza.qalam

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

/**
 * The sign-in server is a fake here (MockWebServer, a real local socket): what is sent, how the answers are read, and
 * what happens when they are refused.
 */
class NativeSignInHttpTest {
    private lateinit var server: MockWebServer
    private lateinit var native: NativeSignIn

    @Before
    fun setUp() {
        AppIdentity.appId = "app.getmirza.qalam"
        AppIdentity.clientId = "mirza-flow"
        server = MockWebServer()
        server.start()
        // A client as the app builds it: no cookie jar (the default), and redirects are the code's business.
        native = NativeSignIn(OkHttpClient(), server.url("/api/sso/v1").toString().removeSuffix("/"))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sha256Hex(text: String) =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun challengeJson(salt: String, number: Long, picture: String? = null): String {
        val pictureJson = if (picture == null) "" else ",\"codeChallenge\":{\"image\":\"$picture\",\"length\":4}"
        return """{"algorithm":"SHA-256","challenge":"${sha256Hex(salt + number)}","maxnumber":10000,"salt":"$salt","signature":"sig"$pictureJson}"""
    }

    private fun header(request: okhttp3.mockwebserver.RecordedRequest): JSONObject =
        JSONObject(String(Base64.getDecoder().decode(request.getHeader("x-altcha-payload"))))

    // ---- From the session to the code (authorize) ----------------------------------------------------

    @Test
    fun `authorize sends the session as Bearer, is not followed, and reads the code from the redirect`() {
        server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", "app.getmirza.qalam:/oauth?code=code-1&state=state-value-0123456789"))

        val code = native.authorize(UssoTokens("session-access", "session-refresh"), "state-value-0123456789", "challenge-x")

        assertEquals("code-1", code)
        val req = server.takeRequest()
        assertTrue(req.path!!.startsWith("/api/sso/v1/oauth/authorize?"))
        assertTrue(req.path!!.contains("code_challenge_method=S256"))
        assertTrue(req.path!!.contains("client_id=mirza-flow"))
        assertEquals("Bearer session-access", req.getHeader("Authorization"))
        assertNull(req.getHeader("Cookie"))
        assertTrue(!req.getHeader("User-Agent")!!.contains("Mozilla"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `authorize does not follow a redirect to a web address`() {
        server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", "/api/sso/v1/elsewhere"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))

        assertThrows(SignInException::class.java) { native.authorize(UssoTokens("a", "r"), "state-value-0123456789", "c") }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `authorize refuses a redirect with another state`() {
        server.enqueue(MockResponse().setResponseCode(307).addHeader("Location", "app.getmirza.qalam:/oauth?code=code-1&state=someone-else"))
        val e = assertThrows(SignInException::class.java) { native.authorize(UssoTokens("a", "r"), "state-value-0123456789", "c") }
        assertEquals("state_mismatch", e.errorCode)
    }

    @Test
    fun `authorize with a refusal from the server is an error with its code`() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error_code":"unauthenticated","message":{"en":"x","fa":"y"}}"""))
        val e = assertThrows(SignInException::class.java) { native.authorize(UssoTokens("a", "r"), "state-value-0123456789", "c") }
        assertEquals("unauthenticated", e.errorCode)
    }

    // ---- Phone code ------------------------------------------------------------------------------------

    @Test
    fun `request-otp sends the phone, the app hash and a solved proof of work`() {
        server.enqueue(MockResponse().setBody(challengeJson("salt-a", 4321)))
        server.enqueue(MockResponse().setBody("""{"status":"success"}"""))

        native.requestOtp("09121234567", "e/QGRZkiHdv", null)

        assertEquals("/api/sso/v1/captcha/challenge", server.takeRequest().path)
        val otp = server.takeRequest()
        assertEquals("/api/sso/v1/auth/request-otp", otp.path)
        assertEquals(4321L, header(otp).getLong("number"))
        val body = JSONObject(otp.body.readUtf8())
        assertEquals("09121234567", body.getString("identifier"))
        assertEquals("phone", body.getString("type"))
        assertEquals("e/QGRZkiHdv", body.getString("android_app_hash"))
        assertNull(otp.getHeader("Cookie"))
    }

    @Test
    fun `the login reuses the solved challenge and sends the code`() {
        server.enqueue(MockResponse().setBody(challengeJson("salt-b", 55)))
        server.enqueue(MockResponse().setBody("""{"status":"completed","tokens":{"access":"acc","refresh":"ref"},"sub":"u1"}"""))

        val tokens = native.loginWithCode("09121234567", "123456", null)

        assertEquals(UssoTokens("acc", "ref"), tokens)
        server.takeRequest() // the challenge
        val login = server.takeRequest()
        assertEquals("/api/sso/v1/auth/login", login.path)
        val body = JSONObject(login.body.readUtf8())
        assertEquals("phone/otp", body.getString("method"))
        assertEquals("123456", body.getString("secret"))
    }

    @Test
    fun `a login that needs another step hands over to the browser`() {
        server.enqueue(MockResponse().setBody(challengeJson("salt-c", 8)))
        server.enqueue(MockResponse().setBody("""{"status":"mfa_required","next_step":"totp"}"""))

        assertThrows(SignInNeedsBrowser::class.java) { native.loginWithCode("09121234567", "123456", null) }
    }

    @Test
    fun `a picture challenge waits for the letters, then sends them with the proof`() {
        server.enqueue(MockResponse().setBody(challengeJson("img.salt-d", 12, picture = "data:image/png;base64,AAAA")))
        server.enqueue(MockResponse().setBody("""{"status":"success"}"""))

        val asked = assertThrows(CaptchaImageNeeded::class.java) { native.requestOtp("09121234567", null, null) }
        assertEquals("data:image/png;base64,AAAA", asked.image)
        assertEquals(4, asked.length)

        native.requestOtp("09121234567", null, "ab12")

        // The same challenge was kept: only one challenge request was made.
        assertEquals("/api/sso/v1/captcha/challenge", server.takeRequest().path)
        val otp = server.takeRequest()
        assertEquals("ab12", header(otp).getString("code"))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `a refused proof gets one new challenge and one more try`() {
        server.enqueue(MockResponse().setBody(challengeJson("salt-e", 3)))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error_code":"captcha_error","message":{"en":"x","fa":"y"}}"""))
        server.enqueue(MockResponse().setBody(challengeJson("salt-f", 6)))
        server.enqueue(MockResponse().setBody("""{"status":"success"}"""))

        native.requestOtp("09121234567", null, null)

        assertEquals(4, server.requestCount)
    }

    @Test
    fun `a server error reads as the server's own code`() {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error_code":"google_auth_invalid","message":{"en":"bad","fa":"بد"}}"""))

        val e = assertThrows(SignInException::class.java) { native.loginWithGoogle("token") }
        assertEquals("google_auth_invalid", e.errorCode)
        assertTrue(e.message!!.isNotEmpty())
        assertNull(server.takeRequest().getHeader("Cookie"))
    }
}
