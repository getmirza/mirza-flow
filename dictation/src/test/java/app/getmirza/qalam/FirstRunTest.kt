package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner, 2 Dec: the first-run funnel. One event per step (first_run_step: step, result) and one per dead end
 * (first_run_dead_end: where), each with the install's random id and the time since install; never any text, and each
 * step result once per install.
 */
class FirstRunTest {
    private class Store : FirstRun.Store {
        override val installId = "install-1"
        override val installedAtMs = 1_000L
        val sent = HashSet<String>()
        override fun sent(key: String) = key in sent
        override fun markSent(key: String) { sent += key }
    }

    private val events = ArrayList<Pair<String, Map<String, Any?>>>()
    private val store = Store()
    /** What the next send answers: true, it reached the server (alpha74: a step is marked sent only then). */
    private var delivered = true
    private val run = FirstRun(store, now = { 61_000L }, send = { name, props, done -> events += name to props; done(delivered) })

    @Test
    fun `a step is sent once, with the install id and the time since install`() {
        run.step(FirstRun.Step.ENABLE_KEYBOARD, FirstRun.Result.DONE)
        run.step(FirstRun.Step.ENABLE_KEYBOARD, FirstRun.Result.DONE)
        assertEquals(1, events.size)
        val (name, props) = events.single()
        assertEquals("first_run_step", name)
        assertEquals("enable_keyboard", props["step"])
        assertEquals("done", props["result"])
        // Review of alpha61, finding 3: the install's id is already every event's anonymous id; not sent again.
        assertTrue(props.toString(), "install_id" !in props)
        assertEquals(60_000L, props["ms_since_install"])
    }

    @Test
    fun `every step and result has its wire name`() {
        assertEquals(listOf("enable_keyboard", "pick_keyboard", "sign_in", "try_it", "closing", "first_dictation_text", "first_typed_word"),
            FirstRun.Step.entries.map { it.wire })
        assertEquals(listOf("done", "skipped", "failed", "abandoned"), FirstRun.Result.entries.map { it.wire })
    }

    @Test
    fun `a dead end is sent once per place, with no text`() {
        run.deadEnd("keyboard_sign_in")
        run.deadEnd("keyboard_sign_in")
        run.deadEnd("settings_status_failed")
        assertEquals(2, events.size)
        assertTrue(events.all { it.first == "first_run_dead_end" })
        assertEquals(setOf("ms_since_install", "where"), events.first().second.keys)
        // The store's key says the dead end was shown (review of alpha61, finding 4).
        assertTrue(store.sent.toString(), store.sent.contains("dead_end_shown:keyboard_sign_in"))
    }

    // alpha74: first_run_step was marked sent before it was sent, so a step dropped by the usage gate (not read yet at
    // start, or private mode) or by the network was lost for good. Marked only once the server took it.
    @Test
    fun `a step that did not reach the server is sent again next time`() {
        delivered = false
        run.step(FirstRun.Step.PICK_KEYBOARD, FirstRun.Result.DONE)
        assertTrue(store.sent.isEmpty())
        delivered = true
        run.step(FirstRun.Step.PICK_KEYBOARD, FirstRun.Result.DONE)
        assertEquals(2, events.size)
        assertTrue(store.sent.contains("step:pick_keyboard:done"))
        run.step(FirstRun.Step.PICK_KEYBOARD, FirstRun.Result.DONE)
        assertEquals("once delivered, never again", 2, events.size)
    }

    @Test
    fun `a step on its way is not sent twice`() {
        val waiting = ArrayList<(Boolean) -> Unit>()
        val slow = FirstRun(store, now = { 61_000L }, send = { name, props, done -> events += name to props; waiting += done })
        slow.step(FirstRun.Step.SIGN_IN, FirstRun.Result.SKIPPED)
        slow.step(FirstRun.Step.SIGN_IN, FirstRun.Result.SKIPPED)
        assertEquals(1, events.size)
        waiting.single()(true)
        assertTrue(store.sent.contains("step:sign_in:skipped"))
    }

    // Review of alpha74, finding 3: a send that throws leaves the step free to be sent again.
    @Test
    fun `a step whose send throws is sent again next time`() {
        var calls = 0
        val shaky = FirstRun(store, now = { 61_000L }, send = { _, _, done -> calls++; if (calls == 1) throw IllegalStateException("no sender") else done(true) })
        runCatching { shaky.step(FirstRun.Step.ENABLE_KEYBOARD, FirstRun.Result.SKIPPED) }
        assertTrue(store.sent.isEmpty())
        shaky.step(FirstRun.Step.ENABLE_KEYBOARD, FirstRun.Result.SKIPPED)
        assertEquals(2, calls)
        assertTrue(store.sent.contains("step:enable_keyboard:skipped"))
    }
}
