package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executor

class QualityActionsTest {
    private val clock = FakeQualityClock()
    private val items = mutableListOf<JSONObject>()
    private val q = QualityTelemetry({ true }, { true }, { true }, "full", "1.2.7", clock,
        MemoryQualityStore(), { body ->
            val batch = JSONObject(body).getJSONArray("items")
            repeat(batch.length()) { items += batch.getJSONObject(it) }
            true
        }, worker = Executor { it.run() }, aggregateOnly = true, model = "Pixel 8", network = { "wifi" })

    @Test fun actionsAcrossBatches() {
        q.inputStarted(false)
        q.typed("private")
        clock.now = 239
        q.deleted(4, word = true)
        clock.now = 400
        q.typed("a")
        q.autoApplied()
        q.autoReversed()
        repeat(255) { q.deleted(1) }
        clock.now = 5000
        q.swipeAttempt()
        q.inputEnded()
        assertTrue(items.size >= 3)
        val actions = items.flatMap {
            val a = it.getJSONArray("actions")
            assertTrue(a.length() <= 128)
            (0 until a.length()).map(a::getJSONObject)
        }
        assertEquals(255, actions.count { it.getString("kind") == "delete" })
        assertEquals("delete_word", actions.first().getString("kind"))
        assertEquals(200, actions.first().getInt("at_ms"))
        assertEquals(listOf("rewrite","auto_apply","auto_undo"), actions.drop(1).take(3).map { it.getString("kind") })
        assertEquals("switch", actions.last().getString("kind"))
        assertEquals("swipe", actions.last().getString("target"))
        assertEquals(400, items.sumOf { it.getInt("work_ms") })
        assertTrue(items.all { it.getString("network_type") == "wifi" && it.getString("model") == "Pixel 8" })
        assertFalse(items.toString().contains("private"))
    }

    @Test fun attemptedAndStaleResultsAreNotDeleteSources() {
        q.inputStarted(false)
        q.voiceTurn().apply { start(); failed() }
        q.deleted(1)
        q.swipeAttempt()
        q.swipeInserted(4)
        clock.now = 30000
        q.deleted(1)
        q.voiceInserted("ok")
        q.deleted(1)
        q.deleted(1)
        q.typed("x")
        q.inputEnded()
        val a = items.last().getJSONArray("actions")
        val actions = (0 until a.length()).map(a::getJSONObject)
        assertEquals(listOf("other","other","voice","other"), actions.filter { it.getString("kind") == "delete" }.map { it.getString("source") })
        assertEquals("voice", actions.single { it.getString("kind") == "rewrite" }.getString("source"))
    }

    @Test fun undoIsNotARewrite() {
        q.inputStarted(false)
        q.typed("x")
        q.autoApplied()
        q.deleted(1)
        q.autoReversed()
        q.typed("z")
        q.inputEnded()
        val a = items.single().getJSONArray("actions")
        assertEquals(listOf("auto_apply", "delete", "auto_undo"), (0 until a.length()).map { a.getJSONObject(it).getString("kind") })
        assertEquals(0, items.single().getInt("rewrites"))
        assertEquals(0, items.single().optInt("quick_fixes"))
    }

    @Test fun noCrossFieldHistory() {
        q.inputStarted(true)
        q.deleted(1)
        q.inputStarted(false)
        q.typed("a")
        q.fieldTurnedSensitive()
        q.inputStarted(false)
        q.pasted("hello")
        q.inputEnded()
        assertEquals(0, items.single().getJSONArray("actions").length())
        for (model in listOf("127.0.0.1","12345","xx1234567","bad@model")) assertEquals("unknown", QualityJson.cleanModel(model))
    }

    @Test fun explicitVoiceReturnNeedsNoFirstCharacterAndDoesNotDoubleCount() {
        q.inputStarted(false)
        q.returnToKeys()
        q.typed("a")
        q.inputEnded()
        val events = items.single().getJSONArray("actions")
        assertEquals(1, events.length())
        assertEquals("voice", events.getJSONObject(0).getString("source"))
        assertEquals("manual", events.getJSONObject(0).getString("target"))
        assertEquals(0, items.single().getInt("voice_manual"))
    }

    @Test fun confirmedStripUndoSurvivesIdleAndSensitiveFieldsStaySilent() {
        q.inputStarted(true)
        q.returnToKeys()
        q.confirmedRestore()
        q.inputStarted(false)
        q.autoApplied()
        clock.now = 70000
        q.confirmedRestore()
        q.inputEnded()
        assertEquals(2, items.size)
        assertEquals(1, items.last().getInt("auto_reversed"))
        assertEquals("auto_undo", items.last().getJSONArray("actions").getJSONObject(0).getString("kind"))
    }
}
