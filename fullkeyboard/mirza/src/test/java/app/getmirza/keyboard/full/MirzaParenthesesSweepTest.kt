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
import org.junit.Assert.assertEquals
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
        // A web page's multi-line box (a textarea or a contenteditable), as Chromium describes it.
        WEB_EDIT_TEXT(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE),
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

    // Review 2 (9 Dec 2026, finding 3): also an open bracket followed by a stretch of the other script, so the closing
    // key is swept where its stretch was opened by a bracket, and in Persian before an English stretch.
    // Review 3 of ae70ac73: a Persian sentence that starts with a Latin name (the field capitalises «google»).
    private val priors = listOf(
        "", "سلام", "hi", "سلام hi", "hi سلام", "سلام (hi", "hi (سلام", "سلام (نسخه beta", "سلام (a) (b", "google سرویس (جیمیل",
    )

    // [notMended]: the exact number of rows no stored bracket can mend (review 3 of ae70ac73, finding 3), each of them the
    // documented case «hi (سلام (» (an opening key inside an open bracket); a change of the number fails the sweep.
    @Test
    fun everyOrdinaryAndAddressField() = sweep(
        kinds = Kind.entries, gaps = listOf(Gap.NONE, Gap.SPACE, Gap.SPACE_SLOW), roads = listOf(Road.SYMBOLS_KEY), notMended = 16,
    )

    @Test
    fun popupsDoubleSpaceAndPickedWord() = sweep(
        kinds = listOf(Kind.TEXT), gaps = Gap.entries, roads = Road.entries, notMended = 8,
    )

    @Test
    fun swapPunctuationAndSpaceOff() = sweep(
        kinds = listOf(Kind.TEXT, Kind.URL), gaps = listOf(Gap.NONE, Gap.SPACE), roads = listOf(Road.SYMBOLS_KEY), swapPref = false,
        notMended = 3,
    )

    private fun sweep(kinds: List<Kind>, gaps: List<Gap>, roads: List<Road>, swapPref: Boolean = true, notMended: Int) {
        prefs.edit().putBoolean(SWAP_PREF, swapPref).apply()
        val failures = ArrayList<String>()
        var rows = 0
        var unmended = 0
        for (byShape in listOf(true, false)) {
            MirzaParenByKey.set(context, byShape)
            for (kind in kinds) for (lang in listOf("fa", "en")) for (prior in priors) for (gap in gaps) for (road in roads) {
                if (gap == Gap.PICKED && prior.isEmpty()) continue
                for (label in listOf('(', ')')) {
                    val row = one(kind, lang, prior, gap, road, label, byShape) ?: continue
                    rows++
                    if (row.text.endsWith("NOT MENDED")) unmended++
                    println("SWEEP swapPref=$swapPref ${row.text} | ${row.failure?.let { "FAIL $it" } ?: "ok"}")
                    row.failure?.let { failures += "${row.text}\n    -> $it" }
                }
            }
        }
        println("SWEEP rows=$rows failed=${failures.size} notMended=$unmended")
        assertTrue("${failures.size} of $rows failed:\n${failures.take(40).joinToString("\n")}", failures.isEmpty())
        assertEquals("rows no stored bracket can mend (PARENTHESES.md, «Not mended»)", notMended, unmended)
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
                kb.pick(prior.takeLastWhile { it.isLetter() })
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
        val dir = fieldDirection(stored, at.coerceAtLeast(0), kind, lang)
        // What the bracket is judged with (reviews of b4cc47af). The closing key: at the line's end AND with a letter of
        // the line's own script after it (review 2, finding 3: both, not one instead of the other). The opening key: with
        // its content after it, a letter on the same keys; also at the line's end when those keys write the line's
        // direction (in a stretch of the other script the end of the line is only a moment while typing). Without a
        // letter before the bracket the line has no direction yet; the keyboard's own mark (rule 3) decides what a
        // following Latin letter does, so it is judged as typed.
        val letter = { rtl: Boolean -> if (rtl) "ب" else "x" }
        // Case 14b (owner, 7 Dec): the opening key right after a word on the Persian letters of an ordinary field, with a
        // bracket still open in the line, writes the closing bracket; it is judged as the closing key.
        val closing14b = label == '(' && gap == Gap.NONE && lang == "fa" && !kind.address &&
            prior.lastOrNull()?.isLetter() == true && prior.count { it == '(' } > prior.count { it == ')' }
        val judged = if (closing14b) ')' else label
        // Review 3 of ae70ac73: in ordinary text the closing key is also judged before a letter of either script and
        // after a full stop («Google سرویس (جیمیل) را», «. بله»): it may write a direction mark after the bracket for that.
        // No mark where the app asked for no suggestions (review of 0f179489), as for rule 3.
        val marks = byShape && !kind.address && kind != Kind.NO_SUGGESTIONS
        // Owner, 10 Dec 2026 (report B): a web page's text box may draw a line left to right whatever its first letter
        // (no `dir`) or by it (`dir=auto`). In a right-to-left line there the key must draw its label under both, and
        // either key may write a direction mark after its bracket for that (PARENTHESES.md, «Web text boxes»).
        val web = marks && kind == Kind.WEB_EDIT_TEXT
        // With no letter in the line yet its direction is not known, and after a Latin word in a Persian line no bracket
        // keeps its pair around the word in a line drawn left to right (PARENTHESES.md, «Limits»): there the layout by the
        // first letter alone, as in any field.
        val nearRtl = prior.lastOrNull { Character.isLetter(it) }?.let { Character.getDirectionality(it) != Character.DIRECTIONALITY_LEFT_TO_RIGHT }
        val layouts = if (web && dir && nearRtl == true) listOf(true, false) else listOf(dir)
        // Report B in T3 Code (10 Dec): the opening key after a letter of the other direction draws its label at once, at
        // the line's end too, with a mark after it where no bare bracket does (rule 3's fields).
        // Only the Persian keys after a Persian word in a line drawn left to right; the English keys after a Latin word in a
        // Persian line keep the bare bracket («print(x)»). Inside a bracket still open no form with U+200F mends it.
        val mixedOpen = marks && judged == '(' && lang == "fa" && nearRtl == true && !dir
        val follows = when {
            prior.none { Character.isLetter(it) } -> listOf("")
            judged == ')' && marks -> listOf("", " ب", " x", ". ب", ". x")
            judged == ')' -> listOf("", " " + letter(dir))
            (lang == "fa") == dir || mixedOpen -> listOf("", letter(lang == "fa"))
            else -> listOf(letter(lang == "fa"))
        }
        val own = visual(stored + follows.last(), dir)
        val text = "shape=${if (byShape) "on " else "off"} $kind $lang $road $gap composing=$composing | " +
            "${show(typedKeys)} | ${show(stored)} | caret=${caret.first} | ${if (dir) "rtl" else "ltr"}: ${show(own)} | " +
            "after=${follows.joinToString("/") { show(it).ifEmpty { "end" } }} | RTL: ${show(visual(stored, true))} | LTR: ${show(visual(stored, false))}"
        val failure = check(kind, judged, gap, byShape, before, stored, caret, at, layouts, follows, marks, web || mixedOpen, plainMarks = !kind.address && kind != Kind.NO_SUGGESTIONS)
        // Not mended (PARENTHESES.md): no bracket, alone or with a direction mark after it, draws the label before every
        // follower, so no key choice can. Only the documented case may be so: an opening key inside an open bracket.
        val rest = stored.substring(at + 1).let { if (it.firstOrNull() == RLM || it.firstOrNull() == LRM) it.drop(1) else it }
        // The forms the key can write: either bracket; the closing key also with either mark after it.
        val forms = when {
            judged == ')' || layouts.size > 1 -> listOf("(", ")", "($RLM", ")$RLM", "($LRM", ")$LRM")
            mixedOpen -> listOf("(", ")", "($RLM", ")$RLM")
            else -> listOf("(", ")")
        }
        if (failure?.startsWith("the key labelled") == true &&
            forms.none { form -> layouts.all { rtl -> follows.all { drawnShape(stored.substring(0, at) + form + rest + it, at, rtl) == judged } } }
        ) {
            val documented = judged == '(' && prior.count { it == '(' } > prior.count { it == ')' }
            return if (documented) Row("$text | NOT MENDED", null) else Row(text, "$failure; no form can mend it, and it is not the documented case")
        }
        return Row(text, failure)
    }

    private fun check(
        kind: Kind, label: Char, gap: Gap, byShape: Boolean, before: String, stored: String, caret: Pair<Int, Int>, at: Int, layouts: List<Boolean>,
        follows: List<String>, marks: Boolean, web: Boolean, plainMarks: Boolean = false,
    ): String? {
        if (at < 0) return "no bracket written"
        val picked = gap == Gap.PICKED
        // The direction mark the closing key may write right after its bracket (review 3), only where marks are written.
        val mark = stored.getOrNull(at + 1)?.takeIf { it == RLM || it == LRM }?.toString() ?: ""
        // Case 15 (setting off, by meaning): the opening key may take U+200F after it, so it is drawn opening (mirrored) at once
        // in a line drawn left to right ([MirzaParentheses.opensNeedsMark]).
        val meaningMark = !byShape && plainMarks && label == '(' && mark == RLM.toString()
        if (meaningMark && drawnShape(stored, at, rtl = false) != ')') return "the mark did not make the opening bracket draw opening: ${show(stored)}"
        if (mark.isNotEmpty() && !meaningMark && (!marks || (label != ')' && !web) || !byShape)) return "a mark after the bracket where none belongs: ${show(stored)}"
        // A typed space stays before the bracket (report A). After a word picked from the bar, the space the keyboard added
        // itself still moves behind a closing bracket («word) »); an opening bracket stays after it.
        val swapped = picked && label == ')'
        val expectedAt = if (swapped) before.length - 1 else before.length
        val expectedText = if (swapped) before.dropLast(1) + stored[at] + mark + " " else before + stored[at] + mark
        if (stored != expectedText) return "the key changed more than one bracket at the caret: before ${show(before)}, after ${show(stored)}"
        if (at != expectedAt) return "bracket at $at, expected $expectedAt"
        if (caret != (stored.length to stored.length)) return "caret $caret, expected ${stored.length}"
        if (!byShape) return if (stored[at] == label) null else "setting off: stored ${stored[at]} for the key «$label»"
        for (rtl in layouts) for (after in follows) {
            val drawn = drawnShape(stored + after, at, rtl)
            if (drawn != label) return "the key labelled «$label» draws «$drawn» in ${show(stored + after)} (stored ${stored[at]}, ${if (rtl) "rtl" else "ltr"} line, $kind)"
        }
        return null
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

    private fun show(text: String) = text.replace(" ", "·").replace("\n", "↵").replace("‏", "<RLM>").replace("\u200E", "<LRM>")

    private companion object {
        const val SWAP_PREF = "settings_key_bool_should_swap_punctuation_and_space"
        const val RLM = '\u200F'
        const val LRM = '\u200E'
    }
}
