package app.getmirza.qalam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TelegramReturnTest {
    private val now = 1_000_000_000L
    private fun fits(expected: String = "s1", verifier: String = "v1", returned: String? = null, startedAt: Long = now - 5_000) =
        SignIn.telegramReturnFits(expected, verifier, returned, startedAt, now)

    @Test fun `the Telegram app's return without a state is taken while its sign-in is under way`() = assertTrue(fits())

    @Test fun `a return with our state is taken`() = assertTrue(fits(returned = "s1"))

    @Test fun `a return with another state is refused`() = assertFalse(fits(returned = "s2"))

    @Test fun `a return with no sign-in under way is refused`() {
        assertFalse(fits(expected = "", verifier = ""))
        assertFalse(fits(expected = "", verifier = "", returned = "s1"))
    }

    @Test fun `a return without a state and no Telegram sign-in started, or one too old, is refused`() {
        assertFalse(fits(startedAt = 0))
        assertFalse(fits(startedAt = now - SignIn.TELEGRAM_WINDOW_MS - 1))
    }
}
