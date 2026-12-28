package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executor

/** The detailed keyboard trace (docs/KEYBOARD_TRACE_V2_2026-12.md): scrubbing, field gate, episodes, gates, size cap. */
class KeyTraceTest {
    private val clock = FakeQualityClock()
    private var ids = 0
    private val anon = uuidOf(900)

    private fun acc(anonId: String? = anon) =
        KeyTraceAccumulator(clock, QualityConfig.KEYBOARD_FULL, "1.0.37", { uuidOf(++ids) }, { anonId }).also { it.context("fa", "text") }

    /** A letter key press: the tap (with a centred touch unless given) and the character it typed. */
    private fun KeyTraceAccumulator.press(c: String, dx: Int? = 0, dy: Int? = 0) {
        clock.now += 200
        keyTap(c, dx, dy)
        typed(c)
    }

    private fun KeyTraceAccumulator.back(times: Int = 1, gap: Long = 200) = repeat(times) {
        clock.now += gap
        keyTap("backspace", null, null)
        deleted(1)
    }

    // ---- scrubbing -------------------------------------------------------------------------------------------------

    @Test fun scrubberMasksDigitsInEveryScript() {
        assertEquals("ساعت #:##", TraceScrubber.scrub("ساعت 5:30"))
        assertEquals("ساعت #:##", TraceScrubber.scrub("ساعت ۵:۳۰"))
        assertEquals("ساعت #:##", TraceScrubber.scrub("ساعت ٥:٣٠"))
        assertEquals("room ##", TraceScrubber.scrub("room 12"))
    }

    @Test fun scrubberDropsEmailsLinksPhonesAndCodes() {
        for (bad in listOf(
            "mahdi@example.com", "برای من به a@b.c بنویس", "https://example.com/x", "www.example.com", "example.com",
            "سایت mirza.ir", "09123456789", "۰۹۱۲۳۴۵۶۷۸۹", "0912-345-6789", "6037 9912 3456 7890", "@mahdi_k", "ab12cd34ef56gh78", "x".repeat(30),
            "رمزم 12345 است",
        )) assertNull("must not leave the phone: $bad", TraceScrubber.scrub(bad))
    }

    @Test fun scrubberKeepsShortPhrasesAndNeverCuts() {
        assertEquals("سلام دنیا", TraceScrubber.scrub("سلام دنیا"))
        assertEquals("می‌خواهم", TraceScrubber.scrub("می‌خواهم"))
        assertNull("a long text is dropped, not cut", TraceScrubber.scrub("الف ".repeat(21)))
        assertNull(TraceScrubber.scrub(""))
    }

    // ---- field gate ------------------------------------------------------------------------------------------------

    @Test fun onlyPlainAndMessageTextFieldsAreAllowed() {
        assertEquals("text", TraceFieldGate.fieldClass(0x00000001, 0))
        assertEquals("text", TraceFieldGate.fieldClass(0x00000001 or 0x00020000, 0x00000006)) // multi-line, action send
        assertEquals("message", TraceFieldGate.fieldClass(0x00000041, 0))
        assertEquals("message", TraceFieldGate.fieldClass(0x00000051, 0))
        assertEquals("web", TraceFieldGate.fieldClass(0x000000a1, 0))
    }

    @Test fun passwordEmailUrlNumberPhoneSearchAndSensitiveFieldsAreRefused() {
        val refused = mapOf(
            "password" to (0x81 to 0), "visible password" to (0x91 to 0), "web password" to (0xe1 to 0),
            "email" to (0x21 to 0), "web email" to (0xd1 to 0), "url" to (0x11 to 0), "person name" to (0x61 to 0),
            "address" to (0x71 to 0), "email subject" to (0x31 to 0), "filter" to (0xb1 to 0),
            "number" to (0x2 to 0), "phone" to (0x3 to 0), "date" to (0x4 to 0), "no class" to (0x0 to 0),
            "no suggestions" to (0x80001 to 0),
            "search action" to (0x1 to 0x3), "go action" to (0x1 to 0x2),
            "no personalised learning" to (0x1 to 0x01000000),
        )
        for ((name, v) in refused) assertNull("$name must record nothing", TraceFieldGate.fieldClass(v.first, v.second))
        assertNull(TraceFieldGate.fieldClass(null, 0))
        assertNull(TraceFieldGate.fieldClass(1, null))
    }

    // ---- keys and offsets ------------------------------------------------------------------------------------------

    @Test fun keysAreTotalledWithOffsetsAndTheOrderIsNotKept() {
        val a = acc()
        a.press("س", dx = -10, dy = 4)
        a.press("س", dx = 20, dy = 0)
        a.press("ل", dx = 40, dy = -5)   // edge
        a.press("ا", dx = 80, dy = 0)    // outside its key
        clock.now += 200; a.keyTap("1", 0, 0); a.typed("1") // a digit key is stored as '#'
        val s = a.take()!!
        val by = s.keys.associateBy { it.k }
        assertEquals(2, by.getValue("س").n)
        assertEquals(5, by.getValue("س").dx)   // mean of -10 and 20
        assertEquals(2, by.getValue("س").dy)
        assertEquals(1, by.getValue("ل").edge)
        assertEquals(1, by.getValue("ا").out)
        assertEquals(1, by.getValue("#").n)
        assertNull("no key named after a digit", by["1"])
        assertEquals(5L, s.counts.getValue("taps"))
        // The summary has no field that could hold an order of taps.
        val json = JSONObject(QualityJson.serialise(s)!!)
        assertEquals(listOf("k", "n", "dx", "dy", "edge", "out", "bs", "miss", "gap").toSet(), json.getJSONArray("keys").getJSONObject(0).keys().asSequence().toSet())
    }

    @Test fun letterCaseIsFoldedSoOneKeyIsOneEntry() {
        val a = acc()
        a.press("A"); a.press("a")
        assertEquals(listOf("a"), a.take()!!.keys.map { it.k })
    }

    @Test fun aLetterBackspacedAtOnceIsBlamedAndBackspaceBurstsAreCounted() {
        val a = acc()
        a.press("ب"); a.back()
        a.press("پ"); a.press("ت")
        a.back(5, gap = 100)
        val s = a.take()!!
        assertEquals(1, s.keys.single { it.k == "ب" }.bs)
        assertEquals(0, s.keys.single { it.k == "پ" }.bs)
        assertEquals(1L, s.counts.getValue("bs_bursts"))
        assertEquals(5L, s.counts.getValue("bs_burst_max"))
        assertEquals(6L, s.counts.getValue("backspaces"))
    }

    @Test fun aTouchOutsideAKeyThenBackspaceThenRetryIsAMissedKeySuspect() {
        val a = acc()
        a.press("ر", dx = 90, dy = 10)
        a.back()
        a.press("ز")
        assertEquals(1L, a.take()!!.also { assertEquals(1, it.keys.single { k -> k.k == "ر" }.miss) }.counts.getValue("missed_suspects"))
        // Outside but not repaired: no suspect.
        a.press("ر", dx = 90, dy = 0); a.press("ز")
        assertEquals(0L, a.take()!!.counts.getValue("missed_suspects"))
    }

    @Test fun slowKeysAndSuggestionsAreCounted() {
        val a = acc()
        a.keyLatency(12); a.keyLatency(80); a.keyLatency(140)
        a.suggestionAccepted(); a.suggestionRejected(); a.suggestionRejected()
        val c = a.take()!!.counts
        assertEquals(2L, c.getValue("slow_keys"))
        assertEquals(140L, c.getValue("slow_max_ms"))
        assertEquals(1L, c.getValue("suggest_accepted"))
        assertEquals(2L, c.getValue("suggest_rejected"))
    }

    // ---- correction episodes ---------------------------------------------------------------------------------------

    private fun KeyTraceAccumulator.typeWord(word: String) = TraceScrubber.split(word).forEach { press(it) }

    @Test fun aTransposedPairIsOneEpisodeWithItsCost() {
        val a = acc()
        a.typeWord("teh"); a.back(2); a.typeWord("he")
        val e = a.take()!!.episodes.single()
        assertEquals("eh", e.w); assertEquals("he", e.f)
        assertEquals("transposition", e.et)
        assertEquals(2, e.del)
        assertEquals(4, e.cost) // two typed characters thrown away and two backspaces
        assertEquals(0, e.ov)
    }

    @Test fun aLeftOutLetterIsAnOmissionAndRetypedPrefixIsCounted() {
        val a = acc()
        a.typeWord("helo"); a.back(2); a.typeWord("llo")
        val e = a.take()!!.episodes.single()
        assertEquals("lo", e.w); assertEquals("llo", e.f)
        assertEquals("omission", e.et)
        assertEquals(1, e.ov) // the "l" was deleted and typed again unchanged
    }

    @Test fun substitutionAndExtraAreTold() {
        assertEquals("substitution", KeyTraceAccumulator.classify(listOf("a", "b"), listOf("a", "c")))
        assertEquals("extra", KeyTraceAccumulator.classify(listOf("a", "b", "b"), listOf("a", "b")))
        assertEquals("removed", KeyTraceAccumulator.classify(listOf("a"), emptyList()))
        assertEquals("same", KeyTraceAccumulator.classify(listOf("a"), listOf("a")))
        assertEquals("other", KeyTraceAccumulator.classify(listOf("a", "b", "c"), listOf("x", "y")))
    }

    @Test fun anEpisodeEndsAtTheSpaceAndTheNextWordIsNotPartOfIt() {
        val a = acc()
        a.typeWord("slom"); a.back(2); a.typeWord("am"); a.press(" "); a.typeWord("dunya")
        val s = a.take()!!
        assertEquals(1, s.episodes.size)
        assertEquals("om", s.episodes[0].w); assertEquals("am", s.episodes[0].f)
    }

    @Test fun aPhraseDeletedAndRewrittenKeepsItsText() {
        val a = acc()
        a.typeWord("سلام دنیا"); a.back(4); a.typeWord("جهان")
        val e = a.take()!!.episodes.single()
        assertEquals("دنیا", e.w)
        assertEquals("جهان", e.f)
        val b = acc()
        b.typeWord("hi mahdi"); b.back(5); b.press(" ")
        assertEquals("a delete that crossed no space keeps its word", "mahdi", b.take()!!.episodes.single().w)
    }

    @Test fun textTheTraceDidNotSeeTypedIsNeverGuessed() {
        val a = acc()
        a.back(3)
        val e = a.take()!!.episodes.single()
        assertNull(e.w); assertNull(e.f)
        assertEquals("unknown", e.et)
        assertEquals(3, e.del)
        assertEquals(3, e.cost)
    }

    @Test fun pastedOrDictatedTextIsNotMistakenForTypedText() {
        val a = acc()
        a.typeWord("ab"); a.textChangedElsewhere(voice = true); a.back(2)
        val s = a.take()!!
        assertNull(s.episodes.single().w)
        assertEquals(1L, s.counts.getValue("voice_inserts"))
    }

    @Test fun digitsInAnEpisodeAreMaskedAndAnEmailDropsTheTextButKeepsTheCost() {
        val a = acc()
        a.typeWord("ab12"); a.back(2); a.typeWord("13")
        val masked = a.take()!!.episodes.single()
        assertEquals("##", masked.w); assertEquals("##", masked.f)

        val b = acc()
        b.typeWord("me@x.com"); b.back(8); b.typeWord("hi")
        val dropped = b.take()!!.episodes.single()
        assertNull(dropped.w); assertNull(dropped.f)
        assertTrue(dropped.td)
        assertEquals(8, dropped.del)
        assertEquals(16, dropped.cost)
    }

    @Test fun aPauseEndsTheEpisodeAndEnterEndsWhatIsKnown() {
        val a = acc()
        a.typeWord("ab"); a.back(1)
        clock.now += 4_000
        a.typeWord("c")
        val s = a.take()!!
        assertEquals("b", s.episodes.single().w)
        assertNull("the later letter is not part of the episode", s.episodes.single().f)
        val b = acc()
        b.typeWord("ab"); clock.now += 100; b.keyTap("enter", null, null); b.back(1)
        assertNull("after Enter the deleted text is not known", b.take()!!.episodes.single().w)
    }

    // ---- gates, opt-in, opt-out ------------------------------------------------------------------------------------

    private class Rig(
        var detail: Boolean = false,
        var basic: Boolean = true,
        var flag: Boolean = true,
        val traceId: String? = uuidOf(900),
    ) {
        val clock = FakeQualityClock()
        val store = MemoryQualityStore()
        val sent = ArrayList<String>()
        private var ids = 0
        val t = QualityTelemetry(
            flagEnabled = { flag }, consent = { basic }, signedIn = { true },
            keyboard = QualityConfig.KEYBOARD_FULL, appVersion = "1.0.37", clock = clock, store = store,
            send = { sent.add(it); true }, newId = { uuidOf(++ids) }, worker = Executor { it.run() },
            detailConsent = { detail }, traceId = { if (detail) traceId else null },
        )

        fun typeAndFix() {
            "ab".forEach { clock.now += 200; t.keyTap(it.toString(), 0, 0); t.typed(it.toString()) }
            clock.now += 200; t.keyTap("backspace", null, null); t.deleted(1)
            clock.now += 200; t.keyTap("c", 0, 0); t.typed("c")
        }

        fun items(kind: String): List<JSONObject> = sent.flatMap {
            val arr = JSONObject(it).getJSONArray("items")
            (0 until arr.length()).map { i -> arr.getJSONObject(i) }
        }.filter { it.getString("kind") == kind }
    }

    @Test fun offByDefaultNothingIsRecordedOrSent() {
        val rig = Rig(detail = false)
        rig.t.inputStarted(false, "text", "fa")
        rig.typeAndFix()
        rig.t.inputEnded()
        assertTrue(rig.items("keytrace").isEmpty())
        assertFalse("not even a stored item", rig.store.text?.contains("keytrace") == true)
    }

    @Test fun tickedBoxInAPlainFieldSendsOneKeytraceWithoutAccountOrDevice() {
        val rig = Rig(detail = true)
        rig.t.inputStarted(false, "text", "fa")
        rig.typeAndFix()
        rig.t.inputEnded()
        val item = rig.items("keytrace").single()
        assertEquals(2, item.getInt("schema"))
        assertEquals(uuidOf(900), item.getString("anon"))
        assertEquals("fa", item.getString("lang")); assertEquals("text", item.getString("field"))
        assertEquals("b", item.getJSONArray("episodes").getJSONObject(0).getString("w"))
        assertTrue(QualityJson.ALLOWED_KEYS.containsAll(item.keys().asSequence().toSet()))
        for (forbidden in listOf("user", "user_id", "account", "device", "device_id", "ip", "package", "app")) assertFalse(forbidden, item.has(forbidden))
    }

    @Test fun aFieldTheGateRefusedRecordsNothingEvenWithTheBoxTicked() {
        val rig = Rig(detail = true)
        rig.t.inputStarted(false, null, "fa") // a password, e-mail, number or search field: the service passes no field class
        rig.typeAndFix()
        rig.t.inputEnded()
        assertTrue(rig.items("keytrace").isEmpty())
        // A sensitive field (private mode, no-learning) is refused even if a class were passed.
        rig.t.inputStarted(true, "text", "fa")
        rig.typeAndFix(); rig.t.inputEnded()
        assertTrue(rig.items("keytrace").isEmpty())
    }

    @Test fun aFieldThatTurnsSensitiveMidwayDiscardsWhatWasRecorded() {
        val rig = Rig(detail = true)
        rig.t.inputStarted(false, "text", "fa")
        rig.typeAndFix()
        rig.t.fieldTurnedSensitive()
        rig.typeAndFix()
        rig.t.inputEnded()
        assertTrue(rig.items("keytrace").isEmpty())
    }

    @Test fun untickingDropsMemoryAndTheWaitingDetailItemsButNotTheBasicOnes() {
        val rig = Rig(detail = true)
        // Offline: items stay in the outbox.
        val t = QualityTelemetry(
            flagEnabled = { true }, consent = { true }, signedIn = { true }, keyboard = QualityConfig.KEYBOARD_FULL,
            appVersion = "1.0.37", clock = rig.clock, store = rig.store, send = { false }, newId = { uuidOf(500 + ++ids) },
            worker = Executor { it.run() }, detailConsent = { rig.detail }, traceId = { uuidOf(900) },
        )
        t.inputStarted(false, "text", "fa")
        "ab".forEach { rig.clock.now += 200; t.keyTap(it.toString(), 0, 0); t.typed(it.toString()) }
        t.inputEnded()
        assertTrue(rig.store.text!!.contains("keytrace"))
        assertTrue(rig.store.text!!.contains("typing"))
        rig.detail = false
        t.setDetailConsent(false)
        assertFalse(rig.store.text!!.contains("keytrace"))
        assertTrue("the basic summary stays", rig.store.text!!.contains("typing"))
        // Memory too: what is typed after unticking is not recorded.
        t.inputStarted(false, "text", "fa")
        t.keyTap("x", 0, 0); t.typed("x"); t.inputEnded()
        assertFalse(rig.store.text!!.contains("keytrace"))
    }

    @Test fun noAnonymousIdMeansNothingIsSent() {
        val rig = Rig(detail = true, traceId = null)
        val t = QualityTelemetry(
            flagEnabled = { true }, consent = { true }, signedIn = { true }, keyboard = QualityConfig.KEYBOARD_FULL,
            appVersion = "1.0.37", clock = rig.clock, store = rig.store, send = { rig.sent.add(it); true },
            newId = { uuidOf(700) }, worker = Executor { it.run() }, detailConsent = { true }, traceId = { null },
        )
        t.inputStarted(false, "text", "fa"); t.keyTap("a", 0, 0); t.typed("a"); t.inputEnded()
        assertTrue(rig.items("keytrace").isEmpty())
    }

    @Test fun theBuildFlagOffKeepsEverythingOff() {
        val rig = Rig(detail = true, flag = false)
        rig.t.inputStarted(false, "text", "fa")
        rig.typeAndFix(); rig.t.inputEnded()
        assertTrue(rig.sent.isEmpty())
    }

    // ---- the random id ---------------------------------------------------------------------------------------------

    private class MemoryTraceStorage : TraceIdStorage {
        override var id: String? = null
        override var createdAtMs: Long = 0L
    }

    @Test fun theIdIsRandomStableUntilItAgesAndDeletedOnOptOut() {
        val storage = MemoryTraceStorage()
        var now = 1_000L
        var n = 0
        val keeper = TraceIdKeeper(storage, { now }, { uuidOf(++n) })
        val first = keeper.current()
        assertEquals(first, keeper.current())
        now += QualityConfig.TRACE_ID_MAX_AGE_MS + 1
        val second = keeper.current()
        assertTrue("an old id is replaced", first != second)
        keeper.clear()
        assertNull("opt-out deletes the id", storage.id)
        assertTrue("a later opt-in gets a new, unrelated one", keeper.current() != second)
    }

    // ---- size ------------------------------------------------------------------------------------------------------

    @Test fun aPeriodWithAsManyKeysAndEpisodesAsPossibleStaysUnderTheCap() {
        val a = acc()
        // 120 different keys and 30 episodes of 40-character phrases (the largest the schema allows).
        for (cp in 0x0600 until 0x0600 + 120) { val s = String(Character.toChars(cp)); a.press(s, dx = 20, dy = -20) }
        repeat(30) {
            val phrase = "ا".repeat(19) + " " + "ب".repeat(20)
            phrase.forEach { a.press(it.toString()) }
            a.back(phrase.length, gap = 50)
            clock.now += 4_000
            phrase.forEach { a.press(it.toString()) }
            clock.now += 4_000
        }
        val s = a.take()!!
        assertTrue(s.keys.size <= KeyTraceAccumulator.MAX_KEYS)
        assertTrue(s.episodes.size <= KeyTraceAccumulator.MAX_EPISODES)
        val json = QualityJson.serialise(s)
        assertNotNull("the capped summary fits", json)
        assertTrue(json!!.toByteArray().size <= QualityJson.KEYTRACE_MAX_BYTES)
    }

    @Test fun aSummaryOverTheByteCapIsNotSent() {
        val keys = List(KeyTraceAccumulator.MAX_KEYS) { KeyStat("ب".repeat(1), 999_999, 150, 150, 999_999, 999_999, 999_999, 999_999, 999_999) }
        val big = List(KeyTraceAccumulator.MAX_EPISODES) { Episode("ب".repeat(40), "ب".repeat(40), 999_999, 999_999, 999_999, 60_000, "unknown", false) }
        val s = QualitySummary("keytrace", uuidOf(1), "full", "1.0.37", 0, anon = uuidOf(2), lang = "fa", field = "text", keys = keys, episodes = big)
        // Within the schema but, with the key list, too long to be a small item: serialise decides by bytes.
        val json = QualityJson.serialise(s)
        if (json != null) assertTrue(json.toByteArray().size <= QualityJson.KEYTRACE_MAX_BYTES)
    }

    @Test fun theSerialiserRefusesUnscrubbedTextAndBadLabels() {
        fun item(ep: Episode? = null, key: KeyStat? = null) = QualitySummary(
            "keytrace", uuidOf(1), "full", "1.0.37", 0, anon = uuidOf(2), lang = "fa", field = "text",
            keys = listOfNotNull(key ?: KeyStat("a", 1, 0, 0, 0, 0, 0, 0, 0)), episodes = listOfNotNull(ep),
        )
        assertNotNull(QualityJson.serialise(item()))
        assertNull("a raw digit", QualityJson.serialise(item(ep = Episode("a1", null, 1, 2, 0, 5, "unknown", false))))
        assertNull("an e-mail", QualityJson.serialise(item(ep = Episode("a@b.co", null, 1, 2, 0, 5, "unknown", false))))
        assertNull("a word as a key", QualityJson.serialise(item(key = KeyStat("hello", 1, 0, 0, 0, 0, 0, 0, 0))))
        assertNull("a raw digit key", QualityJson.serialise(item(key = KeyStat("5", 1, 0, 0, 0, 0, 0, 0, 0))))
        assertNull("no anon id", QualityJson.serialise(item().copy(anon = null)))
        assertNull("not a uuid", QualityJson.serialise(item().copy(anon = "mahdi@example.com")))
    }

    // ---- the words the person reads --------------------------------------------------------------------------------

    @Test fun theConsentTextSaysWhatIsSentAndThatItIsOptional() {
        val fa = TraceConsentText.BODY_FA + TraceConsentText.CHECK_FA + TraceConsentText.TITLE_FA
        assertFalse("the hamza form of «ه» is not used", fa.contains("هٔ") || fa.contains("ـهٔ"))
        assertTrue(fa.contains("اختیاری"))
        assertTrue(fa.contains("کلید"))
        assertTrue(fa.contains("متن"))
        assertTrue(fa.contains("صدا") && fa.contains("تصادفی"))
        assertTrue(TraceConsentText.BODY_EN.contains("Optional") && TraceConsentText.BODY_EN.contains("exclude text"))
    }
}
