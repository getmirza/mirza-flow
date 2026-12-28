package app.getmirza.qalam

import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Telegram sign-in as Telegram's own Android SDK does it (MIT, github.com/TelegramMessenger/telegram-login-android),
 * reimplemented here so no extra library is needed: PKCE, the Telegram app opens for the yes, and the answer comes back
 * as an App Link to this app. The app then trades the code for an ID token and signs in with it.
 *
 * [host] is the App Link host Telegram returns to (`AppIdentity.telegramLoginHost`); it is set per build, once the
 * apps are registered with Telegram. The bot's id is [CLIENT_ID].
 */
object TelegramSignIn {
    const val CLIENT_ID = "7753546636"
    private const val BASE = "https://oauth.telegram.org"
    // The phone number too, with the person's yes on Telegram's screen (owner, 16 Dec).
    private const val SCOPE = "openid profile phone"
    const val RETURN_PATH = "/tglogin"

    fun redirectUri(host: String) = "https://$host$RETURN_PATH"

    /**
     * Android sends https://[host] links to this app, not to the browser: the App Link is verified, or the person
     * chose this app for it. Android 11 and older ask which app opens it, and this app is in the list.
     */
    fun linkOpensHere(context: android.content.Context, host: String): Boolean {
        if (android.os.Build.VERSION.SDK_INT < 31) return true
        return runCatching {
            val manager = context.getSystemService(android.content.pm.verify.domain.DomainVerificationManager::class.java)
            val user = manager.getDomainVerificationUserState(context.packageName) ?: return@runCatching true
            // «Open supported links» switched off sends every link to the browser, verified or not (review, 16 Dec).
            if (!user.isLinkHandlingAllowed) return@runCatching false
            val state = user.hostToStateMap[host]
            state == android.content.pm.verify.domain.DomainVerificationUserState.DOMAIN_STATE_VERIFIED ||
                state == android.content.pm.verify.domain.DomainVerificationUserState.DOMAIN_STATE_SELECTED
        }.getOrDefault(true)
    }

    /** The address the Telegram app opens for the yes, or null when Telegram does not answer. Blocking. */
    fun appUrl(http: OkHttpClient, host: String, challenge: String, state: String): String? {
        val url = "$BASE/crossapp".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", CLIENT_ID)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("scope", SCOPE)
            .addQueryParameter("redirect_uri", redirectUri(host))
            .addQueryParameter("android_sdk", "1")
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .build()
        val req = Request.Builder().url(url).header("Accept", "application/json").header("User-Agent", AuthManager.USER_AGENT).get().build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) return null
            return parseUrl(res.body?.string().orEmpty())
        }
    }

    /** Telegram's web sign-in page, for a phone without the Telegram app. */
    fun webUrl(host: String, challenge: String, state: String): String =
        "$BASE/auth".toHttpUrl().newBuilder()
            .addQueryParameter("client_id", CLIENT_ID)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("scope", SCOPE)
            .addQueryParameter("redirect_uri", redirectUri(host))
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .build().toString()

    /** The ID token for the code of the App Link. Blocking. */
    fun idToken(http: OkHttpClient, host: String, code: String, verifier: String): String {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", CLIENT_ID)
            .add("code", code)
            .add("redirect_uri", redirectUri(host))
            .add("code_verifier", verifier)
            .build()
        val req = Request.Builder().url("$BASE/token").header("Accept", "application/json").header("User-Agent", AuthManager.USER_AGENT).post(form).build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw SignInException("telegram_token_failed", tr("ورود با تلگرام انجام نشد؛ دوباره امتحان کنید.", "Sign-in with Telegram failed; try again."))
            return parseIdToken(raw) ?: throw SignInException("telegram_token_failed", tr("ورود با تلگرام انجام نشد؛ دوباره امتحان کنید.", "Sign-in with Telegram failed; try again."))
        }
    }

    /** `url`, or `result.url`: the address the Telegram app opens. Pure, for tests. */
    fun parseUrl(body: String): String? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        return json.optString("url").takeIf { it.isNotEmpty() }
            ?: json.optJSONObject("result")?.optString("url")?.takeIf { it.isNotEmpty() }
    }

    /** `id_token`, or `result`: the token from Telegram's token answer. Pure, for tests. */
    fun parseIdToken(body: String): String? {
        val json = runCatching { JSONObject(body) }.getOrNull() ?: return null
        return json.optString("id_token").takeIf { it.isNotEmpty() }
            ?: json.optString("result").takeIf { it.isNotEmpty() }
    }
}
