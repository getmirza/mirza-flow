package app.getmirza.qalam

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * What the user reads when something fails (owner, 3 Nov: «ارور فنی می‌نویسه، مثلاً ۴۰۳»): plain Persian that says
 * what happened and what to do, never a number, never a server's English. The technical detail still goes to the
 * error reports (Report.problem), where the team reads it.
 */
object UserErrors {
    const val SIGNED_OUT = "از حساب میرزا بیرون آمده‌اید؛ دوباره وارد شوید."
    const val NO_CREDIT = "اعتبارتان تمام شده است؛ از حساب میرزا اعتبار بخرید."
    const val NO_INTERNET = "اینترنت وصل نیست؛ وقتی وصل شد دوباره امتحان کنید."
    const val CUT = "اتصال وسط کار قطع شد. اگر فیلترشکن روشن است، شاید از آن باشد؛ دوباره امتحان کنید."
    const val SLOW = "اتصال خیلی کند است و جواب دیر رسید؛ دوباره امتحان کنید."
    const val SERVER_DOWN = "سرور میرزا الان جواب نمی‌دهد؛ چند دقیقهٔ دیگر دوباره امتحان کنید."
    const val NOT_ALLOWED = "این کار برای حسابتان باز نیست. یک بار از حساب بیرون بیایید و دوباره وارد شوید؛ اگر باز هم شد، از «حساب › گزارش مشکل» بنویسید."
    const val TOO_MANY = "درخواست‌ها پشت سر هم زیاد بود؛ یک دقیقهٔ دیگر امتحان کنید."
    const val TOO_BIG = "این فایل از اندازهٔ مجاز بزرگ‌تر است."
    const val UNREADABLE = "این فایل خوانده نمی‌شود؛ شاید خراب است یا نوعش پشتیبانی نمی‌شود."
    const val NOT_FOUND = "پیدا نشد؛ دوباره امتحان کنید."
    const val UNKNOWN = "کار انجام نشد؛ دوباره امتحان کنید. اگر باز هم شد، از «حساب › گزارش مشکل» بنویسید."

    /** [action] ("ارسال صدا نشد") goes in front, then why and what to do. */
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
        val m = message?.trim().orEmpty()
        if (m.isEmpty() || LATIN.containsMatchIn(m) || DIGITS.containsMatchIn(m)) return null
        return if (PERSIAN.containsMatchIn(m)) m else null
    }

    private val LATIN = Regex("[A-Za-z]")
    private val DIGITS = Regex("[0-9۰-۹٠-٩]")
    private val PERSIAN = Regex("[\\u0600-\\u06FF]")
}
