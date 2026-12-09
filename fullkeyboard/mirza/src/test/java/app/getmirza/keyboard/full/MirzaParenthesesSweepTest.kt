package app.getmirza.keyboard.full

import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import java.text.Bidi
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner's reports A–D (9 Dec 2026, spec پ۱۴): a bracket typed after a space stays after the space; the key labelled «(»
 * draws «(» and the key labelled «)» draws «)» where it lands, on the Persian and the English keys, in right-to-left,
 * left-to-right and mixed lines. Every combination below is typed through the real keyboard service and printed as
 * `SWEEP keys | stored | caret | screen (field's own direction) | screen fixed RTL | screen fixed LTR`.
 *
 * The field's own direction is Android's default: the first letter with a direction in the paragraph decides. With no
 * such letter yet, an ordinary text field falls back to the direction of the letters in use (Persian keys: right to
 * left) and an address or e-mail field to left to right. With the setting «پرانتز مطابق شکل کلید» off, each key writes
 * the character its label means (4 Dec rule); then only the place of the bracket is checked.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaParenthesesSweepTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val kb = KeyboardHarness()
    private val rig = ParenRig(kb, context)
    private val prefs by lazy { DirectBootAwareSharedPreferences.create(context) }

    @Before
    fun start() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSymbolStore.resetForTests()
        kb.start()
    }

    @After
    fun stop() {
        MirzaParenByKey.set(context, true)
        prefs.edit().remove(SWAP_PREF).apply()
        MirzaSymbolStore.resetForTests()
        kb.stop()
    }

    private enum class Kind(val type: Int, val address: Boolean = false) {
        TEXT(EditorInfo.TYPE_CLASS_TEXT),
        MULTILINE(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES),
        SHORT_MESSAGE(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_SHORT_MESSAGE),
        WEB_EDIT_TEXT(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT),
        NO_SUGGESTIONS(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS),
        URL(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI, address = true),
        EMAIL(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, address = true),
    }

    /** What comes between the word and the bracket. */
    private enum class Gap(val keys: String) {
        NONE(""),
        SPACE(" "),
        SPACE_SLOW(" "),
        DOUBLE_SPACE_SLOW("  "),
        PICKED(" "),
    }

    /** How the bracket is typed: the key on the symbols page, or the long-press popup of a letter key. */
    private enum class Road { SYMBOLS_KEY, POPUP }

    private val priors = listOf("", "سلام", "hi", "سلام hi", "hi سلام")

    @Test
    fun everyOrdinaryAndAddressField() = sweep(
        kinds = Kind.entries, gaps = listOf(Gap.NONE, Gap.SPACE, Gap.SPACE_SLOW), roads = listOf(Road.SYMBOLS_KEY),
    )

    @Test
    fun popupsDoubleSpaceAndPickedWord() = sweep(
        kinds = listOf(Kind.TEXT), gaps = Gap.entries, roads = Road.entries,
    )

    @Test
    fun swapPunctuationAndSpaceOff() = sweep(
        kinds = listOf(Kind.TEXT, Kind.URL), gaps = listOf(Gap.NONE, Gap.SPACE), roads = listOf(Road.SYMBOLS_KEY), swapPref = false,
    )

    private fun sweep(kinds: List<Kind>, gaps: List<Gap>, roads: List<Road>, swapPref: Boolean = true) {
        prefs.edit().putBoolean(SWAP_PREF, swapPref).apply()
        val failures = ArrayList<String>()
        var rows = 0
        for (byShape in listOf(true, false)) {
            MirzaParenByKey.set(context, byShape)
            for (kind in kinds) for (lang in listOf("fa", "en")) for (prior in priors) for (gap in gaps) for (road in roads) {
                if (gap == Gap.PICKED && prior.isEmpty()) continue
                for (label in listOf('(', ')')) {
                    val row = one(kind, lang, prior, gap, road, label, byShape) ?: continue
                    rows++
                    println("SWEEP swapPref=$swapPref ${row.text} | ${row.failure?.let { "FAIL $it" } ?: "ok"}")
                    row.failure?.let { failures += "${row.text}\n    -> $it" }
                }
            }
        }
        println("SWEEP rows=$rows failed=${failures.size}")
        assertTrue("${failures.size} of $rows failed:\n${failures.take(40).joinToString("\n")}", failures.isEmpty())
    }

    private class Row(val text: String, val failure: String?)

    private fun one(kind: Kind, lang: String, prior: String, gap: Gap, road: Road, label: Char, byShape: Boolean): Row? {
        kb.field.appReplace("")
        kb.open(ParenRig.Field.TEXT.info().apply { inputType = kind.type })
        // The prior text, typed key by key on the letters of its own script.
        for ((i, c) in prior.withIndex()) {
            if (c == ' ') { kb.space(); continue }
            val script = if (c in 'a'..'z') "en" else "fa"
            val last = i == prior.lastIndex
            rig.letters(script)
            if (last && gap == Gap.PICKED) {
                kb.press(c.code)
                kb.pick(prior.substringAfterLast(' '))
            } else kb.press(c.code)
        }
        if (gap == Gap.PICKED && prior.isNotEmpty() && !kb.field.value.endsWith(" ")) return Row("$kind skip: no auto space after pick", null)
        rig.letters(lang)
        if (gap == Gap.SPACE || gap == Gap.SPACE_SLOW || gap == Gap.DOUBLE_SPACE_SLOW) {
            for (s in gap.keys) {
                kb.space()
                if (gap != Gap.SPACE) {
                    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
                    kb.idle(2000)
                }
            }
        }
        val before = kb.field.value
        val composing = kb.service.typedNow().isNotEmpty()
        when (road) {
            Road.SYMBOLS_KEY -> {
                rig.show(lang, ParenRig.Page.SYMBOLS_1)
                val key = rig.keys().firstOrNull { it.label?.toString() == label.toString() }
                    ?: return Row("$kind $lang no symbols key «$label»", "no key labelled «$label» on $lang symbols")
                kb.press(key.primaryCode)
            }
            Road.POPUP -> {
                val found = runCatching { rig.findRoad(lang, ParenRig.Page.LETTERS, ParenRig.How.POPUP_CHAR, label, 0) }.getOrNull()
                    ?: return null
                found.type()
            }
        }
        val stored = kb.field.value
        val caret = kb.field.selection
        val at = stored.indexOfLast { it == '(' || it == ')' }
        val typedKeys = prior + (if (gap == Gap.PICKED) "↑" else gap.keys) + label
        // Review of b4cc47af: a bracket is judged with the text that follows it, typed on the same keys (one letter), not
        // only as the line's last character. Without a letter before it the line has no direction yet; then the
        // keyboard's own mark (rule 3) decides what a following Latin letter does, so it is judged as typed.
        val next = if (prior.any { Character.isLetter(it) }) (if (lang == "fa") "ب" else "x") else ""
        val judged = stored + next
        val dir = fieldDirection(judged, at.coerceAtLeast(0), kind, lang)
        val own = visual(judged, dir)
        val text = "shape=${if (byShape) "on " else "off"} $kind $lang $road $gap composing=$composing | " +
            "${show(typedKeys)} | ${show(stored)} | caret=${caret.first} | ${if (dir) "rtl" else "ltr"}: ${show(own)} | next=${show(next)} | " +
            "RTL: ${show(visual(stored, true))} | LTR: ${show(visual(stored, false))}"
        val failure = check(kind, label, gap, byShape, before, stored, caret, at, dir, judged)
        return Row(text, failure)
    }

    private fun check(
        kind: Kind, label: Char, gap: Gap, byShape: Boolean, before: String, stored: String, caret: Pair<Int, Int>, at: Int, rtl: Boolean,
        judged: String,
    ): String? {
        if (at < 0) return "no bracket written"
        val picked = gap == Gap.PICKED
        // A typed space stays before the bracket (report A). After a word picked from the bar, the space the keyboard added
        // itself still moves behind a closing bracket («word) »); an opening bracket stays after it.
        val swapped = picked && label == ')'
        val expectedAt = if (swapped) before.length - 1 else before.length
        val expectedText = if (swapped) before.dropLast(1) + stored[at] + " " else before + stored[at]
        if (stored != expectedText) return "the key changed more than one bracket at the caret: before ${show(before)}, after ${show(stored)}"
        if (at != expectedAt) return "bracket at $at, expected $expectedAt"
        if (caret != (stored.length to stored.length)) return "caret $caret, expected ${stored.length}"
        if (!byShape) return if (stored[at] == label) null else "setting off: stored ${stored[at]} for the key «$label»"
        val drawn = drawnShape(judged, at, rtl)
        return if (drawn == label) null else "the key labelled «$label» draws «$drawn» in ${show(judged)} (stored ${stored[at]}, ${if (rtl) "rtl" else "ltr"} line, $kind)"
    }

    /**
     * The direction of the paragraph around [at] as an Android field lays it out by default: its first letter with a
     * direction; without one, an ordinary field falls back to the letters in use and an address field to left to right.
     */
    private fun fieldDirection(text: String, at: Int, kind: Kind, lang: String): Boolean {
        val start = text.lastIndexOf('\n', at - 1) + 1
        val end = text.indexOf('\n', at).let { if (it < 0) text.length else it }
        for (c in text.substring(start, end)) when (Character.getDirectionality(c)) {
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return false
            Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return true
        }
        return !kind.address && lang == "fa"
    }

    private fun drawnShape(text: String, at: Int, rtl: Boolean): Char {
        val line = text.substring(text.lastIndexOf('\n', at - 1) + 1).substringBefore('\n')
        val index = at - (text.lastIndexOf('\n', at - 1) + 1)
        val level = Bidi(line, if (rtl) Bidi.DIRECTION_RIGHT_TO_LEFT else Bidi.DIRECTION_LEFT_TO_RIGHT).getLevelAt(index)
        val c = line[index]
        return if (level % 2 == 0) c else if (c == '(') ')' else '('
    }

    private fun visual(text: String, rtl: Boolean) =
        BidiReading.visualOrder(text, if (rtl) BidiReading.Field.RIGHT_TO_LEFT else BidiReading.Field.LEFT_TO_RIGHT)

    private fun show(text: String) = text.replace(" ", "·").replace("\n", "↵").replace("‏", "<RLM>")

    private companion object {
        const val SWAP_PREF = "settings_key_bool_should_swap_punctuation_and_space"
    }
}
