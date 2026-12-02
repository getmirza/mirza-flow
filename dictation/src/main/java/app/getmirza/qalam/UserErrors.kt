package app.getmirza.qalam

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * What the user reads when something fails (owner, 3 Nov: «ارور فنی می‌نویسه، مثلاً ۴۰۳»): plain Persian that says
 * what happened and what to do, never a number, never a server's English (in the app's language, [AppLanguage]). The technical detail still goes to the
 * error reports (Report.problem), where the team reads it.
 */
object UserErrors {
    val SIGNED_OUT get() = tr("از حساب میرزا بیرون آمده‌اید؛ دوباره وارد شوید.", "You are signed out of Mirza; please sign in again.")
    // Store rules (Cafe Bazaar, Myket): credit is sold only through the store, so the store build does not send people to buy elsewhere.
    val NO_CREDIT get() = if (AppIdentity.storeBuild) {
        tr("اعتبار حساب میرزا تمام شده است. دیکته‌ی بدون اینترنت همچنان کار می‌کند.", "Your Mirza credit has run out. Offline dictation still works.")
    } else {
        tr("اعتبارتان تمام شده است؛ از حساب میرزا اعتبار بخرید.", "Your credit has run out; buy credit from your Mirza account.")
    }
    val NO_INTERNET get() = tr("اینترنت وصل نیست؛ وقتی وصل شد دوباره امتحان کنید.", "No internet connection; try again once you are connected.")
    val CUT get() = tr("اتصال وسط کار قطع شد. اگر فیلترشکن روشن است، شاید از آن باشد؛ دوباره امتحان کنید.", "The connection dropped midway. If a VPN is on, it may be the cause; try again.")
    val SLOW get() = tr("اتصال خیلی کند است و جواب دیر رسید؛ دوباره امتحان کنید.", "The connection is very slow and the answer came too late; try again.")
    val SERVER_DOWN get() = tr("سرور میرزا الان جواب نمی‌دهد؛ چند دقیقه‌ی دیگر دوباره امتحان کنید.", "Mirza's server is not answering right now; try again in a few minutes.")
    // No "go to Settings" (alpha62): where a report helps, the panel offers «گزارش» itself.
    val NOT_ALLOWED get() = tr("این کار برای حسابتان باز نیست؛ یک بار از حساب بیرون بیایید و دوباره وارد شوید.", "Your account can't do this; sign out and in again.")
    val TOO_MANY get() = tr("درخواست‌ها پشت سر هم زیاد بود؛ یک دقیقه‌ی دیگر امتحان کنید.", "Too many requests in a row; try again in a minute.")
    val TOO_BIG get() = tr("این فایل از اندازه‌ی مجاز بزرگ‌تر است.", "This file is larger than allowed.")
    val UNREADABLE get() = tr("این فایل خوانده نمی‌شود؛ شاید خراب است یا نوعش پشتیبانی نمی‌شود.", "This file can't be read; it may be damaged or of a type we don't support.")
    val NOT_FOUND get() = tr("پیدا نشد؛ دوباره امتحان کنید.", "Not found; try again.")
    val UNKNOWN get() = tr("کار انجام نشد؛ دوباره امتحان کنید.", "That didn't work; try again.")

    /**
     * A short code for the report form («گزارش»): the HTTP status, the server's error code, or the kind of failure;
     * never a message, never anything the person said or typed.
     */
    fun code(error: Throwable?): String = safeCode(when (error) {
        null -> "unknown"
        is ApiException -> if (error.code > 0) "http_${error.code}" else "server_" + safeCode(error.message.orEmpty()).ifEmpty { "error" }
        else -> error.javaClass.simpleName.ifEmpty { "error" }
    })

    /** Only [A-Za-z0-9_], at most 32 characters (review of alpha62); "unknown" when nothing is left. */
    fun safeCode(raw: String): String =
        raw.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' }.take(32).ifEmpty { "unknown" }

    /** [action] (tr("ارسال صدا نشد", "Sending the audio failed")) goes in front, then why and what to do. */
    fun text(error: Throwable?, action: String? = null): String {
        val why = why(error)
        return if (action.isNullOrBlank()) why else "${action.trimEnd('.', ' ')}. $why"
    }

    private fun why(error: Throwable?): String = when (error) {
        is ApiException -> serverText(error.message) ?: when (error.code) {
            401 -> SIGNED_OUT
            402 -> NO_CREDIT
            403 -> NOT_ALLOWED
            404 -> NOT_FOUND
            408, 504 -> SLOW
            413 -> TOO_BIG
            400, 415, 422 -> UNREADABLE
            429 -> TOO_MANY
            in 499..599 -> SERVER_DOWN
            else -> UNKNOWN
        }
        is ModelDownloadException -> error.message.orEmpty()
        is UnknownHostException -> NO_INTERNET
        is SocketTimeoutException -> SLOW
        is SSLException -> CUT
        is IOException -> if (error.message.orEmpty().contains("reset", ignoreCase = true) || error.message.orEmpty().contains("PROTOCOL_ERROR")) CUT else NO_INTERNET
        else -> UNKNOWN
    }

    /**
     * A message from the server is shown only when it is plain Persian written for users: no Latin letters and no
     * numbers (a "(499)" the app once added, an English "detail" from a library). Otherwise null.
     */
    fun serverText(message: String?): String? {
        // The server writes Persian: in English the app's own sentence is shown instead.
        if (!AppLanguage.isFa) return null
        val m = message?.trim().orEmpty()
        if (m.isEmpty() || LATIN.containsMatchIn(m) || DIGITS.containsMatchIn(m)) return null
        return if (PERSIAN.containsMatchIn(m)) m else null
    }

    private val LATIN = Regex("[A-Za-z]")
    private val DIGITS = Regex("[0-9۰-۹٠-٩]")
    private val PERSIAN = Regex("[\\u0600-\\u06FF]")
}
