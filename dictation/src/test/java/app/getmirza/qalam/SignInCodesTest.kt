package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

/** The pure parts of the in-app sign-in: numbers, SMS codes, the app hash, the proof of work, redirects and answers. */
class SignInCodesTest {
    @Before
    fun identity() {
        AppIdentity.appId = "app.getmirza.qalam"
        AppIdentity.clientId = "mirza-flow"
    }

    // ---- Phone numbers ---------------------------------------------------------------------------------

    @Test
    fun `a mobile number is normalised to 09 and nine digits`() {
        assertEquals("09121234567", PhoneNumber.normalize("09121234567"))
        assertEquals("09121234567", PhoneNumber.normalize("۰۹۱۲۱۲۳۴۵۶۷"))
        assertEquals("09121234567", PhoneNumber.normalize("٠٩١٢١٢٣٤٥٦٧"))
        assertEquals("09121234567", PhoneNumber.normalize("+98 912 123 4567"))
        assertEquals("09121234567", PhoneNumber.normalize("0098-912-123-4567"))
        assertEquals("09121234567", PhoneNumber.normalize("989121234567"))
        assertEquals("09121234567", PhoneNumber.normalize("9121234567"))
        assertEquals("09121234567", PhoneNumber.normalize(" ۰۹۱۲ ۱۲۳ ۴۵۶۷ "))
    }

    @Test
    fun `anything else is not a mobile number`() {
        assertNull(PhoneNumber.normalize(""))
        assertNull(PhoneNumber.normalize("abc"))
        assertNull(PhoneNumber.normalize("0912123456"))
        assertNull(PhoneNumber.normalize("0212345678"))
        assertNull(PhoneNumber.normalize("091212345678"))
        assertNull(PhoneNumber.normalize("+1 912 123 4567"))
    }

    // ---- SMS codes -------------------------------------------------------------------------------------

    @Test
    fun `the code is the digits after the label in the sign-in SMS`() {
        assertEquals("123456", OtpText.extract("میرزا\nکد ورود: 123456\ne/QGRZkiHdv"))
    }

    @Test
    fun `Persian digits in the SMS are read as numbers`() {
        assertEquals("654321", OtpText.extract("میرزا\nکد ورود: ۶۵۴۳۲۱\ne/QGRZkiHdv"))
    }

    @Test
    fun `without the label the first run of 4 to 8 digits is the code`() {
        assertEquals("4821", OtpText.extract("Your code is 4821. e/QGRZkiHdv"))
    }

    @Test
    fun `an SMS with no code gives nothing`() {
        assertNull(OtpText.extract("no digits here, only e/QGRZkiHdv"))
        assertNull(OtpText.extract("12"))
    }

    // ---- App hash --------------------------------------------------------------------------------------

    /** The lowercase hex of the release certificate's DER bytes (public: the certificate is in every APK). */
    private fun releaseCertHex(): String =
        javaClass.classLoader!!.getResourceAsStream("app-release-cert.hex")!!.bufferedReader().readText().trim()

    @Test
    fun `the app hash matches the one the sign-in server lists for the full app`() {
        assertEquals("e/QGRZkiHdv", AppHash.of("app.getmirza.qalam", releaseCertHex()))
    }

    @Test
    fun `the app hash matches the one the sign-in server lists for the keyboard app`() {
        assertEquals("3UpYwsShlzN", AppHash.of("app.getmirza.keyboard", releaseCertHex()))
    }

    @Test
    fun `an uppercase certificate gives another hash`() {
        assertFalse(AppHash.of("app.getmirza.qalam", releaseCertHex().uppercase()) == "e/QGRZkiHdv")
    }

    // ---- Proof of work (ALTCHA) ------------------------------------------------------------------------

    private fun sha256Hex(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun challenge(salt: String, number: Long, maxNumber: Long = 10_000, picture: String = "") = AltchaChallenge(
        algorithm = "SHA-256",
        challenge = sha256Hex(salt + number),
        maxNumber = maxNumber,
        salt = salt,
        signature = "sig",
        image = picture.ifEmpty { null },
        imageLength = if (picture.isEmpty()) 0 else 4,
    )

    @Test
    fun `the solver finds the number whose hash is the challenge`() {
        assertEquals(777L, Altcha.solve(challenge("salt-x", 777)))
    }

    @Test
    fun `a challenge nobody can solve gives nothing`() {
        val impossible = challenge("salt-y", 5).copy(challenge = "00".repeat(32))
        assertNull(Altcha.solve(impossible))
    }

    @Test
    fun `the header carries the solved challenge as base64 JSON`() {
        val header = Altcha.header(challenge("salt-z", 42), 42, code = null)
        val json = org.json.JSONObject(String(Base64.getDecoder().decode(header)))
        assertEquals("SHA-256", json.getString("algorithm"))
        assertEquals(42L, json.getLong("number"))
        assertEquals("salt-z", json.getString("salt"))
        assertEquals("sig", json.getString("signature"))
        assertFalse(json.has("code"))
    }

    @Test
    fun `the picture's letters go into the header only when given`() {
        val picture = challenge("img.salt", 9, picture = "data:image/png;base64,AAAA")
        val json = org.json.JSONObject(String(Base64.getDecoder().decode(Altcha.header(picture, 9, code = "ab12"))))
        assertEquals("ab12", json.getString("code"))
    }

    @Test
    fun `a challenge is read with its picture when it has one`() {
        val c = Altcha.parse(
            """{"algorithm":"SHA-256","challenge":"ab","maxnumber":100000,"salt":"img.s","signature":"g",
                "codeChallenge":{"image":"data:image/png;base64,AAAA","length":5}}""",
        )
        assertEquals("data:image/png;base64,AAAA", c.image)
        assertEquals(5, c.imageLength)
        assertEquals(100_000L, c.maxNumber)
        assertNull(Altcha.parse("""{"algorithm":"SHA-256","challenge":"ab","salt":"s","signature":"g"}""").image)
    }

    // ---- Redirects and answers -------------------------------------------------------------------------

    @Test
    fun `the code comes from the redirect when the state is the one sent`() {
        assertEquals("abc", AuthorizeAnswer.code(307, "app.getmirza.qalam:/oauth?code=abc&state=s1", "s1"))
    }

    @Test
    fun `a redirect with another state is refused`() {
        val e = assertThrows(SignInException::class.java) { AuthorizeAnswer.code(307, "app.getmirza.qalam:/oauth?code=abc&state=other", "s1") }
        assertEquals("state_mismatch", e.errorCode)
    }

    @Test
    fun `a redirect elsewhere, an error, or no redirect is refused`() {
        assertThrows(SignInException::class.java) { AuthorizeAnswer.code(307, "https://evil.example/?code=abc&state=s1", "s1") }
        assertThrows(SignInException::class.java) { AuthorizeAnswer.code(307, "app.getmirza.qalam:/oauth?error=access_denied&state=s1", "s1") }
        assertThrows(SignInException::class.java) { AuthorizeAnswer.code(200, "app.getmirza.qalam:/oauth?code=abc&state=s1", "s1") }
        assertThrows(SignInException::class.java) { AuthorizeAnswer.code(307, null, "s1") }
    }

    @Test
    fun `the query of the redirect is decoded`() {
        assertEquals("a/b c", AuthorizeAnswer.queryParams("app.getmirza.qalam:/oauth?x=a%2Fb+c")["x"]?.replace('+', ' '))
    }

    @Test
    fun `a completed login gives the session tokens`() {
        val answer = parseLogin("""{"status":"completed","tokens":{"access":"a1","refresh":"r1"},"sub":"u"}""")
        assertEquals("a1", (answer as LoginAnswer.Session).tokens.access)
        assertEquals("r1", answer.tokens.refresh)
    }

    @Test
    fun `a login that asks for another step names it`() {
        val answer = parseLogin("""{"status":"mfa_required","next_step":"totp"}""")
        assertEquals("mfa_required", (answer as LoginAnswer.OtherStep).status)
    }

    @Test
    fun `a login answer with no tokens and no step is an error`() {
        assertThrows(SignInException::class.java) { parseLogin("""{"status":"completed"}""") }
    }

    // ---- Telegram --------------------------------------------------------------------------------------

    @Test
    fun `Telegram's answers are read whichever shape they come in`() {
        assertEquals("tg://a", TelegramSignIn.parseUrl("""{"url":"tg://a"}"""))
        assertEquals("tg://b", TelegramSignIn.parseUrl("""{"result":{"url":"tg://b"}}"""))
        assertNull(TelegramSignIn.parseUrl("""{"ok":false}"""))
        assertEquals("idt", TelegramSignIn.parseIdToken("""{"id_token":"idt"}"""))
        assertEquals("idr", TelegramSignIn.parseIdToken("""{"result":"idr"}"""))
        assertNull(TelegramSignIn.parseIdToken("oops"))
    }

    @Test
    fun `Telegram's web sign-in is built from the same client and the app link`() {
        val url = TelegramSignIn.webUrl("app7753546636-login.tg.dev", "chal", "st")
        assertTrue(url.startsWith("https://oauth.telegram.org/auth?"))
        assertTrue(url.contains("client_id=7753546636"))
        assertTrue(url.contains("redirect_uri=https%3A%2F%2Fapp7753546636-login.tg.dev%2Ftglogin"))
        assertTrue(url.contains("code_challenge_method=S256"))
    }

    @Test
    fun `the Telegram return is the app link of this build`() {
        assertEquals("https://h.example/tglogin", TelegramSignIn.redirectUri("h.example"))
    }
}
