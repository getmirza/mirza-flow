package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** What the user reads when something fails: plain Persian, what happened and what to do; never a code. */
class UserErrorsTest {
    private val digits = Regex("[0-9۰-۹]")
    private val latin = Regex("[A-Za-z]")

    @Test
    fun `no message ever carries a number or English`() {
        val errors = listOf(
            ApiException(400, "Bad Request"), ApiException(401, "unauthorized"), ApiException(402, "x"),
            ApiException(403, "service unavailable"), ApiException(404, "Not Found"), ApiException(408, "t"),
            ApiException(413, "too big"), ApiException(415, "x"), ApiException(422, "Unprocessable"),
            ApiException(429, "slow down"), ApiException(499, "خطای سرور (499)"), ApiException(500, "Internal"),
            ApiException(502, "x"), ApiException(503, "x"), ApiException(504, "x"), ApiException(0, "Audio buffer exceeds limit"),
            UnknownHostException("sso.getmirza.ir"), SocketTimeoutException("timeout"), IOException("stream was reset: PROTOCOL_ERROR"),
            IOException("Connection reset"), RuntimeException("NullPointerException"), null,
        )
        errors.forEach { e ->
            val text = UserErrors.text(e)
            assertFalse("$e -> $text", digits.containsMatchIn(text))
            assertFalse("$e -> $text", latin.containsMatchIn(text))
            assertTrue("$e -> $text", text.isNotBlank())
        }
    }

    @Test
    fun `the store build never sends the user to buy credit outside the store`() {
        AppIdentity.storeBuild = true
        try {
            val text = UserErrors.text(ApiException(402, "x"))
            assertFalse(text, text.contains("بخرید"))
            assertTrue(text, text.contains("آفلاین") || text.contains("بدون اینترنت"))
        } finally {
            AppIdentity.storeBuild = false
        }
    }

    @Test
    fun `each common case says what to do`() {
        assertEquals("از حساب میرزا بیرون آمده‌اید؛ دوباره وارد شوید.", UserErrors.text(ApiException(401, "x")))
        assertEquals("اعتبارتان تمام شده است؛ از حساب میرزا اعتبار بخرید.", UserErrors.text(ApiException(402, "x")))
        assertEquals("اینترنت وصل نیست؛ وقتی وصل شد دوباره امتحان کنید.", UserErrors.text(UnknownHostException("x")))
        assertTrue(UserErrors.text(IOException("stream was reset: PROTOCOL_ERROR")).contains("فیلترشکن"))
        assertEquals("الان نشد؛ چند دقیقه‌ی دیگر دوباره امتحان کنید.", UserErrors.text(ApiException(503, "x")))
    }

    @Test
    fun `a Persian message written for users by the server is kept as it is`() {
        assertEquals("حجم فایل بیش از حد مجاز است.", UserErrors.text(ApiException(400, "حجم فایل بیش از حد مجاز است.")))
        // ...but not one the app built around a code.
        assertFalse(UserErrors.text(ApiException(499, "خطای سرور (499)")).contains("۴۹۹"))
    }

    @Test
    fun `the action goes in front when given`() {
        assertEquals("ارسال صدا نشد. اینترنت وصل نیست؛ وقتی وصل شد دوباره امتحان کنید.", UserErrors.text(UnknownHostException("x"), "ارسال صدا نشد"))
    }

    @Test
    fun `a server message is kept only when it is plain Persian`() {
        assertEquals("فایل خراب است.", UserErrors.serverText("فایل خراب است."))
        assertEquals(null, UserErrors.serverText("Audio buffer exceeds limit"))
        assertEquals(null, UserErrors.serverText("خطا 500"))
        assertEquals(null, UserErrors.serverText(""))
    }
}
