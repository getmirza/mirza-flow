package app.getmirza.qalam

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.widget.ScrollView
import androidx.browser.customtabs.CustomTabsIntent

/**
 * Signing in to the Mirza account. The usual way is inside the app ([SignInPanel]): Google, Telegram, or the phone number
 * with the SMS code. Those end in the same OIDC client tokens as always ([NativeSignIn.finish]).
 *
 * The browser sign-in (USSO's page, OAuth 2.0 with PKCE, back through this app's own link) stays for the cases the app
 * does not do yet: a second check, and Telegram while this build has no Telegram link ([AppIdentity.telegramLoginHost]).
 */
object SignIn {
    /**
     * What the full app does once an account is signed in, wherever that happened (its text and library catch-up). Set once
     * by the full app at its start; the keyboard app has none of it.
     */
    var signedInTasks: (Context) -> Unit = {}

    /**
     * Opens the sign-in card. [onSignedIn] runs when the account is signed in (not when the person closes the card); by default
     * it runs [signedInTasks]. [onClosed] runs when the person closes the card without signing in or going on in another app.
     */
    fun start(activity: Activity, api: MirzaApi, onClosed: () -> Unit = {}, onSignedIn: () -> Unit = { signedInTasks(activity) }) {
        if (activity.isFinishing) return
        lateinit var dialog: Dialog
        var goesOn = false
        val panel = SignInPanel(
            activity, Prefs(activity), api,
            onSignedIn = { goesOn = true; dialog.dismiss(); onSignedIn() },
            onLeave = { goesOn = true; dialog.dismiss() },
        )
        dialog = MirzaDialog.show(
            activity, tr("ورود به حساب میرزا", "Sign in to Mirza"), null,
            listOf(DialogButton(tr("بستن", "Close"))),
            content = ScrollView(activity).apply { addView(panel.view) },
        )
        dialog.setOnDismissListener { panel.destroy(); if (!goesOn) onClosed() }
    }

    /** The browser sign-in: Chrome first, so a person already signed in to Mirza there stays signed in; then any browser. */
    fun startBrowser(activity: Activity, api: MirzaApi, provider: String? = null) {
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

    /** The message to show for a failed sign-in: the sign-in's own text, or the plain text for the error. */
    fun messageOf(e: Throwable): String = (e as? SignInException)?.message ?: UserErrors.text(e, tr("ورود انجام نشد", "Sign-in failed"))

    /** True when [uri] is the browser sign-in page coming back to the app. */
    fun isCallback(uri: Uri?) = uri?.scheme == AppIdentity.appId

    /** True when [uri] is Telegram's answer coming back to this build (its App Link). */
    fun isTelegramReturn(uri: Uri?): Boolean {
        val host = AppIdentity.telegramLoginHost
        return host.isNotEmpty() && uri?.scheme == "https" && uri.host == host && uri.path == TelegramSignIn.RETURN_PATH
    }

    /**
     * Turns the browser sign-in's code into tokens, off the main thread. [done] gets null on success,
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

    /**
     * Telegram's answer fits the sign-in under way. The Telegram app's way back carries no state (Telegram's own SDK
     * sends none; owner, 16 Dec 2026: every return said «ورود منقضی شد»), so a missing state is taken when a sign-in is
     * under way: a Telegram one, started at most [TELEGRAM_WINDOW_MS] ago ([startedAt], [now]), whose PKCE verifier binds
     * the code to this phone (a code from another sign-in fails at Telegram's token step). A state that is there must
     * be ours.
     */
    fun telegramReturnFits(expected: String, verifier: String, returned: String?, startedAt: Long, now: Long): Boolean {
        if (verifier.isEmpty()) return false
        if (returned != null) return expected.isNotEmpty() && returned == expected
        return startedAt > 0 && now - startedAt in 0..TELEGRAM_WINDOW_MS
    }

    const val TELEGRAM_WINDOW_MS = 10 * 60_000L

    /**
     * Telegram's answer: the code becomes an ID token, the ID token becomes the session, and the session becomes the
     * app's tokens. The state and the PKCE verifier come from [Prefs], so this works after the app was closed in between.
     * [done] gets null on success, or the message to show.
     */
    fun finishTelegram(uri: Uri, prefs: Prefs, api: MirzaApi, run: (Runnable) -> Unit, done: (String?) -> Unit) {
        val error = uri.getQueryParameter("error")
        if (error != null) return done(uri.getQueryParameter("error_description") ?: tr("ورود با تلگرام انجام نشد", "Sign-in with Telegram failed"))
        val expected = prefs.oauthState
        val verifier = prefs.oauthCodeVerifier
        // One-shot, as the browser sign-in.
        val startedAt = prefs.telegramSignInAt
        prefs.telegramSignInAt = 0L
        prefs.oauthState = ""
        prefs.oauthCodeVerifier = ""
        val code = uri.getQueryParameter("code")
        if (!telegramReturnFits(expected, verifier, uri.getQueryParameter("state"), startedAt, System.currentTimeMillis())) {
            Monitoring.event("sign_in_telegram_unmatched", mapOf("pending" to verifier.isNotEmpty(), "state_back" to (uri.getQueryParameter("state") != null)))
            return done(tr("ورود منقضی شد؛ دوباره امتحان کنید", "Sign-in expired; try again"))
        }
        if (code.isNullOrEmpty()) return done(tr("کد ورود نرسید؛ دوباره امتحان کنید", "No sign-in code arrived; try again"))
        run(Runnable {
            val result = runCatching {
                val idToken = api.nativeSignIn.telegramIdToken(AppIdentity.telegramLoginHost, code, verifier)
                api.nativeSignIn.finish(api.nativeSignIn.loginWithTelegram(idToken), api.auth)
                api.ping()
            }
            if (result.isSuccess) Monitoring.event("sign_in")
            done(result.exceptionOrNull()?.let { messageOf(it) })
        })
    }
}
