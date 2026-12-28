package app.getmirza.qalam

import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialUnknownException
import androidx.credentials.exceptions.NoCredentialException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleSignInMessageTest {
    /** The exact answer of a Snowa smart TV (GlitchTip MIRZA-QALAM-1K): adding an account cannot help there. */
    private val apiMissing = "During get sign-in intent, failure response from one tap: 17: API: Auth.Api.Identity.SignIn.API " +
        "is not available on this device. Connection failed with: ConnectionResult{statusCode=API_UNAVAILABLE, resolution=null, " +
        "message=null, clientMethodKey=null}"

    private val addAccount = tr("یک حساب گوگل به گوشی اضافه کنید", "Add one to the phone")

    @Test fun deviceWithoutGoogleSignInPointsToAnotherWay() {
        val message = GoogleSignIn.messageFor(NoCredentialException(apiMissing)).orEmpty()
        assertFalse(message, message.contains(addAccount))
        assertTrue(message, message.contains(tr("شماره موبایل", "mobile number")))
    }

    @Test fun noAccountStillAsksToAddOne() {
        val message = GoogleSignIn.messageFor(NoCredentialException("No credentials available")).orEmpty()
        assertTrue(message, message.contains(addAccount))
    }

    /** GlitchTip holds faults: this device cannot sign in with Google, and a wrong setup of ours still can be seen. */
    @Test fun onlyTheDeviceWithoutGoogleSignInIsNotAFault() {
        assertTrue(GoogleSignIn.lacksGoogleSignIn(NoCredentialException(apiMissing)))
        assertFalse(GoogleSignIn.lacksGoogleSignIn(NoCredentialException("No credentials available")))
        assertFalse(GoogleSignIn.lacksGoogleSignIn(NoCredentialException("[28444] Developer console is not set up correctly.")))
        assertFalse(GoogleSignIn.lacksGoogleSignIn(GetCredentialUnknownException(apiMissing)))
    }

    @Test fun theUsageEventCountsThatDeviceApartFromNoAccount() {
        val type = "android.credentials.GetCredentialException.TYPE_NO_CREDENTIAL"
        assertEquals("TYPE_NO_CREDENTIAL API_UNAVAILABLE", GoogleSignIn.reason(type, apiMissing))
        assertEquals("TYPE_NO_CREDENTIAL", GoogleSignIn.reason(type, "No credentials available"))
    }

    @Test fun closingTheChooserSaysNothing() = assertNull(GoogleSignIn.messageFor(GetCredentialCancellationException()))

    @Test fun otherFailuresAskToTryAgain() = assertEquals(
        tr("ورود با گوگل انجام نشد؛ دوباره امتحان کنید.", "Sign-in with Google failed; try again."),
        GoogleSignIn.messageFor(GetCredentialUnknownException("[28444] Developer console is not set up correctly.")),
    )
}
