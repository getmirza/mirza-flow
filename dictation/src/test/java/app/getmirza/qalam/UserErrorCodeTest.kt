package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Review of alpha62, finding 3: the code put into the report form is only [A-Za-z0-9_], at most 32 characters. */
class UserErrorCodeTest {
    private val allowed = Regex("^[A-Za-z0-9_]{1,32}$")

    @Test
    fun `report codes are plain ascii and short`() {
        for (e in listOf(
            ApiException(403, "x"), ApiException(0, "internal error: سرور «خطا» \$ ;"), ApiException(0, ""),
            java.io.IOException("x"), object : RuntimeException() {}, null,
            ApiException(0, "a".repeat(80)),
        )) {
            val code = UserErrors.code(e)
            assertTrue("«$code»", allowed.matches(code))
        }
        assertEquals("http_403", UserErrors.code(ApiException(403, "x")))
        assertEquals("server_internalerror", UserErrors.code(ApiException(0, "internal error")))
        assertEquals("server_unknown", UserErrors.code(ApiException(0, "")))
        assertTrue(allowed.matches(UserErrors.safeCode("abc-ä\$ 123 " + "z".repeat(50))))
    }
}
