package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/** Behaviour trace (keyboard/QUALITY_TELEMETRY.md, "kind = trace"): key classes and coarse gaps, never a key identity. */
class QualityTraceTest {
    private val clock = FakeQualityClock()
    private var ids = 0

    private fun acc() = QualityAccumulator(clock, QualityConfig.KEYBOARD_VOICE, "1.0.37") { uuidOf(++ids) }

    @Test fun classesGapsAndSizesAreWrittenInOrder() {
        val a = acc()
        clock.now = 0; a.typed("س")       // L, first event gap 0
        clock.now = 100; a.typed(" ")     // S, gap 100 ms -> 0
        clock.now = 600; a.voiceInserted("سلام دنیا چطوری") // V, 500 ms -> 2, 15 clusters -> 3
        clock.now = 700; a.deleted(1)     // B, gap 1
        clock.now = 7_000; a.deleted(12)  // D, 6.3 s -> 5, 12 -> 3
        clock.now = 7_100; a.caretMoved() // C
        clock.now = 7_200; a.keyEvent()   // K
        assertEquals(listOf("L0", "S0", "V23", "B0", "D53", "C0", "K0"), a.takeTrace()!!.events)
    }

    @Test fun twoDifferentLettersLeaveTheSameTrace() {
        val a = acc()
        clock.now = 0; a.typed("a"); clock.now = 300; a.typed("b")
        val one = a.takeTrace()!!.events
        clock.now = 0; a.typed("ز"); clock.now = 300; a.typed("ژ")
        assertEquals("the letter is never part of the trace", one, a.takeTrace()!!.events)
    }

    @Test fun multiCharacterTypePasteAndSwipeAreSizedClasses() {
        val a = acc()
        a.typed("سلام")      // T, 4 clusters -> 2
        a.pasted("x".repeat(50)) // X, 50 -> 4
        a.swipeInserted(5)   // W, 5 -> 2
        assertEquals(listOf("T02", "X04", "W02"), a.takeTrace()!!.events)
    }

    @Test fun takingTheTraceClearsItAndAnEmptyTraceIsNull() {
        val a = acc()
        assertNull(a.takeTrace())
        a.typed("a")
        assertNotNull(a.takeTrace())
        assertNull(a.takeTrace())
    }

    @Test fun traceStopsAtTheLimitAndReportsFull() {
        val a = acc()
        repeat(QualityConfig.TRACE_MAX_EVENTS + 10) { a.typed("a") }
        assertTrue(a.traceFull())
        assertEquals(QualityConfig.TRACE_MAX_EVENTS, a.takeTrace()!!.events.size)
        assertFalse(a.traceFull())
    }

    @Test fun sensitiveDiscardsTheTrace() {
        val a = acc()
        a.typed("a")
        a.sensitive()
        assertNull(a.takeTrace())
    }

    @Test fun windowIsTheTimeBetweenFirstAndLastEvent() {
        val a = acc()
        clock.now = 1_000; a.typed("a")
        clock.now = 4_000; a.typed("b")
        assertEquals(3_000L, a.takeTrace()!!.windowMs)
    }

    @Test fun jsonHasOnlyAllowedKeysAndTheEventList() {
        val a = acc()
        a.typed("a"); a.voiceInserted("hello")
        val json = QualityJson.serialise(a.takeTrace()!!)!!
        val obj = JSONObject(json)
        assertEquals("trace", obj.getString("kind"))
        assertEquals(2, obj.getJSONArray("events").length())
        assertTrue(QualityJson.ALLOWED_KEYS.containsAll(obj.keys().asSequence().toSet()))
    }

    @Test fun jsonFailsClosedOnAMalformedEvent() {
        fun summary(events: List<String>) = QualitySummary("trace", uuidOf(1), "voice", "1.0.37", 0, events = events)
        assertNull("a letter is not a class", QualityJson.serialise(summary(listOf("a0"))))
        assertNull("gap digit out of range", QualityJson.serialise(summary(listOf("L6"))))
        assertNull("sized class needs a size", QualityJson.serialise(summary(listOf("V2"))))
        assertNull("unsized class has none", QualityJson.serialise(summary(listOf("L01"))))
        assertNull("empty", QualityJson.serialise(summary(emptyList())))
        assertNull("too long", QualityJson.serialise(summary(List(QualityConfig.TRACE_MAX_EVENTS + 1) { "L0" })))
        assertNotNull(QualityJson.serialise(summary(listOf("L0", "V24", "B1"))))
    }

    private fun traceItems(sent: List<String>): List<JSONObject> = sent.flatMap { body ->
        val arr = JSONObject(body).getJSONArray("items")
        (0 until arr.length()).map { arr.getJSONObject(it) }
    }.filter { it.getString("kind") == "trace" }

    @Test fun telemetryQueuesATraceOnlyWhenAllGatesHold() {
        val sent = ArrayList<String>()
        var consent = true
        val store = MemoryQualityStore()
        val t = QualityTelemetry(
            flagEnabled = { true }, consent = { consent }, signedIn = { true },
            keyboard = QualityConfig.KEYBOARD_VOICE, appVersion = "1.0.37", clock = clock, store = store,
            send = { sent.add(it); true }, newId = { uuidOf(++ids) }, worker = Executor { it.run() },
        )
        t.inputStarted(sensitive = false)
        t.typed("a"); t.voiceInserted("hello"); t.deleted(1)
        t.inputEnded()
        val traces = traceItems(sent)
        assertEquals("one trace, next to the typing summary", 1, traces.size)
        assertEquals("""["L0","V02","B0"]""", traces[0].getJSONArray("events").toString())

        sent.clear()
        t.inputStarted(sensitive = true)
        t.typed("a"); t.inputEnded()
        assertTrue("a sensitive field records nothing", traceItems(sent).isEmpty())

        consent = false
        t.inputStarted(sensitive = false)
        t.typed("a"); t.inputEnded()
        assertTrue("consent off: nothing sent", traceItems(sent).isEmpty())
    }
}
