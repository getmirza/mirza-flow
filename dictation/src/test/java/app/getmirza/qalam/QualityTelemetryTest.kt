package app.getmirza.qalam

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

class QualityTelemetryTest {
    private class Rig {
        val clock = FakeQualityClock()
        val store = MemoryQualityStore()
        val sent = mutableListOf<String>()
        var flag = true
        var consent = true
        var signedIn = true
        var accept = true
        private var ids = 0
        val telemetry = QualityTelemetry(
            flagEnabled = { flag },
            consent = { consent },
            signedIn = { signedIn },
            keyboard = QualityConfig.KEYBOARD_FULL,
            appVersion = "1.0.37",
            clock = clock,
            store = store,
            send = { sent += it; accept },
            newId = { uuidOf(++ids) },
            worker = Executor { it.run() },
        )
    }

    private fun items(body: String): JSONArray = JSONObject(body).getJSONArray("items")

    @Test fun flagOffCountsAndSendsNothing() {
        val r = Rig()
        r.flag = false
        r.telemetry.typed("سلام")
        r.telemetry.inputEnded()
        assertTrue(r.sent.isEmpty())
        assertNull(r.store.text)
    }

    @Test fun withoutConsentNothingIsCounted() {
        val r = Rig()
        r.consent = false
        r.telemetry.typed("سلام")
        r.telemetry.inputEnded()
        assertTrue(r.sent.isEmpty())
    }

    @Test fun signedOutNothingIsCounted() {
        val r = Rig()
        r.signedIn = false
        r.telemetry.typed("سلام")
        r.telemetry.inputEnded()
        assertTrue(r.sent.isEmpty())
    }

    @Test fun sensitiveFieldIsNotCounted() {
        val r = Rig()
        r.telemetry.inputStarted(sensitive = true)
        r.telemetry.typed("secret-text")
        r.telemetry.inputEnded()
        assertTrue(r.sent.isEmpty())
    }

    @Test fun fieldTurningSensitiveDiscardsThePeriod() {
        val r = Rig()
        r.telemetry.typed("abc")
        r.telemetry.fieldTurnedSensitive()
        r.telemetry.inputEnded()
        assertTrue(r.sent.isEmpty())
    }

    @Test fun typingPeriodIsSentAsCountsOnly() {
        val r = Rig()
        r.telemetry.typed("سلام")
        r.telemetry.deleted(1)
        r.telemetry.inputEnded()
        assertEquals(1, r.sent.size)
        assertTrue(r.sent[0].startsWith("{\"items\":["))
        assertFalse(r.sent[0].contains("سلام"))
        val item = items(r.sent[0]).getJSONObject(0)
        assertEquals(4, item.getInt("typed_chars"))
        assertEquals(1, item.getInt("deleted_chars"))
    }

    @Test fun idleGapSplitsThePeriod() {
        val r = Rig()
        r.telemetry.typed("a")
        r.clock.now = 61_000
        r.telemetry.typed("b")
        r.telemetry.inputEnded()
        val kinds = items(r.sent.single()).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("kind") } }
        assertEquals("two periods: a typing summary and a trace each", listOf("typing", "typing"), kinds.filter { it == "typing" })
        assertEquals(2, kinds.count { it == "trace" })
    }

    @Test fun consentOffClearsAndStopsSending() {
        val r = Rig()
        r.accept = false
        r.telemetry.typed("abc")
        r.telemetry.inputEnded()
        assertEquals("a typing summary and its trace", 2, JSONArray(r.store.text).length())
        r.consent = false
        r.telemetry.setConsent(false)
        assertNull(r.store.text)
        val before = r.sent.size
        r.consent = true
        r.accept = true
        r.telemetry.inputEnded()
        assertEquals(before, r.sent.size)
    }

    @Test fun voiceTurnIsSentWhenItEnds() {
        val r = Rig()
        val turn = r.telemetry.voiceTurn()
        turn.start()
        r.clock.now = 800
        turn.result()
        turn.inserted(false)
        val item = items(r.sent.single()).getJSONObject(0)
        assertEquals("voice", item.getString("kind"))
        assertEquals("insert", item.getJSONArray("stages").getString(2))
    }

    @Test fun voiceTurnWithGateOffIsNotSent() {
        val r = Rig()
        r.consent = false
        val turn = r.telemetry.voiceTurn()
        turn.start(); turn.result(); turn.inserted(false)
        assertTrue(r.sent.isEmpty())
    }
}
