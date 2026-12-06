package app.getmirza.qalam

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.Executor

class QualityOutboxTest {
    private val direct = Executor { it.run() }
    private fun item(n: Int) = JSONObject().put("n", n).toString()
    private fun itemsIn(body: String): List<Int> =
        JSONObject(body).getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it).getInt("n") } }

    private fun outbox(
        store: QualityStore,
        clock: QualityClock = FakeQualityClock(),
        allowed: () -> Boolean = { true },
        send: (String) -> Boolean,
    ) = QualityOutbox(store, allowed, send, clock, direct)

    @Test fun offlineKeepsItemsAndTheyAreSentAfterARestartWithTheSameBody() {
        val store = MemoryQualityStore()
        val first = mutableListOf<String>()
        outbox(store) { first += it; false }.apply {
            add(item(1)); add(item(2)); flush()
        }
        assertEquals(1, first.size)
        assertEquals(listOf(1, 2), itemsIn(first[0]))

        val second = mutableListOf<String>()
        outbox(store) { second += it; true }.flush()
        assertEquals(first, second)
        assertNull(store.text)
    }

    @Test fun failedBatchIsRetriedWithBackoffAndTheSameItems() {
        val store = MemoryQualityStore()
        val clock = FakeQualityClock(0)
        val bodies = mutableListOf<String>()
        var ok = false
        outbox(store, clock) { bodies += it; ok }.apply {
            add(item(1))
            flush() // fails at t=0: next try at 30 s
            clock.now = 29_999
            flush() // not due yet
            assertEquals(1, bodies.size)
            clock.now = 30_000
            ok = true
            flush()
        }
        assertEquals(2, bodies.size)
        assertEquals(bodies[0], bodies[1])
        assertNull(store.text)
    }

    @Test fun backoffDoublesAndStopsAtAnHour() {
        val store = MemoryQualityStore()
        val clock = FakeQualityClock(0)
        val attempts = mutableListOf<Long>()
        val box = outbox(store, clock) { attempts += clock.now; false }
        box.add(item(1))
        box.flush() // t=0, next +30 s
        var t = 30_000L
        for (gap in listOf(60_000L, 120_000L, 240_000L, 480_000L, 960_000L, 1_920_000L, 3_600_000L, 3_600_000L)) {
            clock.now = t - 1
            box.flush() // not due
            clock.now = t
            box.flush()
            t += gap
        }
        assertEquals(listOf(0L, 30_000L, 90_000L, 210_000L, 450_000L, 930_000L, 1_890_000L, 3_810_000L, 7_410_000L), attempts)
    }

    @Test fun batchesOfTwentyOldestFirst() {
        val store = MemoryQualityStore()
        val sent = mutableListOf<String>()
        outbox(store) { sent += it; true }.apply {
            repeat(25) { add(item(it)) }
            flush()
        }
        assertEquals(listOf(20, 5), sent.map { itemsIn(it).size })
        assertEquals((0 until 20).toList(), itemsIn(sent[0]))
        assertNull(store.text)
    }

    @Test fun queueIsBoundedAndDropsTheOldest() {
        val store = MemoryQualityStore()
        val sent = mutableListOf<String>()
        val box = outbox(store, allowed = { false }) { sent += it; true }
        repeat(55) { box.add(item(it)) }
        box.flush()
        assertTrue(sent.isEmpty())
        assertEquals(50, JSONArray(store.text).length())
        outbox(store) { sent += it; true }.flush()
        assertEquals(3, sent.size) // 50 items in batches of 20, 20, 10
        assertEquals(5, itemsIn(sent[0]).first())
        assertEquals(50, sent.sumOf { itemsIn(it).size })
    }

    @Test fun consentOffClearsMemoryAndFileAndStopsSending() {
        val store = MemoryQualityStore()
        val sent = mutableListOf<String>()
        var on = true
        val box = outbox(store, allowed = { on }) { sent += it; false }
        box.add(item(1))
        on = false
        box.clear()
        assertNull(store.text)
        on = true
        box.flush()
        assertTrue(sent.isEmpty())
    }

    @Test fun flagOffSendsNothingAndKeepsTheItems() {
        val store = MemoryQualityStore()
        val sent = mutableListOf<String>()
        val box = outbox(store, allowed = { false }) { sent += it; true }
        box.add(item(1))
        box.flush()
        assertTrue(sent.isEmpty())
        assertEquals(1, JSONArray(store.text).length())
    }

    @Test fun sendThatThrowsNeverEscapes() {
        val store = MemoryQualityStore()
        val box = outbox(store) { throw IOException("offline") }
        box.add(item(1))
        box.flush()
        assertEquals(1, JSONArray(store.text).length())
    }

    @Test fun corruptSavedFileStartsEmpty() {
        val store = MemoryQualityStore().apply { text = "not json" }
        val sent = mutableListOf<String>()
        outbox(store) { sent += it; true }.flush()
        assertTrue(sent.isEmpty())
    }
}
