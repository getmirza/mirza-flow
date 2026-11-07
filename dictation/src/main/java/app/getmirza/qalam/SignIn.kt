package app.getmirza.qalam

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent

/**
 * Signing in to the Mirza account (USSO, OAuth 2.0 with PKCE). [start] opens the sign-in page in a browser tab;
 * the page comes back to the app through this app's own link (`app.getmirza.qalam:` for the full app), which [finish] turns into tokens.
 */
object SignIn {
    /** Chrome first, so a user already signed in to Mirza in Chrome stays signed in; then any browser. */
    fun start(activity: Activity, api: MirzaApi, provider: String? = null) {
        Monitoring.event("sign_in_start", mapOf("provider" to (provider ?: "mirza")))
        val uri = api.auth.createAuthorizationUri(provider)
        val tabs = CustomTabsIntent.Builder().setShowTitle(true).build()
        for (pkg in listOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary")) {
            try {
                activity.packageManager.getPackageInfo(pkg, 0)
                tabs.intent.setPackage(pkg)
                tabs.launchUrl(activity, uri)
                return
            } catch (_: PackageManager.NameNotFoundException) {
                // not this one
            } catch (_: Exception) {
                break
            }
        }
        tabs.intent.setPackage(null)
        runCatching { tabs.launchUrl(activity, uri) }.onFailure { activity.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }

    /** True when [uri] is the sign-in page coming back to the app. */
    fun isCallback(uri: Uri?) = uri?.scheme == AppIdentity.appId

    /**
     * Turns the returned code into tokens, off the main thread. [done] gets null on success,
     * or the message to show.
     */
    fun finish(uri: Uri, prefs: Prefs, api: MirzaApi, run: (Runnable) -> Unit, done: (String?) -> Unit) {
        val error = uri.getQueryParameter("error")
        if (error != null) return done(uri.getQueryParameter("error_description") ?: tr("ورود انجام نشد", "Sign-in failed"))
        val expected = prefs.oauthState
        val verifier = prefs.oauthCodeVerifier
        // One-shot: the pending sign-in is cleared so a callback cannot be replayed.
        prefs.oauthState = ""
        prefs.oauthCodeVerifier = ""
        val code = uri.getQueryParameter("code")
        if (expected.isEmpty() || uri.getQueryParameter("state") != expected) return done(tr("ورود منقضی شد؛ دوباره امتحان کنید", "Sign-in expired; try again"))
        if (code.isNullOrEmpty()) return done(tr("کد ورود نرسید؛ دوباره امتحان کنید", "No sign-in code arrived; try again"))
        run(Runnable {
            val result = runCatching {
                api.auth.exchangeCode(code, verifier)
                api.ping()
            }
            if (result.isSuccess) Monitoring.event("sign_in")
            done(result.exceptionOrNull()?.let { UserErrors.text(it, tr("ورود انجام نشد", "Sign-in failed")) })
        })
    }
}
