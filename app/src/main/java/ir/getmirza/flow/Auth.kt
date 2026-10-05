package ir.getmirza.flow

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Base64

/** USSO access/refresh pair taken from the getmirza.ir sign-in session. */
data class UssoTokens(val access: String, val refresh: String)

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

/** Reads `{"tokens": {"access": …, "refresh": …}}` from `POST /auth/refresh`. */
fun parseRefreshTokens(raw: String): UssoTokens? = try {
    val tokens = JSONObject(raw).optJSONObject("tokens")
    val access = tokens?.optString("access").orEmpty()
    val refresh = tokens?.optString("refresh").orEmpty()
    if (access.isEmpty()) null else UssoTokens(access, refresh)
} catch (_: Exception) {
    null
}

/** Value of a cookie in a `CookieManager.getCookie` string (`a=1; b=2`). */
fun cookieValue(cookies: String?, name: String): String? =
    cookies?.split(';')
        ?.map { it.trim() }
        ?.firstOrNull { it.startsWith("$name=") }
        ?.substringAfter('=')
        ?.trim('"')
        ?.takeIf { it.isNotEmpty() }

/**
 * Keeps a valid USSO access token for the signed-in user.
 *
 * Tokens come from the web sign-in (LoginActivity). The access token lives
 * ~10 minutes; it is renewed with the 30-day refresh token. A non-browser
 * User-Agent makes USSO return the new tokens in the JSON body instead of cookies.
 */
class AuthManager(private val prefs: Prefs, private val http: OkHttpClient) {
    val isSignedIn: Boolean get() = prefs.refreshToken.isNotEmpty()

    fun save(tokens: UssoTokens) {
        prefs.accessToken = tokens.access
        if (tokens.refresh.isNotEmpty()) prefs.refreshToken = tokens.refresh
    }

    fun signOut() {
        prefs.accessToken = ""
        prefs.refreshToken = ""
    }

    /** Blocking. Returns a token valid for at least a minute, or throws ApiException(401). */
    @Synchronized
    fun accessToken(nowSeconds: Long = System.currentTimeMillis() / 1000): String {
        val current = prefs.accessToken
        val exp = jwtExpiry(current)
        if (current.isNotEmpty() && exp != null && exp - nowSeconds > 60) return current
        return refresh()
    }

    private fun refresh(): String {
        val refreshToken = prefs.refreshToken
        if (refreshToken.isEmpty()) throw ApiException(401, "not signed in")
        val req = Request.Builder()
            .url("$USSO_BASE/auth/refresh")
            .header("User-Agent", USER_AGENT)
            .post(JSONObject().put("refresh_token", refreshToken).toString().toRequestBody(JSON))
            .build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (res.code == 401 || res.code == 403) {
                signOut()
                throw ApiException(401, "session expired")
            }
            if (!res.isSuccessful) throw ApiException(res.code, "refresh failed (${res.code})")
            val tokens = parseRefreshTokens(raw) ?: throw ApiException(502, "refresh response had no token")
            save(tokens)
            return tokens.access
        }
    }

    companion object {
        const val USSO_BASE = "https://sso.getmirza.ir/api/sso/v1"
        const val USER_AGENT = "MirzaFlow/0.1 (Android)"
        private val JSON = "application/json".toMediaType()
    }
}
