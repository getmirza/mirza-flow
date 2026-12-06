package app.getmirza.qalam

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityJsonTest {
    private val secret = "secret-text"

    private fun busyTypingPeriod(): QualitySummary {
        val clock = FakeQualityClock()
        val a = QualityAccumulator(clock, QualityConfig.KEYBOARD_FULL, "1.0.37") { uuidOf(1) }
        a.typed("سلام $secret")
        clock.now = 300; a.deleted(2)
        clock.now = 400; a.swipeAttempt()
        a.swipeInserted(4)
        clock.now = 500; a.swipePickedOther()
        a.pasted(secret)
        a.voiceInserted(secret)
        a.mirzaEditorWordRewrite(secret, secret)
        clock.now = 900; a.caretMoved()
        return a.flush()!!
    }

    @Test fun typingItemHasOnlyAllowedKeysAndNoTextValues() {
        val obj = JSONObject(QualityJson.serialise(busyTypingPeriod())!!)
        val keys = obj.keys().asSequence().toSet()
        assertTrue("keys outside the allow-list: ${keys - QualityJson.ALLOWED_KEYS}", QualityJson.ALLOWED_KEYS.containsAll(keys))
        for (k in keys) {
            val v = obj.get(k)
            if (v is String) assertTrue("unexpected text value for $k", k in setOf("id", "kind", "platform", "keyboard", "app_version"))
            assertFalse("$k is an array", v is JSONArray)
        }
        assertFalse(obj.toString().contains(secret))
        assertEquals("typing", obj.getString("kind"))
        assertEquals(true, obj.getBoolean("swipe_supported"))
    }

    @Test fun voiceItemHasOnlyAllowedKeys() {
        val s = QualitySummary(
            kind = "voice", id = uuidOf(2), keyboard = QualityConfig.KEYBOARD_VOICE, appVersion = "1.0.37", windowMs = 900,
            counts = mapOf("result_ms" to 800L), turn = uuidOf(3), stages = listOf("start", "result", "insert"),
        )
        val json = QualityJson.serialise(s)!!
        val obj = JSONObject(json)
        assertTrue(QualityJson.ALLOWED_KEYS.containsAll(obj.keys().asSequence().toSet()))
        assertEquals(listOf("start", "result", "insert"), (0 until obj.getJSONArray("stages").length()).map { obj.getJSONArray("stages").getString(it) })
        assertFalse(obj.has("change_pct_bucket"))
    }

    @Test fun secretTextFedIntoEveryStringSlotNeverReachesTheJson() {
        val candidates = listOf(secret, "$secret 0912", "x $secret", "$secret\n", "")
        for (c in candidates) {
            val typing = QualitySummary(
                kind = "typing", id = uuidOf(4), keyboard = QualityConfig.KEYBOARD_FULL, appVersion = "1.0", windowMs = 10,
                counts = mapOf("typed_chars" to 3L, c to 1L), flags = mapOf(c to true),
            )
            val voice = QualitySummary(
                kind = "voice", id = uuidOf(5), keyboard = QualityConfig.KEYBOARD_VOICE, appVersion = "1.0", windowMs = 10,
                turn = uuidOf(6), stages = listOf("start", c), changePctBucket = c,
            )
            val variants = listOf(
                typing.copy(appVersion = c), typing.copy(id = c), typing.copy(keyboard = c), typing.copy(kind = c),
                voice.copy(turn = c), voice.copy(changePctBucket = c), voice.copy(id = c), voice.copy(appVersion = c),
                voice.copy(stages = listOf(c)), voice.copy(keyboard = c), typing,
            )
            for (s in variants) {
                val json = QualityJson.serialise(s)
                assertTrue("secret in $json", json == null || !json.contains(secret))
            }
        }
    }

    @Test fun appVersionAcceptsOnlyVersionForms() {
        val base = QualitySummary(
            kind = "voice", id = uuidOf(9), keyboard = QualityConfig.KEYBOARD_VOICE, appVersion = "1.0",
            windowMs = 1, turn = uuidOf(10), stages = listOf("start", "insert"),
        )
        assertNotNull(QualityJson.serialise(base.copy(appVersion = "1.0.37-alpha80")))
        assertNotNull(QualityJson.serialise(base.copy(appVersion = "0.9.50")))
        assertNull(QualityJson.serialise(base.copy(appVersion = "secret-text")))
        assertNull(QualityJson.serialise(base.copy(appVersion = "1.0 secret")))
    }

    @Test fun buildVersionsWithAShortSuffixAreAccepted() {
        val base = QualitySummary(
            kind = "voice", id = uuidOf(11), keyboard = QualityConfig.KEYBOARD_VOICE, appVersion = "1.0",
            windowMs = 1, turn = uuidOf(12), stages = listOf("start", "insert"),
        )
        assertNotNull(QualityJson.serialise(base.copy(appVersion = "1.0.37-alpha80-lmtest")))
        assertNull(QualityJson.serialise(base.copy(appVersion = "1.0.37-lmtest-secret-text-here-now")))
        assertNull(QualityJson.serialise(base.copy(appVersion = "1.0.37-alpha80-lmtest-extra")))
    }

    @Test fun windowLongerThanADayFailsClosedAndTheBoundIsAccepted() {
        val base = QualitySummary(
            kind = "typing", id = uuidOf(13), keyboard = QualityConfig.KEYBOARD_FULL, appVersion = "1.0.37",
            windowMs = 0, counts = mapOf("typed_chars" to 1L),
        )
        assertNull(QualityJson.serialise(base.copy(windowMs = 86_400_001)))
        assertNotNull(QualityJson.serialise(base.copy(windowMs = 86_400_000)))
        assertNull(QualityJson.serialise(base.copy(counts = mapOf("typed_chars" to 1_000_001L))))
    }

    @Test fun invalidSlotsFailClosed() {
        val base = QualitySummary(
            kind = "voice", id = uuidOf(7), keyboard = QualityConfig.KEYBOARD_VOICE, appVersion = "1.0",
            windowMs = 1, turn = uuidOf(8), stages = listOf("start", "insert"),
        )
        assertNull(QualityJson.serialise(base.copy(stages = listOf("start", "secret-text"))))
        assertNull(QualityJson.serialise(base.copy(changePctBucket = "secret-text")))
        assertNull(QualityJson.serialise(base.copy(turn = null)))
        assertNotNull(QualityJson.serialise(base))
    }
}
