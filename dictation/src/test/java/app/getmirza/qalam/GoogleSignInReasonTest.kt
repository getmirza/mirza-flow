package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class GoogleSignInReasonTest {
    @Test fun keepsGoogleNumber() = assertEquals(
        "TYPE_UNKNOWN 28444",
        GoogleSignIn.reason("android.credentials.GetCredentialException.TYPE_UNKNOWN", "[28444] Developer console is not set up correctly."),
    )

    @Test fun typeAloneWithoutNumber() = assertEquals(
        "TYPE_NO_CREDENTIAL",
        GoogleSignIn.reason("android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL", "No credentials available"),
    )

    @Test fun emptyTypeAndMessage() = assertEquals("unknown", GoogleSignIn.reason("", null))

    @Test fun userAgentNamesTheAppAndIsNotABrowser() {
        val ua = AuthManager.USER_AGENT
        assert(ua.contains(AppIdentity.appId)) { ua }
        listOf("Mozilla", "Chrome", "Safari").forEach { assertFalse(ua, ua.contains(it)) }
    }
}
