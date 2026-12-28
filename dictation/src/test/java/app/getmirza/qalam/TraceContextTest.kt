package app.getmirza.qalam

import java.util.concurrent.Executor
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Env block, host app category and struggle signals of the detailed trace (docs/KEYBOARD_TRACE_V2_2026-12.md, h to j). */
class TraceContextTest {
    private val env = TraceEnv(
        maker = "Samsung", model = "SM-A546E", sdk = 34, os = "14", widthDp = 411, heightDp = 914, densityDpi = 420,
        locale = "fa-IR", build = 131,
        settings = mapOf("layout" to "persian_full", "theme" to "dark", "dark" to true, "key_font" to 115, "langs" to "en-fa", "offline_model" to false),
        imes = listOf("com.google.android.inputmethod.latin", "com.samsung.android.honeyboard"),
    )

    private class Rig(var detail: Boolean = true, val env: TraceEnv?) {
        val clock = FakeQualityClock()
        val sent = ArrayList<String>()
        private var ids = 0
        var envReads = 0
        val t = QualityTelemetry(
            flagEnabled = { true }, consent = { false }, signedIn = { true }, keyboard = QualityConfig.KEYBOARD_FULL,
            appVersion = "1.1.2-alpha2", clock = clock, store = MemoryQualityStore(), send = { sent.add(it); true },
            newId = { uuidOf(++ids) }, worker = Executor { it.run() }, detailConsent = { detail },
            traceId = { if (detail) uuidOf(900) else null }, envProvider = { envReads++; if (detail) env else null },
        )

        fun tap(c: String) { clock.now += 200; t.keyTap(c, 0, 0); t.typed(c) }
        fun ui(vararg names: String, gap: Long = 500) = names.forEach { clock.now += gap; t.uiAction(it) }
        fun item(): JSONObject? = sent.flatMap {
            val a = JSONObject(it).getJSONArray("items"); (0 until a.length()).map { i -> a.getJSONObject(i) }
        }.singleOrNull { it.getString("kind") == "keytrace" }
    }

    // ---- host app -----------------------------------------------------------------------------------------------

    @Test fun knownAppsGetACategoryAndTheirPackage() {
        assertEquals(TraceHost("telegram", "org.telegram.messenger"), HostApps.classify("org.telegram.messenger"))
        assertEquals(TraceHost("bale", "ir.nasim"), HostApps.classify("ir.nasim"))
        assertEquals(TraceHost("eitaa", "ir.eitaa.messenger"), HostApps.classify("ir.eitaa.messenger"))
        assertEquals(TraceHost("whatsapp", "com.whatsapp"), HostApps.classify("com.whatsapp"))
        assertEquals("sms", HostApps.classify("com.google.android.apps.messaging").cat)
        assertEquals("browser", HostApps.classify("com.android.chrome").cat)
        assertEquals("notes", HostApps.classify("com.google.android.keep").cat)
    }

    @Test fun anUnknownPackageIsOtherWithoutItsName() {
        for (pkg in listOf("com.bank.secret.app", "", null, "org.telegram.messenger.fake")) {
            assertEquals(TraceHost("other", null), HostApps.classify(pkg))
        }
    }

    @Test fun anItemWithAForgedHostIsNotSent() {
        val base = QualitySummary(kind = "keytrace", id = uuidOf(1), keyboard = "full", appVersion = "1.1.2-alpha2", windowMs = 1000,
            counts = mapOf("taps" to 3L), anon = uuidOf(900), lang = "fa", field = "text")
        assertNotNull(QualityJson.serialise(base.copy(host = TraceHost("telegram", "org.telegram.messenger"))))
        assertNull("package of another category", QualityJson.serialise(base.copy(host = TraceHost("bale", "org.telegram.messenger"))))
        assertNull("package of an unknown app", QualityJson.serialise(base.copy(host = TraceHost("other", "com.bank.secret.app"))))
        assertNull("category not in the list", QualityJson.serialise(base.copy(host = TraceHost("banking", null))))
    }

    // ---- env ----------------------------------------------------------------------------------------------------

    @Test fun envAndHostAreSentOnlyAfterConsent() {
        val on = Rig(detail = true, env = env)
        on.t.inputStarted(false, "message", "fa", "ir.nasim")
        on.tap("a"); on.t.inputEnded()
        val item = on.item()!!
        val e = item.getJSONObject("env")
        assertEquals("samsung", e.getString("maker")); assertEquals("SM-A546E", e.getString("model")); assertEquals(34, e.getInt("sdk"))
        assertEquals("persian_full", e.getJSONObject("set").getString("layout"))
        assertEquals(2, e.getJSONArray("imes").length())
        assertEquals("bale", item.getJSONObject("host").getString("cat")); assertEquals("ir.nasim", item.getJSONObject("host").getString("pkg"))

        val off = Rig(detail = false, env = env)
        off.t.inputStarted(false, "message", "fa", "ir.nasim")
        off.tap("a"); off.ui("emoji_open", "emoji_close"); off.t.inputEnded()
        assertTrue("nothing at all is sent without the box", off.sent.none { it.contains("keytrace") || it.contains("\"env\"") || it.contains("ir.nasim") })
        assertEquals("the env is not even read", 0, off.envReads)
    }

    @Test fun unknownHostAppIsOtherInThePayloadWithoutPackage() {
        val rig = Rig(env = env)
        rig.t.inputStarted(false, "text", "en", "com.bank.secret.app")
        rig.tap("a"); rig.t.inputEnded()
        val host = rig.item()!!.getJSONObject("host")
        assertEquals("other", host.getString("cat")); assertFalse(host.has("pkg"))
        assertFalse(rig.sent.joinToString().contains("bank"))
    }

    @Test fun envKeepsOnlyAllowedFormsAndCarriesNoIdentity() {
        val dirty = env.copy(
            settings = env.settings + mapOf("note" to "my text", "layout" to "my own layout", "langs" to "xx", "key_font" to 9999, "token" to "s3cret"),
            imes = listOf("com.good.ime", "not a package!", "a.b\nc", "x"),
            model = "SM-A546E; serial=123 456 789 ABCDEFGHIJKLMNOPQRSTUVWXYZ",
        )
        val clean = TraceEnvRules.clean(dirty)
        assertEquals(setOf("dark", "theme", "offline_model"), clean.settings.keys)
        assertFalse(clean.settings.containsKey("note") || clean.settings.containsKey("token"))
        assertEquals(listOf("com.good.ime"), clean.imes)
        assertEquals("unknown", clean.model)
        assertTrue(TraceEnvRules.valid(clean))
        val rig = Rig(env = dirty)
        rig.t.inputStarted(false, "text", "fa"); rig.tap("a"); rig.t.inputEnded()
        val text = rig.sent.joinToString()
        for (secret in listOf("s3cret", "my text", "my own layout", "serial")) assertFalse(secret, text.contains(secret))
        for (forbidden in listOf("device_id", "android_id", "advertising", "\"ip\"", "account", "user_id")) assertFalse(forbidden, text.contains(forbidden))
    }

    @Test fun anEnvThatWasNotCleanedFailsClosed() {
        val base = QualitySummary(kind = "keytrace", id = uuidOf(1), keyboard = "full", appVersion = "1.1.2-alpha2", windowMs = 1000,
            counts = mapOf("taps" to 3L), anon = uuidOf(900), lang = "fa", field = "text")
        assertNotNull(QualityJson.serialise(base.copy(env = TraceEnvRules.clean(env))))
        assertNull("a raw, not cleaned maker name fails closed", QualityJson.serialise(base.copy(env = env)))
        assertNull(QualityJson.serialise(base.copy(env = env.copy(settings = mapOf("typed" to "hello")))))
        assertNull(QualityJson.serialise(base.copy(env = env.copy(imes = listOf("hello world")))))
    }

    @Test fun theBiggestPossibleItemStillFitsTheByteCap() {
        val big = env.copy(settings = TraceEnvRules.SETTINGS.keys.associateWith { k ->
            when (val s = TraceEnvRules.SETTINGS.getValue(k)) {
                is TraceEnvRules.Flag -> true
                is TraceEnvRules.OneOf -> s.values.maxBy { it.length }
                is TraceEnvRules.Range -> s.range.last
                is TraceEnvRules.Pattern -> "ar-en-fa"
            }
        }, imes = (1..8).map { "com.example.keyboard.long.package.name.number$it" })
        val keys = (0 until KeyTraceAccumulator.MAX_KEYS).map { KeyStat(('آ' + it).toString(), 999_999, -150, 150, 999_999, 999_999, 999_999, 999_999, 5_000) }
        val episodes = (1..KeyTraceAccumulator.MAX_EPISODES).map { Episode("ا ".repeat(20).trim(), "ب ".repeat(20).trim(), 999_999, 999_999, 999_999, 60_000, "transposition", false) }
        val timeline = (1..UiTaxonomy.MAX_TIMELINE).map { "lang_sheet_open@86400" }
        val ui = UiTrace(timeline, UiTaxonomy.SIGNALS.keys.associateWith { UiTaxonomy.MAX_SIGNAL }, mapOf("emoji" to 600000, "clip" to 600000, "voice" to 600000), 100)
        val s = QualitySummary(kind = "keytrace", id = uuidOf(1), keyboard = "full", appVersion = "1.1.2-alpha2", windowMs = 86_400_000,
            counts = QualityJson.KEYTRACE_COUNTS.associateWith { 999_999L }, anon = uuidOf(900), lang = "fa", field = "text",
            keys = keys, episodes = episodes, host = TraceHost("telegram", "org.telegram.messenger"), env = TraceEnvRules.clean(big), ui = ui)
        val json = QualityJson.serialise(s)
        assertNotNull("a full item fits", json)
        assertTrue(json!!.toByteArray().size <= QualityJson.KEYTRACE_MAX_BYTES)
        assertTrue("the cap is a real bound, not slack: " + json.toByteArray().size, json.toByteArray().size > 4000)
        // Anything over the cap is dropped whole: no valid input can exceed it, so the limit is checked with the constant.
        assertEquals(12288, QualityJson.KEYTRACE_MAX_BYTES)
    }

    // ---- struggle signals ---------------------------------------------------------------------------------------

    private fun run(vararg names: String, gap: Long = 500, extra: Rig.() -> Unit = {}): JSONObject {
        val rig = Rig(env = env)
        rig.t.inputStarted(false, "text", "fa", "org.telegram.messenger")
        rig.tap("a")
        rig.ui(*names, gap = gap)
        rig.extra()
        rig.t.inputEnded()
        return rig.item()!!.getJSONObject("ui")
    }

    private fun JSONObject.sig(name: String) = getJSONObject("sig").optInt(name, 0)

    @Test fun emojiOpenThreeTabSwitchesAndCloseIsEmojiNotFound() {
        val ui = run("emoji_open", "emoji_tab", "emoji_tab", "emoji_tab", "emoji_close")
        assertEquals(1, ui.sig("emoji_not_found"))
        assertEquals(0, ui.sig("emoji_closed_no_pick"))
        assertEquals("emoji_open", ui.getJSONArray("tl").getString(0).substringBefore('@'))
        assertTrue(ui.getInt("fr") >= 3)
    }

    @Test fun emojiOpenedAndClosedWithoutPickIsClosedNoPickAndAPickIsNotAStruggle() {
        assertEquals(1, run("emoji_open", "emoji_close").sig("emoji_closed_no_pick"))
        val ok = run("emoji_open", "emoji_tab", "emoji_pick", "emoji_close")
        assertTrue(ok.getJSONObject("sig").length() == 0)
        assertEquals("time to find is measured", 1000, ok.getJSONObject("ttf").getInt("emoji"))
    }

    @Test fun emojiTabHoppingAndLongScrollingEvenWithAPick() {
        assertEquals(1, run("emoji_open", "emoji_tab", "emoji_tab", "emoji_tab", "emoji_pick", "emoji_close").sig("emoji_tab_hopping"))
        val scrolled = run("emoji_open", *Array(7) { "emoji_scroll" }, "emoji_pick", "emoji_close")
        assertEquals(1, scrolled.sig("emoji_long_scroll"))
        assertEquals("a long scroll is one timeline entry", 4, scrolled.getJSONArray("tl").length())
    }

    @Test fun languageSwitchedThreeTimesQuicklyIsARepeatToggle() {
        assertEquals(1, run("lang_switch", "lang_switch", "lang_switch", gap = 1500).sig("lang_toggle_repeat"))
        assertEquals(0, run("lang_switch", "lang_switch", "lang_switch", gap = 6000).sig("lang_toggle_repeat"))
    }

    @Test fun settingsOpenedAgainSoonIsAReopenAndAnOpenWithNoChangeIsABounce() {
        assertEquals(1, run("settings_open", "settings_leave", "settings_open", gap = 2000).sig("settings_reopen"))
        assertEquals(1, run("settings_open", "settings_leave").sig("settings_bounce"))
        assertEquals(0, run("settings_open", "settings_change", "settings_leave").sig("settings_bounce"))
    }

    @Test fun voiceCancelRedoAndImmediateEditAreSignals() {
        assertEquals(1, run("voice_start", "voice_cancel").sig("voice_cancel"))
        assertEquals(1, run("voice_start", "voice_cancel", "voice_start", gap = 2000).sig("voice_redo"))
        val edit = run("voice_start", "voice_result", "voice_insert") { clock.now += 1500; t.deleted(1) }
        assertEquals(1, edit.sig("voice_edit_immediate"))
        assertEquals(1000, edit.getJSONObject("ttf").getInt("voice"))
    }

    @Test fun rewriteUndoClipboardAndHideRepeatAreSignals() {
        assertEquals(1, run("rewrite_apply", "rewrite_undo").sig("rewrite_undo"))
        assertEquals(1, run("clip_open", "clip_close").sig("clip_open_no_paste"))
        assertEquals(0, run("clip_open", "clip_paste", "clip_close").sig("clip_open_no_paste"))
        assertEquals(1, run("hide_tap", "hide_tap", "hide_tap", gap = 1000).sig("hide_repeat"))
    }

    @Test fun aFeatureLeftOpenWhenTheFieldChangesIsAbandoned() {
        val ui = run("emoji_open", "emoji_tab")
        assertEquals(1, ui.sig("abandon_emoji"))
        assertEquals(1, run("voice_start").sig("abandon_voice"))
    }

    @Test fun frictionScoreAddsUiSignalsAndTypingCountersAndStopsAt100() {
        assertEquals(0, StruggleDetector.friction(emptyMap(), emptyMap()))
        assertEquals(3 + 2 * 2 + 1, StruggleDetector.friction(mapOf("emoji_not_found" to 1), mapOf("bs_bursts" to 2, "missed_suspects" to 1)))
        assertEquals(100, StruggleDetector.friction(mapOf("voice_redo" to 1000), emptyMap()))
    }

    @Test fun unknownActionNamesAreIgnoredAndTheTimelineHoldsNamesAndSecondsOnly() {
        val ui = run("emoji_open", "my secret text", "emoji_close")
        val tl = (0 until ui.getJSONArray("tl").length()).map { ui.getJSONArray("tl").getString(it) }
        assertTrue(tl.all { UiTaxonomy.TIMELINE_RE.matches(it) && it.substringBefore('@') in UiTaxonomy.ACTIONS })
        assertFalse(tl.joinToString().contains("secret"))
    }

    @Test fun noSignalIsEmittedWithoutConsentOrInAFieldTheGateRefused() {
        val off = Rig(detail = false, env = env)
        off.t.inputStarted(false, "text", "fa")
        off.ui("emoji_open", "emoji_tab", "emoji_tab", "emoji_tab", "emoji_close"); off.t.inputEnded()
        assertTrue(off.sent.isEmpty())
        val gated = Rig(detail = true, env = env)
        gated.t.inputStarted(false, null, "fa") // a password or search field: no field class
        gated.ui("emoji_open", "emoji_tab", "emoji_tab", "emoji_tab", "emoji_close"); gated.t.inputEnded()
        assertTrue(gated.sent.isEmpty())
        val sensitive = Rig(detail = true, env = env)
        sensitive.t.inputStarted(false, "text", "fa")
        sensitive.ui("emoji_open", "emoji_tab"); sensitive.t.fieldTurnedSensitive(); sensitive.t.inputEnded()
        assertTrue("a field that turned sensitive drops its UI trace too", sensitive.sent.isEmpty())
    }

    @Test fun untickingDropsTheUiTraceInMemory() {
        val rig = Rig(env = env)
        rig.t.inputStarted(false, "text", "fa")
        rig.ui("emoji_open", "emoji_tab", "emoji_tab", "emoji_tab")
        rig.detail = false; rig.t.setDetailConsent(false)
        rig.t.inputEnded()
        assertTrue(rig.sent.isEmpty())
    }
}
