package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.ServerActionState.Button
import app.getmirza.keyboard.full.ServerActionState.Outcome
import app.getmirza.qalam.ApiException
import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec ب۶ (work package V3): every server action in the keyboard ends in a clear state, and the user's text is
 * touched only on success. [ServerActionState] decides what the AI row shows; the service only draws it.
 */
class ServerActionStateTest {

    private fun running(state: ServerActionState): Int {
        val row = state.start(privateMode = false, signedIn = true, online = true)!!
        assertEquals(Outcome.RUNNING, row.outcome)
        return state.currentId
    }

    @Test
    fun `signed out shows the sign-in button instead of an error and sends nothing`() {
        val state = ServerActionState()
        val row = state.start(privateMode = false, signedIn = false, online = true)!!
        assertEquals(Outcome.SIGNED_OUT, row.outcome)
        assertEquals(Button.SIGN_IN, row.button)
        assertEquals("ورود", row.button.label)
        assertFalse("no request starts", state.running)
        assertFalse(row.applyText)
    }

    @Test
    fun `signed out wins over offline, because signing in is the first thing to fix`() {
        assertEquals(Outcome.SIGNED_OUT, ServerActionState().start(privateMode = false, signedIn = false, online = false)!!.outcome)
    }

    @Test
    fun `offline says the action needs internet and starts no request`() {
        val state = ServerActionState()
        val row = state.start(privateMode = false, signedIn = true, online = false)!!
        assertEquals(Outcome.OFFLINE, row.outcome)
        assertEquals("این کار اینترنت می‌خواهد", row.message)
        assertEquals(Button.NONE, row.button)
        assertFalse(state.running)
        assertFalse(row.applyText)
    }

    @Test
    fun `a running request offers cancel and blocks a second start`() {
        val state = ServerActionState()
        val row = state.start(privateMode = false, signedIn = true, online = true)!!
        assertEquals(Outcome.RUNNING, row.outcome)
        assertEquals(Button.CANCEL, row.button)
        assertEquals("لغو", row.button.label)
        assertTrue(state.running)
        assertNull("a second tap while running does nothing", state.start(privateMode = false, signedIn = true, online = true))
    }

    @Test
    fun `success applies the text and ends the request`() {
        val state = ServerActionState()
        val id = running(state)
        val row = state.finish(id, error = null)!!
        assertEquals(Outcome.SUCCESS, row.outcome)
        assertTrue(row.applyText)
        assertFalse(state.running)
    }

    @Test
    fun `timeout ends the request, keeps the text, and a late answer is dropped`() {
        val state = ServerActionState()
        val id = running(state)
        val row = state.timeout(id)!!
        assertEquals(Outcome.TIMEOUT, row.outcome)
        assertFalse(row.applyText)
        assertFalse(state.running)
        assertNull("the answer that comes after the limit is ignored", state.finish(id, error = null))
    }

    @Test
    fun `the timer of an old request does not end a newer one`() {
        val state = ServerActionState()
        val old = running(state)
        state.finish(old, error = null)
        running(state)
        assertNull(state.timeout(old))
        assertTrue(state.running)
    }

    @Test
    fun `the network's own timeout counts as a timeout`() {
        for (error in listOf(SocketTimeoutException("read timed out"), InterruptedIOException("timeout"))) {
            val state = ServerActionState()
            assertEquals(Outcome.TIMEOUT, state.finish(running(state), error)!!.outcome)
        }
    }

    @Test
    fun `cancel ends the request, keeps the text, and the answer that arrives later is dropped`() {
        val state = ServerActionState()
        val id = running(state)
        val row = state.cancel()!!
        assertEquals(Outcome.CANCELLED, row.outcome)
        assertFalse(row.applyText)
        assertFalse(state.running)
        assertNull("a success after cancel never replaces the text", state.finish(id, error = null))
        assertNull("the cancelled call's own error is not shown again", state.finish(id, IOException("Canceled")))
        assertNull("nothing to cancel", state.cancel())
    }

    @Test
    fun `server error keeps the text and says so in plain words`() {
        for (error in listOf(ApiException(500, "x"), ApiException(503, ""), ApiException(429, ""), IllegalStateException("bad json"))) {
            val state = ServerActionState()
            val row = state.finish(running(state), error)!!
            assertEquals(Outcome.SERVER_ERROR, row.outcome)
            assertFalse(row.applyText)
            assertEquals(Button.NONE, row.button)
            assertPlainPersian(row.message)
        }
    }

    @Test
    fun `expired session leads to the sign-in button`() {
        val state = ServerActionState()
        val row = state.finish(running(state), ApiException(401, "نشست کاربری منقضی شده است"))!!
        assertEquals(Outcome.SESSION_ENDED, row.outcome)
        assertEquals(Button.SIGN_IN, row.button)
        assertFalse(row.applyText)
    }

    @Test
    fun `no credit is told as such, not as a server failure`() {
        val state = ServerActionState()
        assertEquals(Outcome.NO_CREDIT, state.finish(running(state), ApiException(402, ""))!!.outcome)
    }

    @Test
    fun `a lost network during the request is told as offline`() {
        for (error in listOf(UnknownHostException("api.getmirza.ir"), java.net.ConnectException("failed"))) {
            val state = ServerActionState()
            val row = state.finish(running(state), error)!!
            assertEquals(Outcome.OFFLINE, row.outcome)
            assertFalse(row.applyText)
        }
    }

    @Test
    fun `every message is short plain Persian`() {
        for (outcome in Outcome.entries) {
            val message = ServerActionState.messageOf(outcome)
            if (outcome == Outcome.SUCCESS) continue
            assertPlainPersian(message)
        }
    }

    /** Emulator, 24 Nov: «از حساب بیرون آمده‌اید؛ دوباره وارد شوید» (40 letters) was cut off beside «ورود». */
    @Test
    fun `a message beside a button fits the row`() {
        for (outcome in listOf(Outcome.SIGNED_OUT, Outcome.SESSION_ENDED, Outcome.RUNNING)) {
            assertTrue(ServerActionState.messageOf(outcome), ServerActionState.messageOf(outcome).length <= 34)
        }
    }

    @Test
    fun `usage event carries the action, the outcome and counts only`() {
        val props = ServerActionState.eventProps("tidy", Outcome.TIMEOUT, chars = 42, ms = 15_000)
        assertEquals(mapOf("action" to "tidy", "outcome" to "timeout", "chars" to 42, "ms" to 15_000L), props)
    }

    @Test
    fun `the whole request is bounded`() {
        assertTrue(ServerActionState.TIMEOUT_MS in 1..20_000)
    }

    // ---- Review findings (wave 1): private mode, atomic cancel, editor session, sign-in again, timer ----------

    @Test
    fun `private mode blocks the action before anything is read or sent, whatever else holds`() {
        for (signedIn in listOf(true, false)) for (online in listOf(true, false)) {
            val state = ServerActionState()
            val row = state.start(privateMode = true, signedIn = signedIn, online = online)!!
            assertEquals(Outcome.PRIVATE_MODE, row.outcome)
            assertEquals("در حالت خصوصی این کار خاموش است", row.message)
            assertEquals(Button.NONE, row.button)
            assertFalse("no request starts", state.running)
            assertFalse(row.applyText)
        }
    }

    @Test
    fun `switching private mode on ends the running request and cancels its call`() {
        val state = ServerActionState()
        val id = running(state)
        val call = FakeCall()
        assertTrue(state.register(id, call))
        val row = state.cancel(Outcome.PRIVATE_MODE)!!
        assertEquals(Outcome.PRIVATE_MODE, row.outcome)
        assertFalse(row.applyText)
        assertTrue("the text never leaves the phone", call.cancelled)
        assertNull(state.finish(id, error = null))
    }

    /** Review finding: the worker checked the id and stored the call in two steps; a cancel in between missed it. */
    @Test
    fun `a call made just before a cancel is cancelled when it is registered`() {
        val state = ServerActionState()
        val id = running(state)
        val call = FakeCall() // the worker has made the call but not registered it yet
        state.cancel()
        assertFalse("too late: the request ended", state.register(id, call))
        assertTrue("so the call is cancelled before it can be sent", call.cancelled)
    }

    @Test
    fun `a registered call is cancelled by cancel and by the time limit`() {
        for (end in listOf<(ServerActionState, Int) -> Unit>({ s, _ -> s.cancel() }, { s, id -> s.timeout(id) })) {
            val state = ServerActionState()
            val id = running(state)
            val renewal = FakeCall()
            val cleanup = FakeCall()
            state.register(id, renewal)
            state.register(id, cleanup) // the renewal finished; the cleanup call replaces it
            end(state, id)
            assertTrue(cleanup.cancelled)
        }
    }

    @Test
    fun `a finished request leaves its call alone`() {
        val state = ServerActionState()
        val id = running(state)
        val call = FakeCall()
        state.register(id, call)
        state.finish(id, error = null)
        assertFalse(call.cancelled)
    }

    @Test
    fun `register and cancel racing on two threads never leave a call running`() {
        repeat(5_000) {
            val state = ServerActionState()
            val id = running(state)
            val call = FakeCall()
            val worker = Thread { state.register(id, call) }
            worker.start()
            state.cancel()
            worker.join()
            assertTrue("iteration $it: call left running", call.cancelled)
        }
    }

    @Test
    fun `an answer for an editor the user has left is not applied`() {
        val state = ServerActionState()
        state.start(privateMode = false, signedIn = true, online = true, session = 1)!!
        val row = state.finish(state.currentId, error = null, session = 2)!!
        assertEquals(Outcome.CANCELLED, row.outcome)
        assertFalse(row.applyText)
        assertFalse(state.running)
    }

    @Test
    fun `sign-in after a refused session drops the saved session first, otherwise not`() {
        val refused = ServerActionState()
        refused.finish(running(refused), ApiException(401, ""))
        assertTrue(refused.signInNeedsFreshSession())

        val signedOut = ServerActionState()
        signedOut.start(privateMode = false, signedIn = false, online = true)
        assertFalse(signedOut.signInNeedsFreshSession())
    }

    @Test
    fun `abandon ends a request that sent nothing`() {
        val state = ServerActionState()
        val id = running(state)
        state.abandon(id)
        assertFalse(state.running)
        assertEquals(Outcome.RUNNING, state.start(privateMode = false, signedIn = true, online = true)!!.outcome)
    }

    // ---- ServerActionRunner under a fake clock ---------------------------------------------------------------

    private class FakeCall : ServerActionState.Cancellable {
        @Volatile var cancelled = false
        override fun cancel() { cancelled = true }
    }

    /** The main thread with a clock the test moves. */
    private class FakeMain : ServerActionRunner.MainThread {
        private class Task(val due: Long, val block: () -> Unit)
        var now = 0L
        private val tasks = mutableListOf<Task>()
        @Synchronized override fun post(block: () -> Unit) { tasks += Task(now, block) }
        @Synchronized override fun postDelayed(delayMs: Long, block: () -> Unit): ServerActionState.Cancellable {
            val task = Task(now + delayMs, block)
            tasks += task
            return ServerActionState.Cancellable { synchronized(this) { tasks.remove(task) } }
        }
        fun advance(ms: Long) {
            synchronized(this) { now += ms }
            while (true) {
                val task = synchronized(this) {
                    tasks.filter { it.due <= now }.minByOrNull { it.due }?.also { tasks.remove(it) }
                } ?: return
                task.block()
            }
        }
    }

    private class Harness(realThread: Boolean = false) {
        val main = FakeMain()
        val background = mutableListOf<() -> Unit>()
        var worker: Thread? = null
        var session = 1
        val runner = ServerActionRunner(ServerActionState(), main, { work ->
            if (realThread) worker = Thread(work).also { it.start() } else background += work
        }, { session })
        val ends = mutableListOf<Pair<Outcome, String?>>()

        fun launch(work: (register: (ServerActionState.Cancellable) -> Boolean) -> String) {
            runner.state.start(privateMode = false, signedIn = true, online = true, session = session)!!
            runner.launch(runner.state.currentId, work) { row, text -> ends += row.outcome to text }
        }

        fun runBackground() { background.removeAt(0)(); main.advance(0) }
    }

    @Test
    fun `the time limit ends a request stuck in sign-in renewal and cancels the renewal`() {
        val h = Harness(realThread = true)
        val renewal = FakeCall()
        val registered = java.util.concurrent.CountDownLatch(1)
        val answer = java.util.concurrent.CountDownLatch(1)
        h.launch { register ->
            register(renewal) // the renewal call is out, and the sign-in server does not answer
            registered.countDown()
            answer.await()
            "tidy"
        }
        assertTrue(registered.await(5, java.util.concurrent.TimeUnit.SECONDS))
        h.main.advance(ServerActionState.TIMEOUT_MS - 1)
        assertTrue("not yet", h.ends.isEmpty())
        assertFalse(renewal.cancelled)
        h.main.advance(1)
        assertEquals(listOf(Outcome.TIMEOUT to null), h.ends)
        assertTrue("the renewal call is cancelled", renewal.cancelled)
        answer.countDown() // the renewal finally answers: dropped
        h.worker!!.join(5_000)
        h.main.advance(0)
        assertEquals(1, h.ends.size)
    }

    @Test
    fun `success applies the answer once and stops the timer`() {
        val h = Harness()
        h.launch { "tidy" }
        h.runBackground()
        assertEquals(listOf(Outcome.SUCCESS to "tidy"), h.ends)
        h.main.advance(ServerActionState.TIMEOUT_MS)
        assertEquals("no late timeout", 1, h.ends.size)
    }

    @Test
    fun `cancel stops the timer and the answer that follows is dropped`() {
        val h = Harness()
        h.launch { "tidy" }
        assertEquals(Outcome.CANCELLED, h.runner.cancel()!!.outcome)
        h.main.advance(ServerActionState.TIMEOUT_MS)
        h.runBackground()
        assertTrue(h.ends.isEmpty())
    }

    @Test
    fun `an answer that arrives after the user left the field is not applied`() {
        val h = Harness()
        h.launch { "tidy" }
        h.session = 2
        h.runBackground()
        assertEquals(listOf(Outcome.CANCELLED to null), h.ends)
    }

    private fun assertPlainPersian(message: String) {
        assertTrue("not empty", message.isNotBlank())
        assertTrue("short: $message", message.length <= 40)
        assertFalse("no Latin letters or digits: $message", Regex("[A-Za-z0-9۰-۹]").containsMatchIn(message))
    }
}
