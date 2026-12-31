package app.getmirza.qalam

import android.net.Uri
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** USSO access/refresh pair taken from OAuth token endpoint or sign-in session. */
data class UssoTokens(val access: String, val refresh: String)

/** PKCE utilities for RFC 7636 OAuth 2.0 public client flow. */
object Pkce {
    private val secureRandom = SecureRandom()

    /** 32 random bytes, URL-safe base64 without padding (43 chars). */
    fun generateVerifier(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    /** SHA-256 hash of verifier, URL-safe base64 without padding. */
    fun generateChallenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(verifier.toByteArray(StandardCharsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash)
    }

    /** 24 random bytes, URL-safe base64 (at least 16 chars required by USSO). */
    fun generateState(): String {
        val bytes = ByteArray(24)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}

/** `exp` claim (epoch seconds) of a JWT, or null if it cannot be read. */
fun jwtExpiry(token: String): Long? {
    val part = token.split('.').getOrNull(1) ?: return null
    return try {
        val json = String(Base64.getUrlDecoder().decode(part.padEnd((part.length + 3) / 4 * 4, '=')))
        JSONObject(json).optLong("exp").takeIf { it > 0 }
    } catch (_: Exception) {
        null
    }
}

/** Decodes payload of a JWT. */
fun jwtPayload(token: String): JSONObject? {
    val part = token.split('.').getOrNull(1) ?: return null
    return try {
        val json = String(Base64.getUrlDecoder().decode(part.padEnd((part.length + 3) / 4 * 4, '=')))
        JSONObject(json)
    } catch (_: Exception) {
        null
    }
}

/** Extracts user label (name, phone, email, or sub) from a JWT access token. */
fun extractUserDisplayName(token: String): String? {
    val json = jwtPayload(token) ?: return null
    return json.optString("name").takeIf { it.isNotBlank() }
        ?: json.optString("preferred_username").takeIf { it.isNotBlank() }
        ?: json.optString("phone_number").takeIf { it.isNotBlank() }
        ?: json.optString("email").takeIf { it.isNotBlank() }
}

private val ACCOUNT_ID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

/**
 * The name the account page shows, or null for none. The account id is never shown (owner, 18 Dec 2026: an id
 * under «وارد شده‌اید» confuses people); earlier builds saved it as the name when the token had no other claim.
 */
fun shownAccountName(saved: String): String? = saved.trim().takeIf { it.isNotEmpty() && !ACCOUNT_ID.matches(it) }

/** Parses tokens from OAuth standard response or legacy response. */
fun parseOAuthTokens(raw: String): UssoTokens? = try {
    val root = JSONObject(raw)
    val directAccess = root.optString("access_token").ifEmpty { null }
    val directRefresh = root.optString("refresh_token").ifEmpty { null }
    if (directAccess != null) {
        UssoTokens(directAccess, directRefresh.orEmpty())
    } else {
        val tokens = root.optJSONObject("tokens")
        val access = tokens?.optString("access").orEmpty()
        val refresh = tokens?.optString("refresh").orEmpty()
        if (access.isEmpty()) null else UssoTokens(access, refresh)
    }
} catch (_: Exception) {
    null
}

/** Backward-compatible helper for legacy test suites. */
fun parseRefreshTokens(raw: String): UssoTokens? = parseOAuthTokens(raw)

/** Value of a cookie in a `CookieManager.getCookie` string (`a=1; b=2`). */
fun cookieValue(cookies: String?, name: String): String? =
    cookies?.split(';')
        ?.map { it.trim() }
        ?.firstOrNull { it.startsWith("$name=") }
        ?.substringAfter('=')
        ?.trim('"')
        ?.takeIf { it.isNotEmpty() }

/**
 * Manages USSO authentication for Mirza Qalam using OAuth 2.0 PKCE.
 *
 * Implements RFC 7636 Authorization Code with PKCE (S256).
 * Access tokens are signed JWTs valid for ~1 hour. Refresh tokens allow
 * seamless offline renewal without re-prompting the user.
 */
class AuthManager(
    private val prefs: Prefs,
    private val http: OkHttpClient,
    private val dpop: Dpop = Dpop(AndroidDpopKeys(prefs), prefs),
) {
    val isSignedIn: Boolean get() = prefs.refreshToken.isNotEmpty() || prefs.accessToken.isNotEmpty()

    /** [clientId] is given by a new sign-in only; a renewal keeps the one the session already has. */
    fun save(tokens: UssoTokens, clientId: String = "") {
        prefs.saveSession(tokens.access, tokens.refresh, clientId)
        prefs.sessionEndedNotice = false
        val displayName = extractUserDisplayName(tokens.access)
        if (!displayName.isNullOrBlank()) {
            prefs.userDisplayName = displayName
        }
        // Only the account id, for matching an error report or a usage event to a support message.
        jwtPayload(tokens.access)?.optString("sub")?.takeIf { it.isNotBlank() }?.let {
            prefs.userId = it
            Monitoring.setUser(it)
        }
    }

    /** The sign-in server refused the renewal: sign out, and remember to say why (see [SessionNotice]). */
    private fun endedByServer() {
        signOut()
        prefs.sessionEndedNotice = true
    }

    fun signOut() {
        QualityHub.signedOut()
        // The proof key goes with the session ([Dpop]): the next sign-in is bound to a new one. Not while a sign-in's
        // proof is at the server: that session is about to be bound to this key. [SESSION] is never held over the
        // network, so signing out (on the main thread) never waits for a request.
        synchronized(SESSION) {
            prefs.clearSession()
            if (exchanging == 0) dpop.forget()
        }
        prefs.userDisplayName = ""
        prefs.userId = ""
        prefs.subscriptionCache = ""
        prefs.developer = false
        prefs.alphaUpdates = false
        prefs.spellMarks = false
        prefs.devLinks = ""
        KeptReports.of(prefs).clear()
        prefs.subscriptionEnded = ""
        Monitoring.setUser(null)
        // A sign-in under way (the person is in Telegram or the browser) is kept: a renewal refused meanwhile signed out
        // and wiped it, and Telegram's answer then said «ورود منقضی شد» (owner, 16 Dec 2026). Its return clears it, once.
    }

    /**
     * Builds the RFC 8252 authorization URI for opening in Custom Tabs or browser.
     */
    fun createAuthorizationUri(provider: String? = null): Uri {
        val verifier = Pkce.generateVerifier()
        val challenge = Pkce.generateChallenge(verifier)
        val state = Pkce.generateState()

        prefs.oauthCodeVerifier = verifier
        prefs.oauthState = state

        val builder = Uri.parse(AUTHORIZE_URL).buildUpon()
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("client_id", CLIENT_ID)
            .appendQueryParameter("redirect_uri", REDIRECT_URI)
            .appendQueryParameter("scope", SCOPES)
            .appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("state", state)

        if (!provider.isNullOrEmpty()) {
            builder.appendQueryParameter("provider", provider)
        }

        return builder.build()
    }

    /**
     * Exchanges an authorization code and PKCE verifier for OAuth JWT tokens.
     */
    fun exchangeCode(code: String, verifier: String): UssoTokens {
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("client_id", CLIENT_ID)
            .add("code", code)
            .add("redirect_uri", REDIRECT_URI)
            .add("code_verifier", verifier)
            .build()

        synchronized(SESSION) { exchanging++ }
        try {
            val res = postToken(form, "authorization_code")
            if (res.code !in 200..299) {
                throw ApiException(res.code, tr("ورود انجام نشد؛ دوباره امتحان کنید.", "Sign-in failed; try again."))
            }
            val tokens = parseOAuthTokens(res.raw) ?: throw ApiException(502, tr("پاسخ ورود معتبر نبود", "The sign-in response wasn't valid"))
            synchronized(SESSION) { save(tokens, CLIENT_ID) }
            return tokens
        } finally {
            synchronized(SESSION) { exchanging-- }
        }
    }

    private class TokenAnswer(val code: Int, val raw: String)

    /**
     * One request to the token endpoint — the only place that sends one, so every sign-in way and every renewal carries
     * its proof ([Dpop]). A server that refuses the proof itself (it wants its nonce in it, or the phone's clock is
     * off) has not looked at the code or the refresh token yet: the request is sent once more when the answer gave
     * something new to put in the proof, and never a third time. A proof still refused is network-like trouble
     * (IOException), never a sign-out: the session was not refused.
     */
    private fun postToken(form: FormBody, grant: String): TokenAnswer {
        var retried = false
        while (true) {
            val req = Request.Builder()
                .url(TOKEN_URL)
                .header("User-Agent", USER_AGENT)
                .header("DPoP", dpop.proof("POST", TOKEN_URL))
                .post(form)
                .build()

            var error = ""
            var changed: String? = null
            val answer = http.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) error = runCatching { JSONObject(raw).optString("error") }.getOrDefault("")
                changed = dpop.heard(res.headers.getDate("Date"), res.header("DPoP-Nonce"))
                TokenAnswer(res.code, raw)
            }
            if (error != "use_dpop_nonce" && error != "invalid_dpop_proof") return answer
            if (retried || changed == null) {
                dpop.event("auth_dpop_proof_refused", mapOf("why" to error, "grant" to grant))
                throw java.io.IOException("the sign-in server refused the proof ($error)")
            }
            retried = true
            dpop.event("auth_dpop_retry", mapOf("why" to changed, "grant" to grant))
        }
    }

    /**
     * Blocking. Returns an access token valid for at least a minute, or throws ApiException(401). [onCall] is kept for
     * the callers' signature only: the renewal is not handed to it (see below), so no time limit or cancel can cut it.
     */
    fun accessToken(nowSeconds: Long = System.currentTimeMillis() / 1000, onCall: (okhttp3.Call) -> Unit = {}): String {
        val saved = prefs.accessToken
        if (saved.isNotEmpty() && (jwtExpiry(saved) ?: 0L) - nowSeconds > 60) return saved
        // The renewal runs on its own thread: a caller that is interrupted (the keyboard or a screen closing calls
        // shutdownNow) stops waiting, and the renewal still finishes and saves the new tokens.
        val renewal = RENEWALS.submit(java.util.concurrent.Callable {
            try {
                TokenRefresher(
                    read = { prefs.accessToken to prefs.refreshToken },
                    valid = { token -> jwtExpiry(token)?.let { it - nowSeconds > 60 } == true },
                    // The renewal is never handed to [onCall] (owner, 22 Dec 2026: «لاگین بود، نباید لاگ‌اوت می‌شد»): the
                    // sign-in server uses each refresh token once, so a renewal cut off after the server answered loses
                    // the new tokens, the next one is refused and the person is signed out.
                    exchange = ::exchange,
                    save = ::save,
                    signOut = ::endedByServer,
                ).accessToken()
            } catch (e: java.io.IOException) {
                // Counted so a lost renewal is visible before the sign-out that may follow it. No token, no address.
                runCatching { Monitoring.event("auth_renewal_failed", mapOf("why" to e.javaClass.simpleName)) }
                throw e
            }
        })
        return try {
            renewal.get()
        } catch (e: java.util.concurrent.ExecutionException) {
            throw e.cause ?: e
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw java.io.InterruptedIOException("the caller was closed; the renewal goes on")
        }
    }

    /** One renewal at the sign-in server. Network trouble throws (never a sign-out); a refused token is [TokenRefresher.Exchange.Rejected]. */
    private fun exchange(refreshToken: String): TokenRefresher.Exchange {
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("client_id", prefs.sessionClientId.ifEmpty { LEGACY_CLIENT_ID })
            .add("refresh_token", refreshToken)
            .build()

        val res = postToken(form, "refresh_token")
        if (res.code == 400 || res.code == 401 || res.code == 403) return TokenRefresher.Exchange.Rejected
        if (res.code !in 200..299) throw ApiException(res.code, "")
        // A server that binds the token sends no new one: [Prefs.saveSession] then keeps the one the phone has.
        val tokens = parseOAuthTokens(res.raw) ?: throw ApiException(502, tr("پاسخ تمدید معتبر نبود", "The renewal response wasn't valid"))
        return TokenRefresher.Exchange.Ok(tokens)
    }

    companion object {
        private val RENEWALS = java.util.concurrent.Executors.newCachedThreadPool { r ->
            Thread(r, "mirza-token-renewal").apply { isDaemon = true }
        }
        /** One for the app: guards [exchanging] against a sign-out; held only for moments, never over the network. */
        private val SESSION = Any()
        /** Code exchanges under way: their proof key must outlive a sign-out. */
        private var exchanging = 0
        /** This app's name at the sign-in server: used for a new sign-in and saved with the session. */
        val CLIENT_ID: String get() = AppIdentity.clientId
        /** The name every session had before the keyboard app got its own; a session with no saved name renews with it. */
        const val LEGACY_CLIENT_ID = "mirza-flow"
        /** Where the sign-in page comes back to: this app's own link, so the full app and the keyboard app never catch each other's sign-in. */
        val REDIRECT_URI: String get() = "${AppIdentity.appId}:/oauth"
        const val USSO_BASE = "https://sso.getmirza.ir/api/sso/v1"
        const val AUTHORIZE_URL = "$USSO_BASE/oauth/authorize"
        const val TOKEN_URL = "$USSO_BASE/oauth/token"
        const val SCOPES = "openid profile read write"
        /** Names this app and its version, so the sign-in server's log tells the two apps apart. No browser words. */
        val USER_AGENT: String get() = "MirzaFlow/0.1 (Android; ${AppIdentity.appId} ${AppIdentity.versionName})"
    }
}
