package app.getmirza.keyboard.full

import app.getmirza.qalam.ApiException
import app.getmirza.qalam.tr
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/**
 * What the AI row shows for one server action (spec ب۶, work package V3): tidy today; tone, English and voice
 * commands later. Pure Kotlin, no Android, so JVM tests cover every state.
 *
 * Rules: private mode → nothing is read or sent (spec ا۱), checked first, so every server action inherits it; signed
 * out → «ورود», not an error; no internet → «این کار اینترنت می‌خواهد» and no request; one request at a time, bounded
 * by [TIMEOUT_MS] and cancellable; the user's text changes only on [Outcome.SUCCESS], and only in the editor session
 * that started the request. An answer that arrives after a timeout or a cancel belongs to a finished request and is
 * dropped ([finish] returns null).
 *
 * Thread-safe: the main thread starts and ends requests; the request's thread [register]s each network call it makes.
 * Registering and ending take one lock, so a call made just before a cancel is always cancelled, never left running.
 */
class ServerActionState {
    enum class Outcome(val event: String) {
        PRIVATE_MODE("private_mode"),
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

    enum class Button(private val fa: String, private val en: String) {
        NONE("", ""), SIGN_IN("ورود", "Sign in"), CANCEL("لغو", "Cancel");

        val label get() = tr(fa, en)
    }

    /** A network call of the running request (okhttp's `Call::cancel`). */
    fun interface Cancellable { fun cancel() }

    /** [applyText]: put the server's text in the field (only on success). */
    data class Row(val outcome: Outcome, val message: String, val button: Button, val applyText: Boolean = false)

    private val lock = Any()
    private var id = 0
    private var lastId = 0
    private var session = 0
    private var call: Cancellable? = null
    private var lastEnd: Outcome? = null

    /** The running request's id; 0 when none runs. */
    val currentId: Int get() = synchronized(lock) { id }

    val running: Boolean get() = currentId != 0

    /**
     * Before a request, before the editor is read. Null: one is already running (a second tap does nothing).
     * RUNNING: send it now; [session] is the editor session it belongs to.
     */
    fun start(privateMode: Boolean, signedIn: Boolean, online: Boolean, session: Int = 0): Row? = synchronized(lock) {
        if (id != 0) return null
        val gate = when {
            privateMode -> Outcome.PRIVATE_MODE
            !signedIn -> Outcome.SIGNED_OUT
            !online -> Outcome.OFFLINE
            else -> null
        }
        if (gate != null) return row(gate).also { lastEnd = gate }
        id = ++lastId
        this.session = session
        return row(Outcome.RUNNING)
    }

    /**
     * The request's thread made [call] for request [id]. False: that request has already ended, and [call] is
     * cancelled here before it can be sent. A later call of the same request replaces the earlier one.
     */
    fun register(id: Int, call: Cancellable): Boolean {
        val registered = synchronized(lock) { (id != 0 && id == this.id).also { if (it) this.call = call } }
        if (!registered) call.cancel()
        return registered
    }

    /**
     * The request [id] ended: [error] null is success. Null: that request was already ended (timeout, cancel).
     * [session] is the editor session now: if the user left the field the request started in, nothing is applied.
     */
    fun finish(id: Int, error: Throwable?, session: Int = this.session): Row? {
        val outcome = when {
            session != this.session -> Outcome.CANCELLED
            error == null -> Outcome.SUCCESS
            else -> outcomeOf(error)
        }
        return end(id, outcome, cancelCall = false)
    }

    /** The time limit of request [id] passed: its call is cancelled. Null: it had already ended. */
    fun timeout(id: Int): Row? = end(id, Outcome.TIMEOUT, cancelCall = true)

    /** The user tapped «لغو», the field closed, or private mode was switched on ([outcome]). Null: nothing was running. */
    fun cancel(outcome: Outcome = Outcome.CANCELLED): Row? = end(synchronized(lock) { id }, outcome, cancelCall = true)

    /** The request ended before anything was sent (the app does not share its text): no row, no event. */
    fun abandon(id: Int) {
        end(id, Outcome.CANCELLED, cancelCall = true)
    }

    /**
     * «ورود» was tapped. True: the server refused the saved session (401), so the keyboard must drop it, or the
     * account page would still show the user as signed in and offer no sign-in.
     */
    fun signInNeedsFreshSession(): Boolean = synchronized(lock) { lastEnd == Outcome.SESSION_ENDED }

    private fun end(id: Int, outcome: Outcome, cancelCall: Boolean): Row? {
        val pending: Cancellable?
        synchronized(lock) {
            if (id == 0 || id != this.id) return null
            this.id = 0
            pending = call
            call = null
            lastEnd = outcome
        }
        if (cancelCall) pending?.cancel()
        return row(outcome)
    }

    companion object {
        /** The whole request, sign-in renewal included. Today's tidy answers in about 1 to 3 seconds. */
        const val TIMEOUT_MS = 15_000L

        /** The server does not know this choice yet (422 for «مثل خودم» before its server release): trying again will not help. */
        val NOT_ON_SERVER: String get() = tr("این گزینه هنوز روی سرور فعال نیست", "This choice is not active on the server yet")

        const val SERVER_ERROR_FA = "بازنویسی نشد؛ متن شما دست نخورد"

        fun messageOf(outcome: Outcome): String = when (outcome) {
            Outcome.PRIVATE_MODE -> tr("در حالت خصوصی این کار خاموش است", "This is off in private mode")
            Outcome.SIGNED_OUT -> tr("برای این کار وارد حساب شوید", "Sign in to do this")
            Outcome.OFFLINE -> tr("این کار اینترنت می‌خواهد", "This needs the internet")
            Outcome.RUNNING -> tr("در حال کار…", "Working…")
            Outcome.SUCCESS -> ""
            Outcome.TIMEOUT -> tr("جواب دیر رسید؛ دوباره بزنید", "The answer was too slow; tap again")
            Outcome.CANCELLED -> tr("لغو شد", "Cancelled")
            // Owner, 16 Dec 2026: «حداقل متنش باید واضح باشه». Says whose fault it is and that the text is safe; the server
            // may reword it (remote text «server_error»).
            Outcome.SERVER_ERROR -> app.getmirza.qalam.tr("server_error", SERVER_ERROR_FA, "The rewrite did not work; your text is unchanged")
            Outcome.NO_CREDIT -> tr("اعتبار حسابتان تمام شده", "Your account is out of credit")
            Outcome.SESSION_ENDED -> tr("از حساب بیرون آمده‌اید", "You have been signed out") // «ورود» stands next to it
        }

        /** The server answered with no text: a failure, shown and counted as one. Nothing is applied. */
        fun emptyAnswer(): Row = row(Outcome.SERVER_ERROR)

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

/**
 * Runs the request [ServerActionState.start] allowed: [launch]'s work off the main thread, a [ServerActionState.TIMEOUT_MS]
 * timer on it, and exactly one end per request, delivered on the main thread. The timer covers everything the work
 * does, sign-in renewal included, because every call the work makes is registered and the timer cancels it.
 * Android-free (the service passes a Handler and a thread), so the timeout runs under a fake clock in JVM tests.
 */
class ServerActionRunner(
    val state: ServerActionState,
    private val main: MainThread,
    private val background: (() -> Unit) -> Unit,
    /** The editor session now (the service counts them); compared with the one the request started in. */
    private val session: () -> Int,
) {
    interface MainThread {
        fun post(block: () -> Unit)
        fun postDelayed(delayMs: Long, block: () -> Unit): ServerActionState.Cancellable
    }

    private var timer: ServerActionState.Cancellable? = null

    /** [work] gets `register` for each network call it makes; [onEnd] gets the end row and, on success, the result. */
    fun <T> launch(
        id: Int,
        work: (register: (ServerActionState.Cancellable) -> Boolean) -> T,
        onEnd: (ServerActionState.Row, T?) -> Unit,
    ) {
        timer?.cancel()
        timer = main.postDelayed(ServerActionState.TIMEOUT_MS) {
            timer = null
            state.timeout(id)?.let { onEnd(it, null) }
        }
        background {
            val result = runCatching { work { call -> state.register(id, call) } }
            main.post {
                val row = state.finish(id, result.exceptionOrNull(), session()) ?: return@post // ended already
                stopTimer()
                onEnd(row, if (row.applyText) result.getOrNull() else null)
            }
        }
    }

    /** «لغو», private mode switched on, the field closed, or the service ended: stops the call and the timer. */
    fun cancel(outcome: ServerActionState.Outcome = ServerActionState.Outcome.CANCELLED): ServerActionState.Row? {
        stopTimer()
        return state.cancel(outcome)
    }

    private fun stopTimer() {
        timer?.cancel()
        timer = null
    }
}
