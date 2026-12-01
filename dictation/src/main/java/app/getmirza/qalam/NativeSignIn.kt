package app.getmirza.qalam

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLDecoder
import java.security.MessageDigest

/** A sign-in that failed: [message] is already in the app's language; [errorCode] is the server's code (no personal data). */
class SignInException(val errorCode: String, message: String) : IOException(message)

/** The person must first type the letters of the picture; [image] is a data URI, [length] the number of letters. */
class CaptchaImageNeeded(val image: String, val length: Int) : IOException("captcha image needed")

/** The account needs a step this app does not do yet (for example a second check): the browser sign-in takes over. */
class SignInNeedsBrowser(val step: String) : IOException("sign-in needs the browser: $step")

/** Digits written in Persian or Arabic letters become the usual ones. */
object DigitText {
    fun toAscii(text: String): String = buildString(text.length) {
        for (ch in text) append(
            when (ch) {
                in '۰'..'۹' -> '0' + (ch - '۰')
                in '٠'..'٩' -> '0' + (ch - '٠')
                else -> ch
            },
        )
    }
}

/** The mobile number as the sign-in server wants it (09xxxxxxxxx), however the person typed it. */
object PhoneNumber {
    /** Persian and Arabic digits, +98, 0098, 98, spaces and dashes are accepted. Null when it is not an Iranian mobile. */
    fun normalize(input: String): String? {
        val digits = DigitText.toAscii(input).filter { it in '0'..'9' || it == '+' }
        val local = when {
            digits.startsWith("+98") -> digits.substring(3)
            digits.startsWith("0098") -> digits.substring(4)
            digits.startsWith("98") && digits.length == 12 -> digits.substring(2)
            else -> digits
        }
        val mobile = when {
            local.length == 11 && local.startsWith("09") -> local
            local.length == 10 && local.startsWith("9") -> "0$local"
            else -> return null
        }
        return mobile.takeIf { m -> m.all { it in '0'..'9' } }
    }
}

/** The code in an SMS: the digits after «کد ورود:», else the first run of 4 to 8 digits. */
object OtpText {
    // The text is written in Persian on purpose: the SMS template says «کد ورود:». Listed in scripts/i18n/keep.txt.
    private val afterLabel = Regex("کد ورود\\s*[:：]?\\s*(\\d{4,8})(?!\\d)")
    private val anyRun = Regex("(?<!\\d)(\\d{4,8})(?!\\d)")

    fun extract(sms: String): String? {
        val text = DigitText.toAscii(sms)
        return afterLabel.find(text)?.groupValues?.get(1) ?: anyRun.find(text)?.groupValues?.get(1)
    }
}

/**
 * Google's SMS Retriever app hash (its AppSignatureHelper): the first 11 characters of the base64 of the first 9 bytes of
 * sha256("<package> <certificate as lowercase hex>"). The server puts it at the end of the SMS when it is listed for the app.
 */
object AppHash {
    fun of(packageName: String, certificateHex: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$packageName $certificateHex".toByteArray(Charsets.UTF_8))
        return java.util.Base64.getEncoder().encodeToString(digest.copyOf(9)).take(11)
    }
}

/** The proof-of-work challenge from GET /captcha/challenge. [image] is set when the letters of a picture are also asked. */
data class AltchaChallenge(
    val algorithm: String,
    val challenge: String,
    val maxNumber: Long,
    val salt: String,
    val signature: String,
    val image: String? = null,
    val imageLength: Int = 0,
)

/** The x-altcha-payload header: the challenge solved, as base64 of a JSON object. */
object Altcha {
    fun parse(json: String): AltchaChallenge {
        val o = JSONObject(json)
        val picture = o.optJSONObject("codeChallenge")
        return AltchaChallenge(
            algorithm = o.getString("algorithm"),
            challenge = o.getString("challenge"),
            maxNumber = o.optLong("maxnumber", 100_000L),
            salt = o.getString("salt"),
            signature = o.getString("signature"),
            image = picture?.optString("image")?.takeIf { it.startsWith("data:") },
            imageLength = picture?.optInt("length", 0) ?: 0,
        )
    }

    /** The number in 0..maxNumber whose SHA-256 of (salt + number) is the challenge, or null. Blocking, a few hundred ms at most. */
    fun solve(c: AltchaChallenge): Long? {
        if (c.algorithm != "SHA-256") return null
        val target = hexToBytes(c.challenge) ?: return null
        val md = MessageDigest.getInstance("SHA-256")
        for (number in 0..c.maxNumber) {
            if (MessageDigest.isEqual(md.digest((c.salt + number.toString()).toByteArray(Charsets.UTF_8)), target)) return number
        }
        return null
    }

    /** The header value for a solved challenge. [code] is the letters of the picture, when the challenge asked for them. */
    fun header(c: AltchaChallenge, number: Long, code: String?): String {
        val json = JSONObject()
            .put("algorithm", c.algorithm)
            .put("challenge", c.challenge)
            .put("number", number)
            .put("salt", c.salt)
            .put("signature", c.signature)
        if (code != null) json.put("code", code)
        return java.util.Base64.getEncoder().encodeToString(json.toString().toByteArray(Charsets.UTF_8))
    }

    private fun hexToBytes(hex: String): ByteArray? {
        if (hex.length % 2 != 0 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}

/** Answer of a login: the session tokens, or a step the app cannot do ([status], for example «mfa_required»). */
sealed class LoginAnswer {
    class Session(val tokens: UssoTokens) : LoginAnswer()
    class OtherStep(val status: String) : LoginAnswer()
}

/** Reads the answer of GET /oauth/authorize: the code in the redirect to this app, for this [expectedState] only. */
object AuthorizeAnswer {
    fun code(status: Int, location: String?, expectedState: String): String {
        if (status !in 300..399 || location == null) throw SignInException("authorize_failed", failed())
        if (!location.startsWith(AuthManager.REDIRECT_URI)) throw SignInException("authorize_failed", failed())
        val params = queryParams(location)
        if (params["error"] != null) throw SignInException("authorize_refused", failed())
        if (params["state"] != expectedState) throw SignInException("state_mismatch", failed())
        return params["code"]?.takeIf { it.isNotEmpty() } ?: throw SignInException("authorize_failed", failed())
    }

    /** The query of a redirect such as `app.getmirza.qalam:/oauth?code=..&state=..`, decoded. */
    fun queryParams(location: String): Map<String, String> {
        val query = location.substringAfter('?', "").substringBefore('#')
        return query.split('&').filter { it.isNotEmpty() }.associate { part ->
            URLDecoder.decode(part.substringBefore('='), "UTF-8") to URLDecoder.decode(part.substringAfter('=', ""), "UTF-8")
        }
    }

    private fun failed() = tr("ورود انجام نشد؛ دوباره امتحان کنید.", "Sign-in failed; try again.")
}

/**
 * Signing in without a browser (USSO «Native app sign-in»): phone with an SMS code, Google and Telegram tokens go to the
 * sign-in server, which answers with the session in the body. Every call has a non-browser User-Agent and no cookie jar
 * ([http] must have none), so the tokens come back in JSON. [base] is USSO's API root.
 */
class NativeSignIn(private val http: OkHttpClient, private val base: String = AuthManager.USSO_BASE) {
    private val noRedirects by lazy { http.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    /** One solved challenge, reused for the request and the login (valid an hour and for five requests). */
    private class Captcha(val challenge: AltchaChallenge, val madeAt: Long) {
        var number: Long? = null
        var uses = 0
    }

    private var captcha: Captcha? = null

    /** Asks the server to text a code to [phone]. [appHash] lets the SMS Retriever see the text; [imageAnswer] is the picture's letters. */
    fun requestOtp(phone: String, appHash: String?, imageAnswer: String?) {
        val body = JSONObject().put("type", "phone").put("identifier", phone)
        if (appHash != null) body.put("android_app_hash", appHash)
        withCaptcha(imageAnswer) { header -> send(post("/auth/request-otp", body, header), "request_otp") }
    }

    /** The code from the SMS: the session, or a step that needs the browser. */
    fun loginWithCode(phone: String, code: String, imageAnswer: String?): UssoTokens {
        val body = JSONObject().put("type", "phone").put("identifier", phone).put("method", "phone/otp").put("secret", code)
        return withCaptcha(imageAnswer) { header -> login(post("/auth/login", body, header), "login") }
    }

    fun loginWithGoogle(idToken: String): UssoTokens =
        login(post("/auth/google", JSONObject().put("id_token", idToken), null), "google")

    fun loginWithTelegram(idToken: String): UssoTokens =
        login(post("/auth/telegram", JSONObject().put("id_token", idToken), null), "telegram")

    /**
     * From the session to this app's own OIDC tokens: the authorize answer gives a code for [AuthManager.CLIENT_ID]; the code
     * is exchanged by [AuthManager.exchangeCode], which saves the tokens as the browser sign-in does.
     */
    fun finish(session: UssoTokens, auth: AuthManager) {
        val verifier = Pkce.generateVerifier()
        val state = Pkce.generateState()
        val code = authorize(session, state, Pkce.generateChallenge(verifier))
        auth.exchangeCode(code, verifier)
    }

    /** GET /oauth/authorize with the session as Bearer. Not followed: the code is read from the redirect's Location. */
    internal fun authorize(session: UssoTokens, state: String, challenge: String): String {
        val url = (base + "/oauth/authorize").toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", AuthManager.CLIENT_ID)
            .addQueryParameter("redirect_uri", AuthManager.REDIRECT_URI)
            .addQueryParameter("scope", AuthManager.SCOPES)
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .build()
        val req = Request.Builder().url(url)
            .header("Authorization", "Bearer ${session.access}")
            .header("User-Agent", AuthManager.USER_AGENT)
            .get().build()
        noRedirects.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (res.code !in 300..399) throw errorFrom(res.code, raw, "authorize")
            return AuthorizeAnswer.code(res.code, res.header("Location"), state)
        }
    }

    /** Telegram's address for the Telegram app to open (blocking; null when Telegram does not answer). */
    fun telegramAppUrl(host: String, challenge: String, state: String): String? = TelegramSignIn.appUrl(http, host, challenge, state)

    /** The ID token for the code Telegram returned (blocking). */
    fun telegramIdToken(host: String, code: String, verifier: String): String = TelegramSignIn.idToken(http, host, code, verifier)

    // ---- ALTCHA ----------------------------------------------------------------------------------------

    /**
     * The x-altcha-payload for one call. Picture challenges wait for the letters: without them the call throws
     * [CaptchaImageNeeded] and the challenge is kept, so the letters typed for it are the ones checked.
     */
    @Synchronized
    private fun header(imageAnswer: String?): String {
        val now = System.currentTimeMillis()
        var c = captcha
        if (c == null || now - c.madeAt > CAPTCHA_LIFETIME_MS || c.uses >= CAPTCHA_MAX_USES) {
            c = Captcha(fetchChallenge(), now)
            captcha = c
        }
        val picture = c.challenge.image
        if (picture != null && imageAnswer.isNullOrBlank()) throw CaptchaImageNeeded(picture, c.challenge.imageLength)
        val number = c.number ?: Altcha.solve(c.challenge)?.also { c.number = it }
            ?: throw SignInException("captcha_unsolved", failedCaptcha())
        c.uses++
        return Altcha.header(c.challenge, number, if (picture != null) imageAnswer else null)
    }

    /** Runs [call] with the payload; a refused payload (captcha_error) gets one new challenge and one more try. */
    private fun <T> withCaptcha(imageAnswer: String?, call: (String) -> T): T {
        return try {
            call(header(imageAnswer))
        } catch (e: SignInException) {
            if (e.errorCode != "captcha_error") throw e
            synchronized(this) { captcha = null }
            call(header(imageAnswer))
        }
    }

    private fun fetchChallenge(): AltchaChallenge {
        val req = Request.Builder().url(base + "/captcha/challenge").header("User-Agent", AuthManager.USER_AGENT).get().build()
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw errorFrom(res.code, raw, "captcha")
            return Altcha.parse(raw)
        }
    }

    // ---- Requests and answers --------------------------------------------------------------------------

    private fun post(path: String, body: JSONObject, captchaHeader: String?): Request {
        val builder = Request.Builder()
            .url(base + path)
            .header("User-Agent", AuthManager.USER_AGENT)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
        if (captchaHeader != null) builder.header("x-altcha-payload", captchaHeader)
        return builder.build()
    }

    private fun send(req: Request, stage: String): String {
        http.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) throw errorFrom(res.code, raw, stage)
            return raw
        }
    }

    private fun login(req: Request, stage: String): UssoTokens {
        val raw = send(req, stage)
        val answer = parseLogin(raw)
        return when (answer) {
            is LoginAnswer.Session -> answer.tokens
            is LoginAnswer.OtherStep -> throw SignInNeedsBrowser(answer.status)
        }
    }

    private fun errorFrom(status: Int, raw: String, stage: String): SignInException {
        val json = runCatching { JSONObject(raw) }.getOrNull()
        val code = json?.optString("error_code").orEmpty().ifEmpty { "http_$status" }
        val serverText = json?.optJSONObject("message")?.optString(if (AppLanguage.isFa) "fa" else "en").orEmpty()
        return SignInException(code, serverText.ifBlank { localMessage(code, status, stage) })
    }

    private fun localMessage(code: String, status: Int, stage: String): String = when (code) {
        "captcha_error" -> tr("کد امنیتی درست نبود؛ دوباره امتحان کنید.", "The security check was wrong; try again.")
        "google_auth_invalid", "telegram_auth_invalid" -> tr("ورود انجام نشد؛ دوباره امتحان کنید.", "Sign-in failed; try again.")
        "oauth_email_unverified" -> tr("ایمیل این حساب تأیید نشده است.", "The email of this account isn't verified.")
        "oauth_email_missing" -> tr("این حساب ایمیل ندارد؛ با روش دیگری وارد شوید.", "This account has no email; sign in another way.")
        "google_not_configured" -> tr("ورود با گوگل فعال نیست.", "Sign-in with Google isn't enabled.")
        "registration_closed" -> tr("ثبت‌نام حساب تازه الان بسته است.", "New accounts can't be made right now.")
        else -> when {
            status == 429 -> tr("درخواست‌ها پشت سر هم زیاد بود؛ یک دقیقه‌ی دیگر امتحان کنید.", "Too many requests in a row; try again in a minute.")
            status in 500..599 -> tr("سرور میرزا الان جواب نمی‌دهد؛ چند دقیقه‌ی دیگر دوباره امتحان کنید.", "Mirza's server is not answering right now; try again in a few minutes.")
            stage == "login" && (status == 400 || status == 401) -> tr("کد درست نیست؛ دوباره بررسی کنید.", "The code is wrong; check it and try again.")
            else -> tr("ورود انجام نشد؛ دوباره امتحان کنید.", "Sign-in failed; try again.")
        }
    }

    private fun failedCaptcha() = tr("بررسی امنیتی انجام نشد؛ دوباره امتحان کنید.", "The security check didn't finish; try again.")

    private companion object {
        const val CAPTCHA_LIFETIME_MS = 50 * 60_000L
        const val CAPTCHA_MAX_USES = 4
    }
}

/** The session in a login answer, or the name of the step that is still open (for example «mfa_required»). Pure, for tests. */
fun parseLogin(raw: String): LoginAnswer {
    parseOAuthTokens(raw)?.let { return LoginAnswer.Session(it) }
    val status = runCatching { JSONObject(raw).optString("status") }.getOrDefault("")
    if (status.isEmpty() || status == "completed") {
        throw SignInException("bad_login_answer", tr("ورود انجام نشد؛ دوباره امتحان کنید.", "Sign-in failed; try again."))
    }
    return LoginAnswer.OtherStep(status)
}
