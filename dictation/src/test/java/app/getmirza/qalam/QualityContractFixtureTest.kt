package app.getmirza.qalam

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.Executor

/**
 * Contract fixtures for keyboard quality telemetry (keyboard/QUALITY_TELEMETRY.md, schema v1). Synthetic data only.
 *
 * Each scenario drives the real [QualityTelemetry] with a fake clock, a fake sender and an in-memory store, and records
 * every POST body it would send. The committed bodies are src/test/resources/quality-fixtures/NN-name.json. The backend
 * test (ai-toolkit app/tests/unit/test_dictation_quality.py, which keeps copies in app/tests/unit/fixtures/quality/)
 * posts the same files to POST /dictation/quality.
 *
 * Compared as canonical JSON (sorted keys), not as text. To regenerate, run on uln:
 *   QUALITY_FIXTURES_OUT=<absolute dir> ./gradlew :dictation:testDebugUnitTest --tests 'app.getmirza.qalam.QualityContractFixtureTest'
 * With that variable set the test writes the files to the dir instead of comparing them. Then copy them to
 * dictation/src/test/resources/quality-fixtures/ and to the backend copies.
 */
class QualityContractFixtureTest {
    private class Post(val delivered: Boolean, val body: JSONObject)

    private class Rig(keyboard: String) {
        val clock = FakeQualityClock()
        val store = MemoryQualityStore()
        val posts = mutableListOf<Post>()
        var flagOn = true
        var consentOn = true
        var accept = true
        var detailOn = false
        private var ids = 0

        val t = QualityTelemetry(
            flagEnabled = { flagOn },
            consent = { consentOn },
            signedIn = { true },
            keyboard = keyboard,
            appVersion = APP_VERSION,
            clock = clock,
            store = store,
            send = { json -> posts += Post(accept, JSONObject(json)); accept },
            newId = { uuidOf(++ids) },
            detailConsent = { detailOn },
            traceId = { if (detailOn) uuidOf(900) else null },
            envProvider = { if (detailOn) FIXTURE_ENV else null },
            worker = Executor { it.run() },
        )

        fun at(ms: Long, block: QualityTelemetry.() -> Unit) {
            clock.now = ms
            t.block()
        }
    }

    @Test fun s01_typingPersianWithTwoDeletes() {
        val rig = fixture("01-typing-persian-deletes", "Typing 'سلام دنیا' (9 characters), then two backspaces.") {
            "سلام دنیا".forEachIndexed { i, c -> at(i * 300L) { typed(c.toString()) } }
            at(2700) { deleted(1) }
            at(3200) { deleted(1) }
            at(3200) { inputEnded() }
        }
        val typing = rig.posts.items().single()
        assertEquals("typing", typing.getString("kind"))
        typing.expectNumbers(
            "typed_chars" to 9, "deleted_chars" to 2, "active_ms" to 3200, "window_ms" to 3200,
            "long_pauses" to 0, "rewrites" to 0,
        )
        assertTrue(typing.getBoolean("swipe_supported"))
    }

    @Test fun s02_zwnjAndEmojiAreOneClusterEach() {
        // 7 Persian clusters (ZWNJ joins to the letter before it), then 4 clusters: skin tone, ZWJ family, flag, emoji.
        val clusters = listOf("م", "ی‌", "خ", "و", "ا", "ه", "م", "👍🏽", "👨‍👩‍👧", "🇮🇷", "🙂")
        val rig = fixture("02-zwnj-and-emoji", "Persian with ZWNJ, and emoji sequences: one cluster each.") {
            clusters.forEachIndexed { i, c -> at(i * 300L) { typed(c) } }
            at(3000) { inputEnded() }
        }
        rig.posts.items().single().expectNumbers("typed_chars" to 11, "active_ms" to 3000, "window_ms" to 3000)
    }

    @Test fun s03_rewriteAndSameWordInMirzaEditor() {
        val rig = fixture("03-rewrite", "Four letters deleted, then retyped within 3 s; then a same-word rewrite in Mirza's own editor.") {
            "سلام".forEachIndexed { i, c -> at(i * 300L) { typed(c.toString()) } }
            listOf(1200L, 1500L, 1800L, 2100L).forEach { ms -> at(ms) { deleted(1) } }
            "درود".forEachIndexed { i, c -> at(3600L + i * 300L) { typed(c.toString()) } }
            at(4500) { inputEnded() }
            at(5000) { typed("س") }
            at(5600) { mirzaEditorWordRewrite("سلام", "سلام") }
            at(5600) { inputEnded() }
        }
        val (rewrite, sameWord) = rig.posts.items()
        rewrite.expectNumbers("typed_chars" to 8, "deleted_chars" to 4, "active_ms" to 4500, "rewrites" to 1, "window_ms" to 4500)
        assertFalse(rewrite.getBoolean("rewrites_same_word_known"))
        sameWord.expectNumbers("typed_chars" to 1, "rewrites" to 0, "rewrites_same_word" to 1, "window_ms" to 600)
        assertTrue(sameWord.getBoolean("rewrites_same_word_known"))
    }

    @Test fun s04_swipeAccepted() {
        val rig = fixture("04-swipe-accepted", "Swipe, then three keys: kept (accepted).") {
            at(0) { swipeAttempt() }
            at(200) { swipeInserted(5) }
            at(500) { typed("ب") }
            at(800) { typed("ا") }
            at(1100) { typed("ز") }
            at(1100) { inputEnded() }
        }
        rig.posts.items().single().expectNumbers(
            "typed_chars" to 3, "active_ms" to 600, "swipe_chars" to 5, "swipe_attempts" to 1, "swipe_inserted" to 1,
            "swipe_accepted" to 1, "swipe_corrected" to 0, "swipe_deleted" to 0, "swipe_unknown" to 0, "window_ms" to 1100,
        )
    }

    @Test fun s05_swipeCorrected() {
        val rig = fixture("05-swipe-corrected", "Swipe, then another suggestion picked within 5 s: corrected.") {
            at(0) { swipeAttempt() }
            at(200) { swipeInserted(4) }
            at(1500) { swipePickedOther() }
            at(1500) { inputEnded() }
        }
        rig.posts.items().single().expectNumbers(
            "swipe_chars" to 4, "swipe_attempts" to 1, "swipe_inserted" to 1, "swipe_corrected" to 1,
            "swipe_accepted" to 0, "swipe_deleted" to 0, "swipe_unknown" to 0, "window_ms" to 1500,
        )
    }

    @Test fun s06_swipeDeletedByFirstBackspace() {
        val rig = fixture("06-swipe-deleted", "Swipe, then the first backspace removes the swiped word: deleted.") {
            at(0) { swipeAttempt() }
            at(200) { swipeInserted(4) }
            at(900) {
                swipeDeletedFirstBackspace()
                deleted(1)
            }
            at(900) { inputEnded() }
        }
        rig.posts.items().single().expectNumbers(
            "swipe_chars" to 4, "swipe_attempts" to 1, "swipe_inserted" to 1, "swipe_deleted" to 1,
            "swipe_accepted" to 0, "swipe_corrected" to 0, "swipe_unknown" to 0, "deleted_chars" to 1, "window_ms" to 900,
        )
    }

    @Test fun s07_swipeUnknownWhenKeyboardClosesFirst() {
        val rig = fixture("07-swipe-unknown", "Swipe, then keyboard closed before the window ends: unknown.") {
            at(0) { swipeAttempt() }
            at(200) { swipeInserted(3) }
            at(400) { inputEnded() }
        }
        rig.posts.items().single().expectNumbers(
            "swipe_chars" to 3, "swipe_attempts" to 1, "swipe_inserted" to 1, "swipe_unknown" to 1,
            "swipe_accepted" to 0, "swipe_corrected" to 0, "swipe_deleted" to 0, "window_ms" to 200,
        )
    }

    @Test fun s08_pasteAndVoiceInsertAreExcludedFromTypingSpeed() {
        val rig = fixture("08-paste-and-voice-excluded", "Typing, a long paste and a voice insert, then typing again.") {
            at(0) { typed("ا") }
            at(300) { typed("ب") }
            at(600) { typed("پ") }
            at(3600) { pasted("متن چسبانده شده") }
            at(3700) { voiceInserted("گفتار") }
            at(4000) { typed("ت") }
            at(4300) { typed("ث") }
            at(4300) { inputEnded() }
        }
        // The 3000 ms around the paste is a long pause, so it adds nothing to active_ms (900 = 600 + 300).
        rig.posts.items().single().expectNumbers(
            "typed_chars" to 5, "active_ms" to 900, "long_pauses" to 1, "paste_chars" to 15, "voice_chars" to 5,
            "window_ms" to 4300,
        )
    }

    @Test fun s09_dictationWithoutEdit() {
        val rig = fixture("09-dictation-no-edit", "Dictation turn, text inserted without edit (voice keyboard).", QualityConfig.KEYBOARD_VOICE) {
            val turn = t.voiceTurn()
            clock.now = 0
            turn.start()
            clock.now = 900
            turn.result()
            clock.now = 1200
            turn.inserted(edited = false)
        }
        rig.posts.items().single().expectVoice(listOf("start", "result", "insert"), windowMs = 1200, resultMs = 900, bucket = null)
    }

    @Test fun s10_dictationWithEditAndPercentBucket() {
        val dictated = "سلام دنیا"
        val inserted = "سلام دنیا."
        val bucket = VoiceTurn.changeBucket(dictated, inserted)
        assertEquals("11-30", bucket) // 1 changed character of 9 is 12 %
        val rig = fixture("10-dictation-edit-bucket", "Dictation, edited in Mirza's editor, inserted: change bucket 11-30.") {
            val turn = t.voiceTurn()
            clock.now = 0
            turn.start()
            clock.now = 900
            turn.result()
            clock.now = 1500
            turn.editEnter()
            clock.now = 2400
            turn.inserted(edited = true, changePctBucket = bucket)
        }
        rig.posts.items().single().expectVoice(
            listOf("start", "result", "edit_enter", "insert_edited"), windowMs = 2400, resultMs = 900, bucket = "11-30",
        )
    }

    @Test fun s11_dictationEditThenBackToTyping() {
        val rig = fixture("11-dictation-edit-back-to-typing", "Dictation, edit, back to typing, inserted edited text.") {
            val turn = t.voiceTurn()
            clock.now = 0
            turn.start()
            clock.now = 900
            turn.result()
            clock.now = 1500
            turn.editEnter()
            clock.now = 3000
            turn.backToTyping()
            clock.now = 4000
            turn.inserted(edited = true, changePctBucket = "31-60")
        }
        rig.posts.items().single().expectVoice(
            listOf("start", "result", "edit_enter", "back_to_typing", "insert_edited"), windowMs = 4000, resultMs = 900, bucket = "31-60",
        )
    }

    @Test fun s12_dictationExplicitCancel() {
        val rig = fixture("12-dictation-cancel", "Dictation, explicit cancel by the person (voice keyboard).", QualityConfig.KEYBOARD_VOICE) {
            val turn = t.voiceTurn()
            clock.now = 0
            turn.start()
            clock.now = 900
            turn.result()
            clock.now = 1000
            turn.cancel()
        }
        rig.posts.items().single().expectVoice(listOf("start", "result", "cancel"), windowMs = 1000, resultMs = 900, bucket = null)
    }

    @Test fun s13_dictationEndUnknown() {
        val rig = fixture("13-dictation-end-unknown", "Turn ended with no insert and no cancel: end_unknown, never cancel.", QualityConfig.KEYBOARD_VOICE) {
            val a = t.voiceTurn()
            clock.now = 0
            a.start()
            clock.now = 900
            a.result()
            clock.now = 2000
            a.endUnknown()
            val b = t.voiceTurn()
            clock.now = 5000
            b.start()
            clock.now = 6000
            b.endUnknown()
        }
        val (withResult, withoutResult) = rig.posts.items()
        withResult.expectVoice(listOf("start", "result", "end_unknown"), windowMs = 2000, resultMs = 900, bucket = null)
        withoutResult.expectVoice(listOf("start", "end_unknown"), windowMs = 1000, resultMs = null, bucket = null)
    }

    @Test fun s14_sensitiveFieldSendsNothing() {
        val rig = fixture("14-password-field-no-items", "Password field: nothing counted or sent. A field that turns sensitive mid-period discards that period.") {
            at(0) { inputStarted(sensitive = true) }
            "secret".forEachIndexed { i, c -> at(300L + i * 300L) { typed(c.toString()) } }
            at(2400) { deleted(1) }
            at(2700) { inputEnded() }
            val turn = t.voiceTurn()
            clock.now = 3000
            turn.start()
            clock.now = 3500
            turn.result()
            clock.now = 3800
            turn.inserted(edited = false)
            at(4000) { inputStarted(sensitive = false) }
            at(4000) { typed("س") }
            at(4300) { typed("ل") }
            at(4300) { fieldTurnedSensitive() }
            at(4600) { typed("م") }
            at(4600) { inputEnded() }
        }
        assertTrue(rig.posts.isEmpty())
        assertNull(rig.store.text)
    }

    @Test fun s15_consentOffSendsNothing() {
        val rig = fixture("15-consent-off-no-items", "Mirza quality switch off: nothing counted or sent.") {
            consentOn = false
            at(0) { typed("س") }
            at(300) { deleted(1) }
            at(600) { inputEnded() }
            val turn = t.voiceTurn()
            clock.now = 900
            turn.start()
            clock.now = 1200
            turn.inserted(edited = false)
        }
        assertTrue(rig.posts.isEmpty())
        assertNull(rig.store.text)
    }

    @Test fun s16_flagOffSendsNothing() {
        val rig = fixture("16-flag-off-no-items", "Build flag off: no telemetry object, nothing counted or sent.") {
            flagOn = false
            at(0) { typed("س") }
            at(300) { deleted(1) }
            at(600) { inputEnded() }
            val turn = t.voiceTurn()
            clock.now = 900
            turn.start()
            clock.now = 1200
            turn.inserted(edited = false)
        }
        assertTrue(rig.posts.isEmpty())
        assertNull(rig.store.text)
    }

    @Test fun s17_offlineThenResendKeepsIds() {
        val rig = fixture("17-offline-resend", "Offline: the first POST fails and is not delivered. The resend (after the backoff) carries the same ids.") {
            accept = false
            "سلام".forEachIndexed { i, c -> at(i * 300L) { typed(c.toString()) } }
            at(900) { inputEnded() }
            accept = true
            "دنیا".forEachIndexed { i, c -> at(31_000L + i * 300L) { typed(c.toString()) } }
            at(31_900) { inputEnded() }
        }
        val (failed, resent) = rig.posts
        assertFalse(failed.delivered)
        assertTrue(resent.delivered)
        fun typingOf(body: JSONObject) = body.getJSONArray("items").let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.filter { it.getString("kind") == "typing" }
        }
        val firstItem = typingOf(failed.body).single()
        val resendTyping = typingOf(resent.body)
        assertEquals(2, resendTyping.size)
        assertEquals(canonical(firstItem), canonical(resendTyping[0]))
        assertEquals(4L, firstItem.getLong("typed_chars"))
        assertEquals(4L, resendTyping[1].getLong("typed_chars"))
        // The first period's trace is resent with the same id as well.
        val traceIds = resent.body.getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
            .filter { it.getString("kind") == "trace" }.map { it.getString("id") }
        assertEquals(traceIds.distinct(), traceIds)
        assertEquals(2, traceIds.size)
    }

    @Test fun s18_editTwiceStillOneStageEach() {
        val rig = fixture("18-dictation-edit-twice", "Edit, back to typing, edit again, back to typing, insert: each stage at most once.") {
            val turn = t.voiceTurn()
            clock.now = 0
            turn.start()
            clock.now = 900
            turn.result()
            clock.now = 1000
            turn.editEnter()
            clock.now = 2000
            turn.backToTyping()
            clock.now = 3000
            turn.editEnter()
            clock.now = 4000
            turn.backToTyping()
            clock.now = 4500
            turn.inserted(edited = true, changePctBucket = "11-30")
        }
        rig.posts.items().single().expectVoice(
            listOf("start", "result", "edit_enter", "back_to_typing", "insert_edited"), windowMs = 4500, resultMs = 900, bucket = "11-30",
        )
    }

    @Test fun s19_detailedTraceWithKeysOffsetsAndACorrection() {
        val rig = fixture("19-detailed-trace", "Box ticked, plain field: keys with offsets, a transposition fixed, an e-mail typed and deleted (text dropped).") {
            detailOn = true
            at(0) { inputStarted(false, "text", "fa") }
            var ms = 0L
            fun key(label: String, dx: Int?, dy: Int?) { ms += 250; at(ms) { keyTap(label, dx, dy); typed(label) } }
            fun back() { ms += 250; at(ms) { keyTap("backspace", null, null); deleted(1) } }
            "teh".forEachIndexed { i, c -> key(c.toString(), if (i == 1) 80 else 5 * i, -3) }
            back(); back()
            key("h", 10, 0); key("e", -10, 0)
            ms += 250; at(ms) { keyTap("space", 0, 0); typed(" ") }
            "me@x.ir".forEach { key(it.toString(), 0, 0) }
            repeat(7) { back() }
            ms += 4000; at(ms) { keyLatency(90) }
            at(ms) { inputEnded() }
        }
        val trace = rig.posts.allItems().single { it.getString("kind") == "keytrace" }
        assertEquals(2, trace.getInt("schema"))
        assertEquals(uuidOf(900), trace.getString("anon"))
        val episodes = trace.getJSONArray("episodes")
        assertEquals(2, episodes.length())
        assertEquals("transposition", episodes.getJSONObject(0).getString("et"))
        assertEquals("eh", episodes.getJSONObject(0).getString("w"))
        assertTrue(episodes.getJSONObject(1).getBoolean("td"))
        assertFalse(episodes.getJSONObject(1).has("w"))
        assertFalse("the e-mail text is nowhere in the item", trace.toString().contains("me@x") || trace.toString().contains("x.ir"))
    }

    @Test fun s21_detailedTraceWithHostEnvAndStruggle() {
        val rig = fixture("21-detailed-trace-host-env-struggle", "Box ticked, in Bale: env block, host category with package, an emoji search that fails, a language toggled three times, a dictation redone.") {
            detailOn = true
            at(0) { inputStarted(false, "message", "fa", "ir.nasim") }
            var ms = 0L
            fun key(label: String) { ms += 250; at(ms) { keyTap(label, 0, 0); typed(label) } }
            fun ui(name: String, gap: Long = 600) { ms += gap; at(ms) { uiAction(name) } }
            key("س"); key("ل")
            ui("emoji_open"); ui("emoji_tab"); ui("emoji_tab"); ui("emoji_tab"); ui("emoji_close")
            ui("lang_switch", 1500); ui("lang_switch", 1500); ui("lang_switch", 1500)
            ui("voice_start"); ui("voice_cancel"); ui("voice_start", 2000)
            at(ms) { inputEnded() }
        }
        val trace = rig.posts.allItems().single { it.getString("kind") == "keytrace" }
        assertEquals("bale", trace.getJSONObject("host").getString("cat"))
        assertEquals("ir.nasim", trace.getJSONObject("host").getString("pkg"))
        assertEquals("samsung", trace.getJSONObject("env").getString("maker"))
        val sig = trace.getJSONObject("ui").getJSONObject("sig")
        assertEquals(1, sig.getInt("emoji_not_found")); assertEquals(1, sig.getInt("lang_toggle_repeat"))
        assertEquals(1, sig.getInt("voice_cancel")); assertEquals(1, sig.getInt("voice_redo"))
    }

    @Test fun s20_detailBoxTickedInAPasswordFieldSendsNothingDetailed() {
        val rig = fixture("20-detail-refused-field-no-items", "Box ticked, but the field is refused (password, e-mail, number, search): no detailed item.") {
            detailOn = true
            at(0) { inputStarted(false, null, "fa") }
            "abc".forEachIndexed { i, c -> at(200L * (i + 1)) { keyTap(c.toString(), 0, 0); typed(c.toString()) } }
            at(1000) { inputEnded() }
        }
        assertTrue(rig.posts.allItems().none { it.getString("kind") == "keytrace" })
    }

    /** Runs one scenario, writes or compares its fixture, checks the wire contract, and returns the rig. */
    private fun fixture(
        name: String,
        description: String,
        keyboard: String = QualityConfig.KEYBOARD_FULL,
        run: Rig.() -> Unit,
    ): Rig {
        val rig = Rig(keyboard).apply(run)
        rig.posts.forEach { assertContract(it.body) }
        val doc = JSONObject()
            .put("scenario", name)
            .put("description", description)
            .put("regenerate", REGENERATE)
            .put("posts", JSONArray(rig.posts.map { JSONObject().put("delivered", it.delivered).put("body", it.body) }))
        val text = canonical(doc)
        val out = System.getenv("QUALITY_FIXTURES_OUT")
        if (!out.isNullOrBlank()) {
            File(out).mkdirs()
            File(out, "$name.json").writeText(text + "\n")
        } else {
            val stream = javaClass.getResourceAsStream("/quality-fixtures/$name.json")
                ?: error("missing fixture $name: regenerate it, see the class comment")
            val committed = stream.bufferedReader().use { it.readText() }
            assertEquals("fixture $name drifted: regenerate it, see the class comment", canonical(JSONObject(committed)), text)
        }
        return rig
    }

    private fun assertContract(body: JSONObject) {
        assertEquals(setOf("items"), keysOf(body))
        val items = body.getJSONArray("items")
        assertTrue("1 to 20 items", items.length() in 1..20)
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            val keys = keysOf(item)
            assertTrue("keys outside the allow-list: ${keys - QualityJson.ALLOWED_KEYS}", QualityJson.ALLOWED_KEYS.containsAll(keys))
            assertTrue("identifying key sent: ${keys.intersect(FORBIDDEN)}", keys.intersect(FORBIDDEN).isEmpty())
            if (item.getString("kind") == "voice") {
                val stages = stagesOf(item)
                assertEquals("stages are unique", stages.distinct(), stages)
            }
        }
    }

    /** Delivered typing and voice items. The behaviour traces are in the fixtures too, but the scenarios assert on these. */
    private fun List<Post>.items(): List<JSONObject> = allItems().filter { it.getString("kind") != "trace" && it.getString("kind") != "keytrace" }

    private fun List<Post>.allItems(): List<JSONObject> = filter { it.delivered }.flatMap { post ->
        val arr = post.body.getJSONArray("items")
        (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private fun JSONObject.expectNumbers(vararg pairs: Pair<String, Number>) {
        for ((key, value) in pairs) assertEquals(key, value.toLong(), getLong(key))
    }

    private fun JSONObject.expectVoice(stages: List<String>, windowMs: Long, resultMs: Long?, bucket: String?) {
        assertEquals("voice", getString("kind"))
        assertEquals(stages, stagesOf(this))
        assertEquals("window_ms", windowMs, getLong("window_ms"))
        assertEquals("result_ms", resultMs, if (has("result_ms")) getLong("result_ms") else null)
        assertEquals("change_pct_bucket", bucket, if (has("change_pct_bucket")) getString("change_pct_bucket") else null)
    }

    private fun keysOf(o: JSONObject): Set<String> = o.keys().asSequence().toSet()

    private fun stagesOf(item: JSONObject): List<String> {
        val arr = item.getJSONArray("stages")
        return (0 until arr.length()).map { arr.getString(it) }
    }

    /** Canonical JSON: sorted keys, two-space indent. Used for the files and for comparing them. */
    private fun canonical(value: Any?, indent: String = ""): String {
        val inner = "$indent  "
        return when (value) {
            is JSONObject -> if (value.length() == 0) "{}" else keysOf(value).sorted()
                .joinToString(",\n", "{\n", "\n$indent}") { "$inner${JSONObject.quote(it)}: ${canonical(value.get(it), inner)}" }
            is JSONArray -> if (value.length() == 0) "[]" else (0 until value.length())
                .joinToString(",\n", "[\n", "\n$indent]") { "$inner${canonical(value.get(it), inner)}" }
            is String -> JSONObject.quote(value)
            null, JSONObject.NULL -> "null"
            else -> value.toString()
        }
    }

    private companion object {
    val FIXTURE_ENV = TraceEnvRules.clean(
        TraceEnv(
            maker = "samsung", model = "SM-A546E", sdk = 34, os = "14", widthDp = 411, heightDp = 914, densityDpi = 420, locale = "fa-IR", build = 131,
            settings = mapOf("layout" to "persian_full", "theme" to "dark", "dark" to true, "digits" to "persian", "key_font" to 100, "height" to 100,
                "number_row" to true, "borders" to false, "vibrate_ms" to 20, "sound" to false, "offline_model" to true, "langs" to "en-fa", "suggestions" to true, "swipe" to true),
            imes = listOf("com.google.android.inputmethod.latin", "com.samsung.android.honeyboard"),
        ),
    )

        const val APP_VERSION = "1.0.37"
        const val REGENERATE =
            "QualityContractFixtureTest (dictation module). Regenerate on uln: QUALITY_FIXTURES_OUT=<dir> " +
                "./gradlew :dictation:testDebugUnitTest --tests 'app.getmirza.qalam.QualityContractFixtureTest'; " +
                "then copy to dictation/src/test/resources/quality-fixtures/ and ai-toolkit app/tests/unit/fixtures/quality/."
        val FORBIDDEN = setOf(
            "text", "word", "app", "package", "user_id", "hash", "ip_address", "device_id", "clipboard",
            "key_codes", "swipe_path", "result_text",
        )
    }
}
