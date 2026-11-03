package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The two apps must never catch each other's sign-in: each comes back through its own link. */
class AppIdentityTest {
    @After
    fun back() {
        AppIdentity.appId = "app.getmirza.qalam"
    }

    @Test
    fun `the full app keeps the sign-in link it always had`() {
        assertEquals("app.getmirza.qalam:/oauth", AuthManager.REDIRECT_URI)
    }

    @Test
    fun `the keyboard app comes back through its own link`() {
        AppIdentity.appId = "app.getmirza.keyboard"
        assertEquals("app.getmirza.keyboard:/oauth", AuthManager.REDIRECT_URI)
    }
}
