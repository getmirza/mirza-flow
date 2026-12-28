package app.getmirza.qalam

import android.app.Activity
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.credentials.CredentialManager
import androidx.credentials.CredentialManagerCallback
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/**
 * Google sign-in inside the app: Google's account chooser opens as a sheet of the app (Credential Manager), and the app
 * gets an ID token for the sign-in server. Needs Google Play services; without them the Google button is not shown.
 */
object GoogleSignIn {
    /** The web client id of Mirza's Google project: the ID tokens are made for it, and the sign-in server checks them. */
    const val SERVER_CLIENT_ID = "434085740191-6db6fskt9l915sd3t6ebb60n8fcrvarn.apps.googleusercontent.com"

    fun available(context: Context): Boolean =
        GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    /**
     * Shows the chooser. [onToken] gets the ID token. [onFailure] gets the message to show, or null when the person
     * closed the chooser (nothing to say).
     */
    fun signIn(activity: Activity, onToken: (String) -> Unit, onFailure: (String?) -> Unit) {
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(SERVER_CLIENT_ID).build())
            .build()
        CredentialManager.create(activity).getCredentialAsync(
            activity,
            request,
            null,
            ContextCompat.getMainExecutor(activity),
            object : CredentialManagerCallback<GetCredentialResponse, GetCredentialException> {
                override fun onResult(result: GetCredentialResponse) {
                    val credential = result.credential
                    val token = if (credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                        runCatching { GoogleIdTokenCredential.createFrom(credential.data).idToken }.getOrNull()
                    } else {
                        null
                    }
                    if (token.isNullOrEmpty()) onFailure(failed()) else onToken(token)
                }

                override fun onError(e: GetCredentialException) {
                    if (e !is GetCredentialCancellationException) {
                        // Google's own reason (e.g. "[28444] Developer console is not set up correctly"): no user content.
                        val why = reason(e.type, e.errorMessage?.toString())
                        Monitoring.event("sign_in_step", mapOf("provider" to "google", "step" to "chooser", "ok" to false, "error_code" to why))
                        // A device without Google's sign-in is not a fault of ours: the step above counts it.
                        if (!lacksGoogleSignIn(e)) Report.problem("sign_in_google", "${e.type}: ${e.errorMessage}", e, mapOf("provider" to "google", "app" to AppIdentity.appId))
                    }
                    onFailure(messageFor(e))
                }
            },
        )
    }

    /**
     * A short code for Google's refusal: the last part of the exception type, plus Google's number when the message
     * has one. "android.credentials.GetCredentialException.TYPE_UNKNOWN" + "[28444] Developer console…" → "TYPE_UNKNOWN 28444".
     */
    fun reason(type: String, message: String?): String {
        val kind = type.substringAfterLast('.').ifBlank { "unknown" }
        // Counted apart from «no account on the phone», which has the same type.
        if (message?.contains("API_UNAVAILABLE") == true) return "$kind API_UNAVAILABLE"
        val code = message?.let { Regex("""\b(\d{4,6})\b""").find(it)?.groupValues?.get(1) }
        return if (code == null) kind else "$kind $code"
    }

    /** What the person reads after [e]; null when they closed the chooser themselves (nothing to say). */
    internal fun messageFor(e: GetCredentialException): String? = when (e) {
        is GetCredentialCancellationException -> null
        // Some devices (a smart TV, GlitchTip MIRZA-QALAM-1K) have Play services but not Google's sign-in. Google answers
        // "no credential" there too, and adding an account would not help: point to the ways that work.
        is NoCredentialException -> if (lacksGoogleSignIn(e)) {
            tr("ورود با گوگل روی این دستگاه کار نمی‌کند. با شماره موبایل یا تلگرام وارد شوید.", "Sign-in with Google doesn't work on this device. Use your mobile number or Telegram.")
        } else {
            tr("روی این گوشی حساب گوگل پیدا نشد. یک حساب گوگل به گوشی اضافه کنید.", "No Google account was found on this phone. Add one to the phone.")
        }
        else -> failed()
    }

    /** Play services without Google's sign-in: the device cannot do it, whatever the person or we do. */
    internal fun lacksGoogleSignIn(e: GetCredentialException) =
        e is NoCredentialException && e.errorMessage?.contains("API_UNAVAILABLE") == true

    private fun failed() = tr("ورود با گوگل انجام نشد؛ دوباره امتحان کنید.", "Sign-in with Google failed; try again.")
}
