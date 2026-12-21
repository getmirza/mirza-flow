package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executor

class QualityIntelligenceTest {
    @Test fun aggregateOnlyAndFieldScoped() {
        val bodies = mutableListOf<String>()
        val clock = FakeQualityClock()
        val q = QualityTelemetry({ true }, { true }, { true }, "full", "1.2.7", clock,
            MemoryQualityStore(), { bodies.add(it) }, worker = Executor { it.run() }, aggregateOnly = true)
        q.inputStarted(false, lang = "fa")
        q.voiceTurn().apply { start(); failed() }
        q.typed("private")
        q.autoApplied()
        q.autoReversed()
        q.autoReversed()
        q.swipeAttempt()
        clock.now = 150
        q.swipeInserted(3)
        repeat(5) { q.deleted(1) }
        val late = q.voiceTurn().apply { start() }
        q.inputEnded()
        q.inputStarted(false)
        late.cancel()
        q.inputEnded()
        assertEquals(2, bodies.size)
        System.getenv("QUALITY_FIXTURE_DIR")?.let { dir ->
            bodies.forEachIndexed { index, body -> java.io.File(dir, "android-$index.json").writeText(body) }
        }
        assertFalse(bodies.joinToString().contains("private"))
        val items = bodies.map { JSONObject(it).getJSONArray("items").also { a -> assertEquals(1, a.length()) }.getJSONObject(0) }
        assertEquals(items.first().getString("session_id"), items.last().getString("session_id"))
        val typing = items.last()
        assertEquals(3, typing.getInt("schema"))
        assertEquals(150, typing.getInt("swipe_ms"))
        for (key in listOf("auto_applied", "auto_reversed", "delete_bursts", "voice_manual")) assertEquals(key, 1, typing.getInt(key))
    }

    @Test fun debugIsLocalAndExpires() {
        val clock = FakeQualityClock()
        val q = QualityTelemetry({ true }, { false }, { false }, "full", "1.2.7", clock,
            MemoryQualityStore(), { error("must stay local") }, worker = Executor { it.run() }, aggregateOnly = true)
        q.inputStarted(false)
        q.typed("before")
        q.setDebug(true)
        q.typed("a")
        q.inputEnded()
        assertTrue(q.debugReport().contains("typed_chars: 1"))
        clock.now = 300_000
        assertEquals("", q.debugReport())
        q.setDebug(true)
        q.inputStarted(true)
        q.typed("secret")
        assertEquals("", q.debugReport())
    }

    @Test fun sensitiveHintsOverrideTextClass() {
        assertFalse(QualityFieldGate.safeText(1, "Enter CAPTCHA"))
        assertFalse(QualityFieldGate.safeText(1, "رمز یکبار مصرف"))
        assertFalse(QualityFieldGate.safeText(129, null))
        assertTrue(QualityFieldGate.safeText(1, null))
    }
}
