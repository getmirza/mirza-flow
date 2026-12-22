package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.BidiReading.Field.FIRST_LETTER
import app.getmirza.keyboard.full.ParenRig.Cfg
import app.getmirza.keyboard.full.ParenRig.Field
import app.getmirza.keyboard.full.ParenRig.How
import app.getmirza.keyboard.full.ParenRig.Page
import app.getmirza.keyboard.full.ParenRig.Road
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.menny.android.anysoftkeyboard.AnyApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۱۴, the whole matrix (owner, 6 Dec 2026: «why is there not one deterministic test that checks every
 * parenthesis state?»). Nothing here is a hand-written list of keys: the configurations, the keyboards, the pages and
 * the keys come from the keyboard itself ([ParenRig]); the expected text comes from [ParenModel], which is written
 * from keyboard/PARENTHESES.md and calls no app code. A failure is collected with its whole state and reported at the
 * end of its test, so one run shows every broken combination.
 *
 * - `inventory`: every keyboard, page and pad of every configuration, and every key that types a bracket.
 * - `every road`: every road (code, shifted code, popup character, XML popup, text) follows the fixed field/key rule.
 * - `typing sequences`: «(» word «)» and Backspace, in every field kind and place, on every page's own keys.
 * - `reading`: the order a reader sees, for the ordinary text cases.
 * - `pads`: the phone pad, its signs page and the number pads.
 * See MirzaParenthesesTouchTest for the real touch path and MirzaParenthesesCoverageGuardTest for the layout files.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenthesesMatrixTest {
    private val kb = KeyboardHarness()
    private lateinit var rig: ParenRig
    private val languages = listOf("fa", "en", "ar")
    /** Fields with letters, one at a time. */
    private val lettersFields = Field.entries.filter { it.hasLetters }
    private val pages = listOf(Page.LETTERS, Page.SYMBOLS_1, Page.SYMBOLS_2, Page.CODE)

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        rig = ParenRig(kb, ApplicationProvider.getApplicationContext())
    }

    @After
    fun tearDown() {
        rig.restore()
        kb.stop()
        MirzaSymbolStore.resetForTests()
    }

    private fun openField(field: Field) = kb.open(field.info())

    private fun show(s: String) = s.replace(ParenModel.RLM.toString(), "‹RLM›").replace("\n", "⏎")

    private class Failures {
        val rows = ArrayList<String>()
        var checks = 0
        fun check(ok: Boolean, row: () -> String) { checks++; if (!ok) rows += row() }
    }

    private fun report(title: String, f: Failures) {
        println("MATRIX $title: ${f.checks} checks, ${f.rows.size} failing")
        f.rows.forEach { println("FAIL $title | $it") }
        assertTrue("$title: ${f.rows.size} of ${f.checks} checks fail:\n" + f.rows.take(60).joinToString("\n") + (if (f.rows.size > 60) "\n... ${f.rows.size - 60} more (see the test output)" else ""), f.rows.isEmpty())
    }

    // ---- 1. Inventory -------------------------------------------------------------------------------------------

    /** The bracket roads a page must keep (a page that had a bracket key must still have one). */
    private fun expectedMinimum(lang: String, page: Page): Set<String> = when (page) {
        Page.SYMBOLS_1, Page.CODE -> setOf("(:CODE", "):CODE")
        Page.LETTERS -> if (lang == "fa") setOf("(:POPUP_CHAR", "):POPUP_CHAR") else setOf("(:POPUP_CHAR", "):POPUP_CHAR", "(:SHIFTED", "):SHIFTED")
        Page.SYMBOLS_2 -> emptySet()
    }

    @Test
    fun `inventory every keyboard, page and pad of every configuration has the bracket keys it should`() {
        val f = Failures()
        val configs = ParenRig.settingsConfigs() + bottomRowConfigs()
        for (cfg in configs) {
            rig.apply(cfg)
            val isDefault = cfg.name == "samsung-default" || cfg.name == "google-default"
            for (field in if (cfg.name.endsWith("-default")) lettersFields else listOf(Field.TEXT)) for (lang in languages) for (page in pages) {
                openField(field)
                val id = rig.show(lang, page)
                val mentions = ArrayList<ParenRig.Mention>()
                val roads = rig.roads(lang, page, mentions)
                val have = roads.map { "${it.ch}:${it.how}" }.toSet()
                val need = expectedMinimum(lang, page)
                f.check(have.containsAll(need)) { "${cfg.name} $field $lang $page [$id]: missing ${need - have}, has $have" }
                if (page == Page.SYMBOLS_1 || page == Page.CODE) {
                    // The key labelled «(» and the key labelled «)» exist, each with its own code.
                    f.check(rig.keyLabelled('(') != null && rig.keyLabelled(')') != null) { "${cfg.name} $field $lang $page [$id]: no key labelled «(» or «)» with its own code" }
                }
                // A label that names a bracket on a key that types something else (the phone pad's «- . () ,;») is only a name.
                for (m in mentions) println("INV mention ${cfg.name} ${m.page} label «${m.label}» code ${m.code}")
                if (isDefault) println("INV ${cfg.name} $field $lang $page [$id] roads=${roads.map { "${it.keyLabel}/${it.how}/${it.ch}" }}")
            }
        }
        println("INV configurations=${configs.size} (names: ${configs.map { it.name }})")
        report("inventory", f)
    }

    /** Every bottom-row style, in each profile's defaults: the bottom row is on every page. */
    private fun bottomRowConfigs(): List<Cfg> {
        val factory = AnyApplication.getBottomRowFactory(ApplicationProvider.getApplicationContext())
        val out = ArrayList<Cfg>()
        for (p in MirzaKeyboardProfile.Preset.entries) for (row in factory.allAddOns) out += Cfg("${p.name.lowercase()}-default-row-${row.id.take(8)}", p, null, row.id)
        return out
    }

    // ---- 2. Every road types the bracket it shows --------------------------------------------------------------

    private fun fieldsFor(cfg: Cfg) =
        if (cfg.name.endsWith("-default")) lettersFields else listOf(Field.TEXT)

    @Test
    fun `every road that types a bracket types the bracket its key means, in every configuration, field and place`() = runRoads { true }

    private fun runRoads(only: (Cfg) -> Boolean) {
        val f = Failures()
        val places = listOf(ParenModel.Place.EMPTY, ParenModel.Place.AFTER_PERSIAN_WORD)
        for (cfg in ParenRig.settingsConfigs().filter(only)) {
            rig.apply(cfg)
            for (field in fieldsFor(cfg)) for (lang in languages) for (page in pages) {
                openField(field); rig.show(lang, page)
                val roads = rig.roads(lang, page)
                for (place in places) for (road in roads) {
                    openField(field)
                    kb.field.appReplace(place.prefix); kb.idle()
                    rig.show(lang, page)
                    val want = place.prefix + ParenModel.typedBy(
                        road.ch, place.prefix, rtlKeys = lang != "en", textField = field.textKind, address = field.address,
                        codePage = page == Page.CODE,
                        textKey = road.how == How.TEXT,
                    )
                    try { road.type() } catch (gone: ParenRig.RoadGone) { f.check(false) { "${cfg.name} | ${road.name} | $field | $place | ${gone.message}" }; continue }
                    val text = kb.field.value
                    f.check(text == want) { "${cfg.name} | ${road.name} | $field | $place | expected «${show(want)}» actual «${show(text)}»" }
                }
            }
        }
        report("roads", f)
    }

    // ---- 3. Typing sequences -------------------------------------------------------------------------------------

    /** A key set: the page's own opening key and closing key, by the same road; found again on the page at each press. */
    private data class KeySet(val lang: String, val page: Page, val how: How, val openLabel: String, val closeLabel: String, val ordinal: Int) {
        val name get() = "$lang/$page $how[$openLabel→$closeLabel]"
    }

    private fun keySets(lang: String, page: Page): List<KeySet> {
        rig.show(lang, page)
        val roads = rig.roads(lang, page)
        val out = ArrayList<KeySet>()
        for (how in How.entries) {
            val o = roads.filter { it.ch == '(' && it.how == how }
            val c = roads.filter { it.ch == ')' && it.how == how }
            for (i in 0 until minOf(o.size, c.size)) out += KeySet(lang, page, how, o[i].keyLabel, c[i].keyLabel, i)
        }
        return out
    }

    private fun pressRoad(set: KeySet, ch: Char) { rig.show(set.lang, set.page); rig.findRoad(set.lang, set.page, set.how, ch, set.ordinal).type() }

    /** Types or swipes [word]; false: the swipe wrote nothing. */
    private fun typeWord(word: ParenModel.Word): Boolean {
        when (word) {
            ParenModel.Word.PERSIAN -> { rig.letters("fa"); kb.type(word.text) }
            ParenModel.Word.LATIN -> { rig.letters("en"); kb.type(word.text) }
            ParenModel.Word.SWIPED -> return rig.swipeEnglish(word.text)
        }
        return true
    }

    /** One sequence. Returns the failures as rows. */
    private fun sequence(f: Failures, cfg: Cfg, set: KeySet, field: Field, place: ParenModel.Place, word: ParenModel.Word) {
        val tag = "${cfg.name} | ${set.name} | $field | $place | $word"
        openField(field)
        kb.field.appReplace(place.prefix); kb.idle()
        val rtlKeys = set.lang != "en"
        val ordinary = field.ordinaryText
        val textKind = field.textKind
        val code = set.page == Page.CODE
        // The writer opens and closes by the glyph drawn (owner, 12 Dec 2026): after a Persian letter on the Persian keys
        // the key «)» opens and «(» closes ([ParenModel.keyFor]; rewritten from fixed keys «(» then «)»).
        val openShown = ParenModel.keyFor('(', place.prefix, rtlKeys, textKind, field.address, code, set.how == How.TEXT)
        try { pressRoad(set, openShown) } catch (gone: ParenRig.RoadGone) { f.check(false) { "$tag | ${gone.message}" }; return }
        val marked = ParenModel.marked(place.prefix, rtlKeys, ordinary, set.page == Page.CODE, word.text)
        if (!typeWord(word)) { f.check(false) { "$tag | the swipe of «${word.text}» wrote no word; field now «${show(kb.field.value)}»" }; return }
        val openCh = ParenModel.written(openShown, place.prefix, rtlKeys, textKind, field.address, code, set.how == How.TEXT)
        val closeBefore = place.prefix + (if (marked) ParenModel.RLM.toString() else "") + openCh + word.text
        val closeShown = ParenModel.keyFor(')', closeBefore, rtlKeys, textKind, field.address, code, set.how == How.TEXT)
        try { pressRoad(set, closeShown) } catch (gone: ParenRig.RoadGone) { f.check(false) { "$tag | ${gone.message}" }; return }
        val closeCh = ParenModel.typedBy(closeShown, closeBefore, rtlKeys, textKind, field.address, code,
            textKey = set.how == How.TEXT)
        var (want, markAt) = ParenModel.typed(place.prefix, marked, word.text, openCh, closeCh)
        // The swipe engine may leave one space after a swiped word that a closing key then writes behind the bracket
        // («(they) »). That is the swipe's auto-space, not the parentheses rule: it is accepted, noted, and followed.
        if (word == ParenModel.Word.SWIPED && kb.field.value == want + " ") { println("NOTE swipe-space | $tag"); want += " " }
        f.check(kb.field.value == want) { "$tag | after «(» word «)» | expected «${show(want)}» actual «${show(kb.field.value)}»" }
        // Backspace until the line is back to what was there before: one character each, a marked parenthesis with its mark.
        var step = 0
        while (want.length > place.prefix.length && step < 40) {
            step++
            kb.backspace()
            val (w, m) = ParenModel.backspace(want, markAt); want = w; markAt = m
            f.check(kb.field.value == want) { "$tag | backspace $step | expected «${show(want)}» actual «${show(kb.field.value)}»" }
            if (kb.field.value != want) break
        }
        f.check(kb.field.value == place.prefix) { "$tag | after the last backspace | expected «${show(place.prefix)}» actual «${show(kb.field.value)}» (stray mark?)" }
    }

    @Test fun `typing sequences open, a word, close and Backspace give the exact text in every field and place samsung`() = run0("samsung-default")
    @Test fun `typing sequences open, a word, close and Backspace give the exact text in every field and place google`() = run0("google-default")
    private fun run0(profile: String) {
        val f = Failures()
        val started = System.nanoTime()
        for (cfg in ParenRig.settingsConfigs().filter { it.name == profile }) {
            rig.apply(cfg, fresh = true)
            for (field in lettersFields) for (lang in languages) for (page in listOf(Page.LETTERS, Page.SYMBOLS_1, Page.CODE)) {
                openField(field)
                for (set in keySets(lang, page)) {
                    for (place in ParenModel.Place.entries) for (word in ParenModel.Word.entries) {
                        if (word == ParenModel.Word.SWIPED && !field.ordinaryText) continue // swiping is off in such fields
                        sequence(f, cfg, set, field, place, word)
                    }
                }
            }
        }
        println("MATRIX typing took ${(System.nanoTime() - started) / 1_000_000} ms")
        report("typing", f)
    }

    // ---- 4. The order a reader sees ----------------------------------------------------------------------------------

    @Test fun `reading the bracketed word then a Persian word reads as written on the ordinary text fields samsung`() = run2("samsung-default")
    @Test fun `reading the bracketed word then a Persian word reads as written on the ordinary text fields google`() = run2("google-default")
    private fun run2(profile: String) {
        val f = Failures()
        for (cfg in ParenRig.settingsConfigs().filter { it.name == profile }) {
            rig.apply(cfg, fresh = true)
            for (lang in listOf("fa", "ar")) for (page in listOf(Page.LETTERS, Page.SYMBOLS_1)) for (set in keySets(lang, page)) {
                for (field in listOf(Field.TEXT, Field.MULTILINE)) for (place in listOf(ParenModel.Place.EMPTY, ParenModel.Place.AFTER_NEWLINE)) {
                    for (word in ParenModel.Word.entries) {
                        openField(field); kb.field.appReplace(place.prefix); kb.idle()
                        val textKey = set.how == How.TEXT
                        // The start of a line, no letter before it: the key that opens there (owner, 22 Dec 2026: «)» on these keys).
                        val openShown = ParenModel.keyFor('(', "", rtlKeys = true, textField = true, textKey = textKey)
                        pressRoad(set, openShown)
                        if (!typeWord(word)) { f.check(false) { "${cfg.name} | ${set.name} | $field | $place | $word | the swipe wrote no word" }; continue }
                        val openCh0 = ParenModel.written(openShown, "", rtlKeys = true, textField = true, textKey = textKey)
                        val closeBefore0 = (if (word == ParenModel.Word.PERSIAN) "" else ParenModel.RLM.toString()) + openCh0 + word.text
                        // Closed by the glyph drawn (owner, 12 Dec 2026): after a Persian word the key «(».
                        val closeShown = ParenModel.keyFor(')', closeBefore0, rtlKeys = true, textField = true, textKey = textKey)
                        pressRoad(set, closeShown)
                        rig.letters("fa"); kb.space(); kb.type("خوبی")
                        val line = kb.field.value.substringAfterLast('\n')
                        val read = BidiReading.fromRight(line, FIRST_LETTER)
                        // The line is right to left at both keys: empty (Persian keys) at the opening one, and a Persian
                        // word or the mark of rule 3 before a Latin or swiped word at the closing one.
                        val openCh = ParenModel.written(openShown, "", rtlKeys = true, textField = true, textKey = textKey)
                        val closeBefore = (if (word == ParenModel.Word.PERSIAN) "" else ParenModel.RLM.toString()) + openCh + word.text
                        // The reading drops the invisible marks: the closing bracket as written, without its mark.
                        val closeCh = ParenModel.typedBy(closeShown, closeBefore, rtlKeys = true, textField = true, textKey = textKey)
                            .filterNot { it == ParenModel.RLM || it == ParenModel.LRM }
                        val want = "$openCh${word.text}$closeCh خوبی"
                        f.check(read == want) { "${cfg.name} | ${set.name} | $field | $place | $word | read from the right «${show(read)}» expected «$want» (stored «${show(line)}»)" }
                    }
                }
            }
        }
        report("reading", f)
    }

    // ---- 5. Pads: phone pad, phone signs page, number pads ----------------------------------------------------------------

    private val padFields = listOf(
        "phone" to EditorInfo.TYPE_CLASS_PHONE,
        "number" to EditorInfo.TYPE_CLASS_NUMBER,
        "number-decimal" to (EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_FLAG_DECIMAL),
        "number-signed" to (EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_FLAG_SIGNED),
        "number-password" to (EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD),
        "datetime" to EditorInfo.TYPE_CLASS_DATETIME,
        "date" to (EditorInfo.TYPE_CLASS_DATETIME or EditorInfo.TYPE_DATETIME_VARIATION_DATE),
        "time" to (EditorInfo.TYPE_CLASS_DATETIME or EditorInfo.TYPE_DATETIME_VARIATION_TIME),
    )

    private fun padInfo(type: Int) = EditorInfo().apply { packageName = "com.android.contacts"; inputType = type }

    /** Every page of the pad of this field: the first page, and the pages its cycle key reaches. */
    private fun padPages(): List<String> {
        val ids = ArrayList<String>()
        repeat(4) {
            val id = kb.service.keys().keyboardId
            if (id in ids) return ids
            ids += id
            if (kb.service.keys().keys.any { it.primaryCode == KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE }) kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE) else return ids
        }
        return ids
    }

    private fun gotoPad(id: String) { repeat(4) { if (kb.service.keys().keyboardId != id) kb.press(KeyCodes.KEYBOARD_CYCLE_INSIDE_MODE) }; assertEquals(id, kb.service.keys().keyboardId) }

    @Test fun `pads the phone pad, its signs page and the number pads type the bracket they show and write no mark samsung`() = run3("samsung-default")
    @Test fun `pads the phone pad, its signs page and the number pads type the bracket they show and write no mark google`() = run3("google-default")
    private fun run3(profile: String) {
        val f = Failures()
        val found = LinkedHashMap<String, Set<String>>()
        for (cfg in ParenRig.settingsConfigs().filter { it.name == profile }) {
            rig.apply(cfg)
            for ((name, type) in padFields) {
                kb.open(padInfo(type)); kb.field.appReplace(""); kb.idle()
                for (id in padPages()) {
                    gotoPad(id)
                    val roads = rig.roads("pad", Page.LETTERS)
                    found["${cfg.name} $name $id"] = roads.map { "${it.ch}:${it.how}" }.toSet()
                    for (road in roads) for (place in listOf(ParenModel.Place.EMPTY, ParenModel.Place.AFTER_PERSIAN_WORD, ParenModel.Place.AFTER_DIGIT)) {
                        kb.open(padInfo(type)); kb.field.appReplace(place.prefix); kb.idle(); gotoPad(id)
                        road.type()
                        f.check(kb.field.value == place.prefix + road.ch) { "${cfg.name} | pad $name [$id] ${road.name} | $place | expected «${show(place.prefix + road.ch)}» actual «${show(kb.field.value)}»" }
                    }
                }
            }
        }
        // The phone signs page keeps its two bracket keys; the other pads may have none or a popup.
        for ((k, v) in found) if (k.endsWith("phone_more_symbols_keyboard")) f.check(v.containsAll(setOf("(:CODE", "):CODE"))) { "$k lost a bracket key: $v" }
        found.forEach { (k, v) -> println("PAD $k -> $v") }
        report("pads", f)
    }

    // sequences on the phone signs page: «(» digits «)» and Backspace
    @Test fun `pads a phone number typed with its brackets and erased leaves nothing behind samsung`() = run4("samsung-default")
    @Test fun `pads a phone number typed with its brackets and erased leaves nothing behind google`() = run4("google-default")
    private fun run4(profile: String) {
        val f = Failures()
        for (cfg in ParenRig.settingsConfigs().filter { it.name == profile }) {
            rig.apply(cfg)
            for (place in ParenModel.Place.entries) {
                kb.open(padInfo(EditorInfo.TYPE_CLASS_PHONE)); kb.field.appReplace(place.prefix); kb.idle()
                gotoPad("phone_more_symbols_keyboard"); kb.press('('.code)
                gotoPad("phone_symbols_keyboard"); "021".forEach { kb.press(it.code) }
                gotoPad("phone_more_symbols_keyboard"); kb.press(')'.code)
                var want = place.prefix + "(021)"
                f.check(kb.field.value == want) { "${cfg.name} | phone | $place | expected «${show(want)}» actual «${show(kb.field.value)}»" }
                repeat(5) { kb.backspace(); want = want.dropLast(1) }
                f.check(kb.field.value == place.prefix) { "${cfg.name} | phone | $place | after erasing expected «${show(place.prefix)}» actual «${show(kb.field.value)}»" }
            }
        }
        report("phone", f)
    }
}
