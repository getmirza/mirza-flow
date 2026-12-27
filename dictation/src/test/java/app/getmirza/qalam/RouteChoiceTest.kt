package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

class RouteChoiceTest {
    private val main = "https://getmirza.ir/api/ai/v1"

    @Test
    fun `the relay is used only when chosen and not just failed`() {
        assertEquals("https://ir.getmirza.ir/api/ai/v1", RouteChoice.base(main, true, IRAN_RETRY_MS))
        assertEquals(main, RouteChoice.base(main, false, IRAN_RETRY_MS))
        assertEquals(main, RouteChoice.base(main, true, IRAN_RETRY_MS - 1))
        assertEquals("http://10.0.2.2/api", RouteChoice.base("http://10.0.2.2/api", true, IRAN_RETRY_MS))
    }
}
