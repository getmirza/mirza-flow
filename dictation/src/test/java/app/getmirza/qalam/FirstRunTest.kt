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
    private val run = FirstRun(store, now = { 61_000L }, send = { name, props -> events += name to props })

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
}
