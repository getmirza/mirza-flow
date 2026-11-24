package app.getmirza.keyboard.full

import app.getmirza.qalam.ApiException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/**
 * What the AI row shows for one server action (spec ب۶, work package V3): tidy today; tone, English and voice
 * commands later. Pure Kotlin, no Android, so JVM tests cover every state.
 *
 * Rules: signed out → «ورود», not an error; no internet → «این کار اینترنت می‌خواهد» and no request; one request at a
 * time, bounded by [TIMEOUT_MS] and cancellable; the user's text changes only on [Outcome.SUCCESS]. An answer that
 * arrives after a timeout or a cancel belongs to a finished request and is dropped ([finish] returns null).
 * Called on the main thread; [currentId] is also read by the request's thread.
 */
class ServerActionState {
    enum class Outcome(val event: String) {
        SIGNED_OUT("signed_out"),
        OFFLINE("offline"),
        RUNNING("running"),
        SUCCESS("success"),
        TIMEOUT("timeout"),
        CANCELLED("cancelled"),
        SERVER_ERROR("server_error"),
        NO_CREDIT("no_credit"),
        SESSION_ENDED("session_ended"),
    }

    enum class Button(val label: String) { NONE(""), SIGN_IN("ورود"), CANCEL("لغو") }

    /** [applyText]: put the server's text in the field (only on success). */
    data class Row(val outcome: Outcome, val message: String, val button: Button, val applyText: Boolean = false)

    /** The running request's id; 0 when none runs. */
    @Volatile
    var currentId: Int = 0
        private set
    private var lastId = 0

    val running: Boolean get() = currentId != 0

    /** Before a request. Null: one is already running (a second tap does nothing). RUNNING: send it now. */
    fun start(signedIn: Boolean, online: Boolean): Row? {
        if (running) return null
        if (!signedIn) return row(Outcome.SIGNED_OUT)
        if (!online) return row(Outcome.OFFLINE)
        currentId = ++lastId
        return row(Outcome.RUNNING)
    }

    /** The request [id] ended: [error] null is success. Null: that request was already ended (timeout, cancel). */
    fun finish(id: Int, error: Throwable?): Row? {
        if (id == 0 || id != currentId) return null
        currentId = 0
        return row(if (error == null) Outcome.SUCCESS else outcomeOf(error))
    }

    /** The time limit of request [id] passed. Null: it had already ended. */
    fun timeout(id: Int): Row? {
        if (id == 0 || id != currentId) return null
        currentId = 0
        return row(Outcome.TIMEOUT)
    }

    /** The user tapped «لغو», or the field closed. Null: nothing was running. */
    fun cancel(): Row? {
        if (!running) return null
        currentId = 0
        return row(Outcome.CANCELLED)
    }

    companion object {
        /** The whole request, sign-in renewal included. Today's tidy answers in about 1 to 3 seconds. */
        const val TIMEOUT_MS = 15_000L

        fun messageOf(outcome: Outcome): String = when (outcome) {
            Outcome.SIGNED_OUT -> "برای این کار وارد حساب میرزا شوید"
            Outcome.OFFLINE -> "این کار اینترنت می‌خواهد"
            Outcome.RUNNING -> "در حال کار…"
            Outcome.SUCCESS -> ""
            Outcome.TIMEOUT -> "جواب دیر رسید؛ دوباره بزنید"
            Outcome.CANCELLED -> "لغو شد"
            Outcome.SERVER_ERROR -> "کار انجام نشد؛ کمی بعد دوباره بزنید"
            Outcome.NO_CREDIT -> "اعتبار حسابتان تمام شده"
            Outcome.SESSION_ENDED -> "از حساب بیرون آمده‌اید" // «ورود» stands next to it
        }

        fun outcomeOf(error: Throwable): Outcome = when {
            error is ApiException && error.code == 401 -> Outcome.SESSION_ENDED
            error is ApiException && error.code == 402 -> Outcome.NO_CREDIT
            error is ApiException -> Outcome.SERVER_ERROR
            // SocketTimeoutException is one; OkHttp's whole-call limit throws InterruptedIOException("timeout").
            error is InterruptedIOException -> Outcome.TIMEOUT
            error is UnknownHostException || error is ConnectException || error is NoRouteToHostException -> Outcome.OFFLINE
            else -> Outcome.SERVER_ERROR
        }

        /** The usage event's properties: counts and timings only, never the text. */
        fun eventProps(action: String, outcome: Outcome, chars: Int, ms: Long): Map<String, Any> =
            mapOf("action" to action, "outcome" to outcome.event, "chars" to chars, "ms" to ms)

        private fun row(outcome: Outcome) = Row(
            outcome = outcome,
            message = messageOf(outcome),
            button = when (outcome) {
                Outcome.SIGNED_OUT, Outcome.SESSION_ENDED -> Button.SIGN_IN
                Outcome.RUNNING -> Button.CANCEL
                else -> Button.NONE
            },
            applyText = outcome == Outcome.SUCCESS,
        )
    }
}
