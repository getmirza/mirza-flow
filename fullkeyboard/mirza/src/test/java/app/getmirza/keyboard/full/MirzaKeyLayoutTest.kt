package app.getmirza.keyboard.full

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR
import com.anysoftkeyboard.rx.TestRxSchedulers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import android.app.Activity
import java.io.File

/**
 * The owner's 26 Nov list on the real keyboard (keyboard/SPEC_TESTS.md, rows م۳, ظ۶, ع۱, ب۶):
 * 2. the language key keeps its place on every alphabet layout; a long press on space switches language (setting, on by default);
 * 3. every keyboard has the height of the Persian letters;
 * 7. the number and phone pads have backspace at the top of the right-hand column and enter at the bottom.
 * Driven through the real service on a fake field, the real view receives a touch, and the real settings page.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaKeyLayoutTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaSpaceLanguage.set(context, true)
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaSpaceLanguage.set(context, true)
        Keyboard.sMirzaNumberRowShown = true
    }

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()
    private fun keys() = kb.service.keys().keys
    private fun width() = kb.service.keys().minWidth.toDouble()

    /** The language key's left edge and width as shares of the keyboard's width. */
    private fun languageSpot(): Pair<Double, Double> {
        val key = keys().first { it.primaryCode == KeyCodes.MODE_ALPHABET }
        return key.x / width() to key.width / width()
    }

    // ---- The language key's place (owner, 26 Nov: "the position of the language-switch key changes") ----

    @Test
    fun `the language key has the same place and width on persian, english and arabic letters and on the symbols pages`() {
        MirzaSpaceLanguage.set(context, false)
        kb.closeAndOpen()
        val spots = linkedMapOf<String, Pair<Double, Double>>()
        spots["persian letters"] = languageSpot()
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("English: ${locale()}", locale().startsWith("en"))
        spots["english letters"] = languageSpot()
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("Arabic: ${locale()}", locale().startsWith("ar"))
        spots["arabic letters"] = languageSpot()
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("Persian again: ${locale()}", locale().startsWith("fa"))
        kb.press(KeyCodes.MODE_SYMBOLS)
        spots["persian symbols"] = languageSpot()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("English from the Persian letters: ${locale()}", locale().startsWith("en"))
        kb.press(KeyCodes.MODE_SYMBOLS)
        spots["english symbols"] = languageSpot()

        val (left, width) = spots.values.first()
        for ((name, spot) in spots) {
            assertEquals("$name: left edge ${spot.first} against ${spots.keys.first()} $left", left, spot.first, 0.01)
            assertEquals("$name: width ${spot.second} against $width", width, spot.second, 0.01)
        }
        // Symbols at the left, then the comma, then the language key (owner, 4 Dec: the comma comes before the language
        // key): 12 and 9 per cent to its left, and it is a 9 per cent key, less the gaps between keys.
        assertTrue("the language key is the third key from the left: $left", left in 0.19..0.23)
        assertTrue("the language key is about a tenth wide: $width", width in 0.07..0.10)
    }

    // ---- Space and the language (owner, 26 Nov: "like Samsung"; 27 Nov: "You did not build language switching with
    // space correctly. Samsung's way: we hold the space bar and move left and right.") ----

    private fun longPress(key: Keyboard.Key) {
        kb.attachWindow()
        val view = kb.service.inputView as View
        val x = Keyboard.Key.getCenterX(key).toFloat()
        val y = Keyboard.Key.getCenterY(key).toFloat()
        val down = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(1500))
        TestRxSchedulers.foregroundAdvanceBy(1500)
        view.dispatchTouchEvent(MotionEvent.obtain(down, down + 1500, MotionEvent.ACTION_UP, x, y, 0))
        kb.idle()
    }

    private fun spaceKey() = keys().first { it.primaryCode == KeyCodes.SPACE }

    /** [MirzaSpaceLanguageSlideTest] has the slide itself; here the default and the long press that no longer switches. */
    @Test
    fun `the space language setting is on by default and a long press on the space bar switches no language`() {
        assertTrue("the setting is on by default", MirzaSpaceLanguage.isOn(context))
        assertTrue("and read into memory", MirzaSpaceLanguage.on)
        assertTrue("Persian first: ${locale()}", locale().startsWith("fa"))
        longPress(spaceKey())
        assertTrue("a long press on space keeps Persian: ${locale()}", locale().startsWith("fa"))
        longPress(spaceKey())
        assertTrue("again: ${locale()}", locale().startsWith("fa"))
    }

    @Test
    fun `the space language setting is kept when turned off and a long press still switches nothing`() {
        MirzaSpaceLanguage.set(context, false)
        kb.settle()
        assertTrue("off in memory", !MirzaSpaceLanguage.on)
        assertTrue("the setting reads off after a restart", !MirzaSpaceLanguage.isOn(context))
        MirzaSpaceLanguage.load(context)
        assertTrue("and loads as off", !MirzaSpaceLanguage.on)
        longPress(spaceKey())
        assertTrue("no language change: ${locale()}", locale().startsWith("fa"))
        MirzaSpaceLanguage.set(context, true)
        assertTrue(MirzaSpaceLanguage.on)
    }

    @Test
    fun `the space language setting is in the layout and keys page of the settings`() {
        val title = tr("روش تغییر زبان", "Language switching")
        val page = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[2].view!!
        assertTrue("the layout page has «$title»", kb.views(page).any { (it as? TextView)?.text == title })
    }

    // ---- Height (owner, 26 Nov: "the height of the symbol keys changes in English") ----

    @Test
    fun `every keyboard has the height of the persian letters`() {
        val reference = kb.service.keys().height
        assertTrue("the Persian letters have a height", reference > 0)
        val heights = linkedMapOf<String, Int>()
        heights["persian letters"] = kb.service.keys().height
        kb.press(KeyCodes.MODE_ALPHABET)
        heights["english letters"] = kb.service.keys().height
        kb.press(KeyCodes.MODE_ALPHABET)
        heights["arabic letters"] = kb.service.keys().height
        kb.press(KeyCodes.MODE_ALPHABET)
        kb.press(KeyCodes.MODE_SYMBOLS)
        heights["persian symbols"] = kb.service.keys().height
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        kb.press(KeyCodes.MODE_SYMBOLS)
        heights["english symbols"] = kb.service.keys().height
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        kb.open(field(EditorInfo.TYPE_CLASS_NUMBER))
        heights["number pad"] = kb.service.keys().height
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
        heights["phone pad"] = kb.service.keys().height
        for ((name, height) in heights) assertEquals("$name: height $height against the Persian letters $reference", reference, height)
    }

    /**
     * The rows of the keyboard now showing, top to bottom: each row's top and its key height. Owner, 4 Dec: the number
     * row and the space row are shorter than the letter rows, so a keyboard no longer has one key height; each row has.
     */
    private fun rowHeights(): List<Pair<Int, Int>> = keys().groupBy { it.y }.toSortedMap().map { (y, row) ->
        val heights = row.map { it.height }.toSet()
        assertEquals("the row at $y has one key height: $heights", 1, heights.size)
        y to heights.single()
    }

    /** The letter rows have one height, the space row is shorter, and the number row (when shown) is the shortest. */
    private fun assertLetterRows(name: String, rows: List<Pair<Int, Int>>, numberRow: Boolean) {
        val heights = rows.map { it.second }
        assertEquals("$name: rows $rows", if (numberRow) 5 else 4, heights.size)
        val letters = heights.subList(if (numberRow) 1 else 0, heights.size - 1)
        assertEquals("$name: the three letter rows have one height: $heights", 1, letters.toSet().size)
        assertTrue("$name: the space row is shorter than the letter rows: $heights", heights.last() < letters[0])
        if (numberRow) assertTrue("$name: the number row is shorter than the space row: $heights", heights.first() < heights.last())
        // Shares of the letter key, whatever its height here (38/48 and 44/48, a pixel of rounding).
        assertEquals("$name: space row share $heights", letters[0] * 44.0 / 48, heights.last().toDouble(), 1.0)
        if (numberRow) assertEquals("$name: number row share $heights", letters[0] * 38.0 / 48, heights.first().toDouble(), 1.0)
    }

    /**
     * Review, 4 Dec: in landscape a letter key is 35dp, not 48dp. With fixed 38dp and 44dp the number row and the space
     * row were taller than the letters there; as shares of the letter key they stay shorter, in every language.
     */
    @Test
    @Config(qualifiers = "w891dp-h411dp-land-mdpi")
    fun `in landscape the number row and the space row stay shorter than the letter rows in every language`() {
        assertEquals(android.content.res.Configuration.ORIENTATION_LANDSCAPE, context.resources.configuration.orientation)
        val reference = rowHeights()
        assertLetterRows("landscape: Persian letters", reference, numberRow = true)
        val portraitLetterKey = 48 // default_key_height at this density; values-land has 35
        assertTrue("landscape letter keys are shorter than in portrait: $reference", reference[1].second < portraitLetterKey)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("landscape: Persian symbols", reference, rowHeights())
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("English: ${locale()}", locale().startsWith("en"))
        assertEquals("landscape: English letters", reference, rowHeights())
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("Arabic: ${locale()}", locale().startsWith("ar"))
        assertEquals("landscape: Arabic letters", reference, rowHeights())
    }

    /** A pad really shows; its four rows share the height [total] equally (a pixel of rounding) and end at the bottom. */
    private fun assertPadRows(name: String, id: String, total: Int) {
        assertEquals("$name shows", id, kb.service.keys().keyboardId.toString())
        val rows = rowHeights()
        val heights = rows.map { it.second }
        assertEquals("$name: four rows $rows", 4, rows.size)
        assertTrue("$name: equal rows $heights", heights.max() - heights.min() <= 1)
        assertEquals("$name: the last row ends at the bottom $rows", total, rows.last().first + rows.last().second)
        assertEquals("$name: height", total, kb.service.keys().height)
    }

    @Test
    fun `every letters layout and symbols page has the rows of the persian letters, at each keyboard height setting`() {
        val zoom = AnyApplication.prefs(context).getInteger(AskR.string.settings_key_zoom_percent_in_portrait, AskR.integer.settings_default_zoom_percent_in_portrait)
        for (percent in MirzaKeyboardHeight.PERCENTS) {
            zoom.set(percent)
            // A new keyboard service, as after the process starts: in a test a pad shows only before the first settings change.
            kb.stop()
            kb.start()
            val reference = rowHeights()
            val total = kb.service.keys().height
            assertLetterRows("$percent%: Persian letters", reference, numberRow = true)
            kb.open(field(EditorInfo.TYPE_CLASS_NUMBER))
            kb.settle()
            assertPadRows("$percent%: number pad", "numbers_symbols_keyboard", total)
            kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
            kb.settle()
            assertPadRows("$percent%: phone pad", "phone_symbols_keyboard", total)
            kb.open(kb.textField())
            kb.settle()
            assertEquals("$percent%: the Persian letters again", reference, rowHeights())
            kb.press(KeyCodes.MODE_SYMBOLS)
            assertEquals("$percent%: Persian symbols", reference, rowHeights())
            kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
            kb.press(KeyCodes.MODE_ALPHABET)
            assertTrue("English: ${locale()}", locale().startsWith("en"))
            assertEquals("$percent%: English letters", reference, rowHeights())
            kb.press(KeyCodes.MODE_SYMBOLS)
            assertEquals("$percent%: English symbols", reference, rowHeights())
            kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
            kb.press(KeyCodes.MODE_ALPHABET)
            assertTrue("Arabic: ${locale()}", locale().startsWith("ar"))
            assertEquals("$percent%: Arabic letters", reference, rowHeights())
            kb.press(KeyCodes.MODE_ALPHABET)
            assertTrue("back to Persian: ${locale()}", locale().startsWith("fa"))
        }
        zoom.set(100)
    }

    /**
     * With the number row off the letters have four rows. The symbols pages keep their digit row (Samsung, owner 27 Nov:
     * "in English and in Persian the symbols are the same in number"): their five rows take the letters' height together,
     * each row keeping its share (owner, 4 Dec), so English and Persian symbols have the same rows. A pad's four rows
     * share the height equally.
     */
    @Test
    fun `with the number row off the symbols pages keep their row shares and english symbols match persian symbols`() {
        MirzaNumberRow.set(context, false)
        kb.stop()
        kb.start()
        val reference = rowHeights()
        val total = kb.service.keys().height
        assertLetterRows("Persian letters", reference, numberRow = false)
        assertPadRowsAfterLetters(total)
        kb.press(KeyCodes.MODE_SYMBOLS)
        val persianSymbols = rowHeights()
        val heights = persianSymbols.map { it.second }
        assertEquals("the Persian symbols keep five rows: $persianSymbols", 5, heights.size)
        assertEquals("the height of the letters", total, kb.service.keys().height)
        assertEquals("the last row ends at the bottom: $persianSymbols", total, persianSymbols.last().first + heights.last())
        assertTrue("the three middle rows are equal: $heights", heights.subList(1, 4).max() - heights.subList(1, 4).min() <= 1)
        assertTrue("the digit row is the shortest, then the space row: $heights", heights[0] < heights[4] && heights[4] < heights[1])
        assertTrue("every row is shorter than a letter row of the letters: $heights", heights.max() < reference[0].second)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("English: ${locale()}", locale().startsWith("en"))
        assertEquals("English letters", reference, rowHeights())
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertTrue("English symbols keep their digits", keys().any { it.primaryCode == '1'.code })
        assertEquals("English symbols", persianSymbols, rowHeights())
        MirzaNumberRow.set(context, true)
    }

    /** The phone pad over four-row letters, then back to the letters. */
    private fun assertPadRowsAfterLetters(total: Int) {
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
        kb.settle()
        assertPadRows("phone pad with the number row off", "phone_symbols_keyboard", total)
        kb.open(kb.textField())
        kb.settle()
        assertTrue("the letters again: ${locale()}", keys().any { it.primaryCode == KeyCodes.SHIFT })
    }

    // ---- Symbols (owner, 27 Nov: "in English and in Persian the symbols are the same in number", Samsung) ----

    /** Each row, top to bottom: its top and its key count. */
    private fun rows(): List<Pair<Int, Int>> = keys().groupBy { it.y }.toSortedMap().map { (y, row) -> y to row.size }

    private fun codes() = keys().map { it.primaryCode }.toSet()

    @Test
    fun `english symbols have the rows of the persian symbols on both pages`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        val persian1 = rows()
        kb.press(KeyCodes.MODE_SYMBOLS)
        val persian2 = rows()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("English: ${locale()}", locale().startsWith("en"))
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("page 1: five rows like the Persian page", 5, rows().size)
        assertEquals("page 1 rows (top, keys)", persian1, rows())
        for (c in "1234567890+×÷=/_<>[]!@#\$%^&*()-'\":;,?") assertTrue("English page 1 has $c", c.code in codes())
        assertFalse("English page 1 has no Persian digits", 0x6F1 in codes())
        fun backLabel() = keys().first { it.primaryCode == KeyCodes.KEYBOARD_MODE_CHANGE }.label?.toString()
        assertEquals("the key back to the letters says ABC, like Samsung", "ABC", backLabel())
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("page 2 rows (top, keys)", persian2, rows())
        for (c in "`~\\|{}€£¥") assertTrue("English page 2 has $c", c.code in codes())
        assertEquals("page 2: the key back to the letters says ABC", "ABC", backLabel())
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertTrue("the page key goes back to page 1, not to a third page", '$'.code in codes() && '1'.code in codes())
        assertEquals("page 1 again (top, keys)", persian1, rows())
    }

    /** Owner, 27 Nov: "the half-space key has become very messy and ugly" (◂|▸ drawn from three fonts). */
    @Test
    fun `the half-space key shows one icon, not a text of three characters, on the letters and both symbols pages`() {
        fun halfSpace() = keys().first { it.primaryCode == 0x200C }
        assertTrue("Persian letters: ${locale()}", locale().startsWith("fa"))
        for (page in listOf("letters", "symbols page 1", "symbols page 2")) {
            val key = halfSpace()
            assertTrue("$page: no text label, got '${key.label}'", key.label.isNullOrEmpty())
            assertTrue("$page: an icon", key.icon != null)
            kb.press(KeyCodes.MODE_SYMBOLS)
        }
    }

    /** Owner, 27 Nov: "when you register it among the keyboards there must be just one", not one per language. */
    @Test
    fun `the phone lists one mirza keyboard, not one per language`() {
        assertTrue(com.anysoftkeyboard.ime.AnySoftKeyboardKeyboardSwitchedListener.sMirzaOneSystemEntry)
    }

    /** Owner, 27 Nov (Samsung setup list still showed «انگلیسی»): the earlier per-language entries are cleared on start. */
    @Test
    fun `starting clears the per-language entries an earlier version added`() {
        val cleared = mutableListOf<String>()
        val real = MirzaOneSystemEntry.clear
        MirzaOneSystemEntry.clear = { _, id -> cleared += id }
        try {
            MirzaOneSystemEntry.start(context)
            assertEquals("the app start clears this keyboard's entries", listOf(MirzaOneSystemEntry.imeId(context)), cleared)
            assertEquals("the declared keyboard id", "app.getmirza.keyboard/app.getmirza.qalam.FlowKeyboardService", cleared.single())
            cleared.clear()
            kb.stop()
            kb.start()
            assertEquals("the keyboard's own start clears them too", 1, cleared.size)
        } finally {
            MirzaOneSystemEntry.clear = real
        }
    }

    @Test
    fun `the heights stay equal with the number row off`() {
        MirzaNumberRow.set(context, false)
        kb.closeAndOpen()
        val reference = kb.service.keys().height
        kb.press(KeyCodes.MODE_ALPHABET)
        assertEquals("English with the number row off", reference, kb.service.keys().height)
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
        assertEquals("phone pad with the number row off", reference, kb.service.keys().height)
        MirzaNumberRow.set(context, true)
    }

    // ---- Long-press popups of the diacritics (owner's look feedback, 4 Dec: bare marks cannot be told apart) ----

    private object PopupDimens : com.anysoftkeyboard.keyboards.KeyboardDimens {
        override fun getKeyboardMaxWidth() = 1080
        override fun getKeyHorizontalGap() = 0f
        override fun getRowVerticalGap() = 0f
        override fun getNormalKeyHeight() = 100
        override fun getSmallKeyHeight() = 80
        override fun getLargeKeyHeight() = 120
        override fun getPaddingBottom() = 0f
    }

    @Test
    fun `the long-press popup of the period shows each diacritic on a kashida line and types the mark alone`() {
        val addOn = AnyApplication.getKeyboardFactory(context).enabledAddOn
        // Owner, 14 Dec 2026: the marks are only under «.» now («ک» and «گ» repeated them).
        for (code in listOf('.'.code)) {
            val characters = keys().first { it.primaryCode == code }.popupCharacters.toString()
            val marks = characters.filter { Character.getType(it) == Character.NON_SPACING_MARK.toInt() }
            assertTrue("${code.toChar()} offers diacritics: $characters", marks.length >= 5)
            val popup = com.anysoftkeyboard.keyboards.AnyPopupKeyboard(addOn, context, characters, PopupDimens, "popup")
            assertEquals("${code.toChar()}: one popup key per character", characters.length, popup.keys.size)
            for (key in popup.keys) {
                val typed = key.primaryCode.toChar()
                val label = key.label.toString()
                assertEquals("the key of $label types one character", 1, key.codesCount)
                if (typed in marks) {
                    assertEquals("the mark U+%04X is shown on a kashida (tatweel) line".format(typed.code), if (typed == '\u0650' || typed == '\u064D') "\u0640$typed" else "\u0640$typed\u0640", label)
                    assertTrue("drawn as one character, at the key text size", com.anysoftkeyboard.keyboards.AnyPopupKeyboard.mirzaIsMarkLabel(label))
                } else {
                    assertEquals("any other character is shown as itself", typed.toString(), label)
                    assertFalse(com.anysoftkeyboard.keyboards.AnyPopupKeyboard.mirzaIsMarkLabel(label))
                }
            }
            assertEquals("every mark of ${code.toChar()} has its key", marks.toSet(), popup.keys.map { it.primaryCode.toChar() }.filter { it in marks }.toSet())
        }
    }

    /**
     * Ali, 7 Dec 2026: the period's popup (3 rows of 5) put «؟» far from the finger; Gboard puts «؟» and «!» nearest the
     * key. The popup starts above the key (the first cell, bottom row, over the key) or, from a key at the right edge,
     * mirrored (the first cell at the right end of the bottom row): «؟» is the nearest cell and «!» the next, and every
     * other character stays.
     */
    @Test
    fun `the period popup puts the question mark nearest the finger and the exclamation mark next`() {
        val addOn = AnyApplication.getKeyboardFactory(context).enabledAddOn
        val characters = keys().first { it.primaryCode == '.'.code }.popupCharacters.toString()
        val all = "\u064E\u064F\u0650\u0651\u064B\u064C\u064D\u0652\u061F!:-\u2026\u00AB\u00BB".toSet() + '\u061F'
        assertEquals("the same 15 characters as before", all.toSortedSet(), characters.toSortedSet())
        assertEquals(15, characters.length)
        for (mirrored in listOf(false, true)) {
            val popup = com.anysoftkeyboard.keyboards.AnyPopupKeyboard(addOn, context, characters, PopupDimens, "popup")
            if (mirrored) popup.mirrorKeys()
            val bottom = popup.keys.maxOf { it.y }
            val row = popup.keys.filter { it.y == bottom }
            val nearest = if (mirrored) row.sortedByDescending { it.x } else row.sortedBy { it.x }
            assertEquals("mirrored=$mirrored: the nearest cell", '؟'.code, nearest[0].primaryCode)
            assertEquals("mirrored=$mirrored: the next cell", '!'.code, nearest[1].primaryCode)
            // Ali, 7 Dec: the punctuation fills the cells nearest the key (the bottom row, then spills up); the 8 vowel marks are further up.
            val ordered = popup.keys.sortedWith(compareBy({ -it.y }, { if (mirrored) -it.x else it.x })).map { it.primaryCode.toChar() }
            assertEquals("mirrored=$mirrored: punctuation nearest, in order", "\u061F!:-\u2026\u00AB\u00BB", ordered.take(7).joinToString(""))
            assertEquals("mirrored=$mirrored: the 8 vowel marks further up", "\u064E\u064F\u0650\u0651\u064B\u064C\u064D\u0652".toSet(), ordered.drop(7).toSet())
            val bottomRow = popup.keys.filter { it.y == bottom }.map { it.primaryCode.toChar() }.toSet()
            assertEquals("mirrored=$mirrored: the bottom row holds only punctuation", "\u061F!:-\u2026".toSet(), bottomRow)
        }
    }

    // ---- Number and phone pads (owner, 26 Nov: "backspace must be at the very top") ----

    private fun field(type: Int) = EditorInfo().apply {
        packageName = "ir.bank.mobile"
        inputType = type
    }

    /** The right-hand column, top to bottom, as the person sees it. */
    private fun rightColumn(): List<Int> {
        val right = keys().maxOf { it.x + it.width }
        return keys().filter { it.x + it.width == right }.sortedBy { it.y }.map { it.primaryCode }
    }

    @Test
    fun `the number and phone pads have backspace at the top right and enter at the bottom right`() {
        for ((name, info) in listOf("number" to field(EditorInfo.TYPE_CLASS_NUMBER), "phone" to field(EditorInfo.TYPE_CLASS_PHONE))) {
            kb.open(info)
            kb.settle()
            val column = rightColumn()
            assertEquals("$name pad: right column ${column.map { it.toChar() }}", KeyCodes.DELETE, column.first())
            assertEquals("$name pad: enter at the bottom right", KeyCodes.ENTER, column.last())
            val codes = keys().map { it.primaryCode }.toSet()
            for (digit in '0'..'9') assertTrue("$name pad has $digit", digit.code in codes)
        }
    }

    /** Review (PR #75): a symbols page with the letters' row count has the letters' row positions, pixel for pixel. */
    @Test
    fun `the persian symbols have the same row positions as the persian letters`() {
        fun rowTops() = keys().map { it.y }.distinct().sorted()
        val letters = rowTops()
        val lettersHeight = kb.service.keys().height
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertTrue("a Persian symbols page («؟»)", keys().any { it.primaryCode == '؟'.code })
        assertEquals("row positions of the Persian symbols", letters, rowTops())
        assertEquals("height of the Persian symbols", lettersHeight, kb.service.keys().height)
    }

    /** Review (PR #75): the language key and a space long press on a symbols page go to the next language, not the same one. */
    @Test
    fun `the language key on a persian symbols page goes to the next language`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertTrue("a Persian symbols page («؟»)", keys().any { it.primaryCode == '؟'.code })
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("from the symbols page the next language is English: ${locale()}", locale().startsWith("en"))
    }

    /** Owner, 27 Nov: the slide switches (MirzaSpaceLanguageSlideTest has the symbols page); the long press does not. */
    @Test
    fun `a long press on space on a persian symbols page switches no language`() {
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertTrue("a Persian symbols page («؟»)", keys().any { it.primaryCode == '؟'.code })
        longPress(spaceKey())
        assertTrue("still the Persian symbols page: ${locale()}", keys().any { it.primaryCode == '؟'.code })
    }

    /** Review (PR #75): the comma stays reachable on the number pad, on the long press of the period. */
    @Test
    fun `the number pad keeps the comma on the long press of the period`() {
        kb.open(field(EditorInfo.TYPE_CLASS_NUMBER))
        kb.settle()
        val period = keys().first { it.primaryCode == '.'.code }
        assertTrue("the period's long press offers a comma: ${period.popupCharacters}", period.popupCharacters?.contains(',') == true)
    }

    /** Review (PR #75): the e-mail row keeps the engine's shifted code of the @ key (comma when shifted). */
    @Test
    fun `the e-mail row keeps the shifted code of the at key`() {
        val row = File("../ime/app/src/main/res/xml/ext_kbd_bottom_row_aosp.xml").readText()
            .split("keyboard_mode_email").last().substringBefore("</Row>")
        assertTrue("@ key with shifted code 44: $row", Regex("codes=\"64\"[^>]*ask:shiftedCodes=\"44\"").containsMatchIn(row))
    }

    @Test
    fun `the number pad keeps the persian digits of a persian field`() {
        kb.open(field(EditorInfo.TYPE_CLASS_NUMBER))
        kb.settle()
        assertFalse("a number pad has no Persian letters", keys().any { it.primaryCode in 0x0600..0x06FF })
        assertTrue("the digit keys type", keys().any { it.primaryCode == '1'.code })
        kb.press('1'.code)
        assertEquals("1", kb.field.value)
    }

    // ---- The Persian shift (owner, 5 Dec: reverted narrowing — «سایز دکمه‌ی شیفت را برگردون») ----

    @Test
    fun `the persian shift is full width (15 percent) at the left edge with no extra gap before ط`() {
        assertTrue("starts on Persian letters: ${locale()}", locale().startsWith("fa"))
        val shift = keys().first { it.primaryCode == KeyCodes.SHIFT }
        val delete = keys().first { it.primaryCode == KeyCodes.DELETE }
        val taa = keys().first { it.primaryCode == 'ط'.code }
        val zaa = keys().first { it.primaryCode == 'ز'.code }
        val w = width()
        assertEquals("shift width matches backspace width (15%p)", delete.width.toDouble(), shift.width.toDouble(), 2.0)
        assertEquals("shift starts at the left edge, like ش above it", keys().first { it.primaryCode == 'ش'.code }.x.toDouble(), shift.x.toDouble(), 1.0)
        assertEquals("ط starts at 15%p", 0.15, taa.x / w, 0.01)
        val gap = taa.x - (shift.x + shift.width)
        val letterGap = zaa.x - (taa.x + taa.width)
        assertEquals("no extra empty gap before ط", letterGap.toDouble(), gap.toDouble(), 2.0)
    }

    // ---- No shift lock in Persian (owner, 5 Dec: «تو زبان انگلیسی چون حروف بزرگ دارد نیاز به لاک شدن شیفت وجود داره. اما تو
    // فارسی وجود نداره!») ----

    private fun doubleTapShift() {
        kb.press(KeyCodes.SHIFT, waitForApp = false)
        kb.press(KeyCodes.SHIFT, waitForApp = false)
        kb.idle()
    }

    @Test
    fun `in persian a double tap on shift does not lock it and shift serves one letter`() {
        assertTrue("starts on Persian letters: ${locale()}", locale().startsWith("fa"))
        doubleTapShift()
        assertFalse("no lock in Persian", kb.service.keys().isShiftLocked)
        assertFalse("the second tap turned shift off", kb.service.keys().isShifted)
        kb.press(KeyCodes.SHIFT)
        assertTrue("one tap turns shift on", kb.service.keys().isShifted)
        kb.press('ط'.code)
        assertFalse("shift served one letter and is off again", kb.service.keys().isShifted)
        assertFalse("still no lock", kb.service.keys().isShiftLocked)
    }

    @Test
    fun `in persian a long press on shift does not lock it`() {
        assertTrue(locale().startsWith("fa"))
        kb.service.onPress(KeyCodes.SHIFT)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
        kb.service.onKey(KeyCodes.SHIFT, kb.service.keys().keys.first { it.primaryCode == KeyCodes.SHIFT }, 0, intArrayOf(KeyCodes.SHIFT), true)
        kb.service.onRelease(KeyCodes.SHIFT)
        kb.idle()
        assertFalse("no lock after a long press in Persian", kb.service.keys().isShiftLocked)
    }

    @Test
    fun `in arabic a double tap on shift does not lock it, and english does not open in caps lock after`() {
        repeat(4) { if (!locale().startsWith("ar")) kb.press(KeyCodes.MODE_ALPHABET) }
        assertTrue("on Arabic letters: ${locale()}", locale().startsWith("ar"))
        doubleTapShift()
        assertFalse("no lock in Arabic", kb.service.keys().isShiftLocked)
        repeat(4) { if (!locale().startsWith("en")) kb.press(KeyCodes.MODE_ALPHABET) }
        assertFalse("English is not in caps lock", kb.service.keys().isShiftLocked)
    }

    @Test
    fun `in english a long press on shift still locks it`() {
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue(locale().startsWith("en"))
        kb.service.onPress(KeyCodes.SHIFT)
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
        kb.service.onKey(KeyCodes.SHIFT, kb.service.keys().keys.first { it.primaryCode == KeyCodes.SHIFT }, 0, intArrayOf(KeyCodes.SHIFT), true)
        kb.service.onRelease(KeyCodes.SHIFT)
        kb.idle()
        assertTrue("caps lock after a long press in English", kb.service.keys().isShiftLocked)
    }

    @Test
    fun `in english a double tap on shift still locks it`() {
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue("on English letters: ${locale()}", locale().startsWith("en"))
        doubleTapShift()
        assertTrue("caps lock in English", kb.service.keys().isShiftLocked)
    }

    @Test
    fun `persian suggestions are laid out right-to-left with best word rightmost, english left-to-right`() {
        val cv = kb.views((kb.service.inputView as android.view.View).rootView)
            .filterIsInstance<com.anysoftkeyboard.keyboards.views.CandidateView>().single()
        cv.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(360, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(44, android.view.View.MeasureSpec.EXACTLY),
        )
        cv.layout(0, 0, 360, 44)
        val canvas = android.graphics.Canvas(android.graphics.Bitmap.createBitmap(360, 44, android.graphics.Bitmap.Config.ARGB_8888))

        // Persian (starts in fa): best word (index 0) is rightmost.
        cv.setSuggestions(listOf("سلام", "سالم", "سلم"), 0)
        cv.draw(canvas)
        assertTrue(
            "Persian RTL: x0=${cv.getWordXForTests(0)} > x1=${cv.getWordXForTests(1)} > x2=${cv.getWordXForTests(2)}",
            cv.getWordXForTests(0) > cv.getWordXForTests(1) && cv.getWordXForTests(1) > cv.getWordXForTests(2),
        )

        // English: best word (index 0) is leftmost.
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue(locale().startsWith("en"))
        cv.setSuggestions(listOf("hello", "help", "held"), 0)
        cv.draw(canvas)
        assertTrue(
            "English LTR: x0=${cv.getWordXForTests(0)} < x1=${cv.getWordXForTests(1)} < x2=${cv.getWordXForTests(2)}",
            cv.getWordXForTests(0) < cv.getWordXForTests(1) && cv.getWordXForTests(1) < cv.getWordXForTests(2),
        )
    }
}
