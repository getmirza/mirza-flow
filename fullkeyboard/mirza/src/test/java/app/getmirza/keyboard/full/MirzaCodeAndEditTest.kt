package app.getmirza.keyboard.full

import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.Lang
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.menny.android.anysoftkeyboard.R as AskR
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec پ۱۵–پ۱۹ (owner, 27 Nov: "writing math formulas, computer configs and shortcuts like Ctrl+C is hard on phone
 * keyboards"): the edit page, the code page with one-shot Ctrl and Alt, code mode per app, math on long presses, and
 * the names the screen reader says. The real keyboard on a fake field: key presses and taps on its own views, then
 * the text, the menu actions and the key events (with their meta state) the app received. What and why:
 * keyboard/CODE_AND_MATH.md.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaCodeAndEditTest {
    private val kb = KeyboardHarness()
    private val corrections = mapOf("سلم" to "سلام", "میروم" to "می‌روم")

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        AppLanguage.current = Lang.FA
        MirzaSymbolStore.resetForTests()
        kb.start(corrections)
        if (kb.voiceView.visibility == View.VISIBLE) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        assertEquals("the keyboard starts on the persian letters", "fa", language())
    }

    @After
    fun tearDown() {
        kb.stop()
        AppLanguage.current = Lang.FA
        MirzaSymbolStore.resetForTests()
        MirzaCodeModeStore.resetForTests()
    }

    private fun language() = kb.service.keys().defaultDictionaryLocale.orEmpty().take(2)
    private fun keys() = kb.service.keys().keys
    private fun bar() = kb.topBar.view
    private fun english() { repeat(4) { if (language() != "en") kb.press(KeyCodes.MODE_ALPHABET) }; assertEquals("en", language()) }
    private fun codePage() { kb.press(KeyCodes.MODE_SYMBOLS); kb.tap(bar(), tr("بیشتر", "More")); kb.tap(bar(), tr("صفحه‌ی کد", "Code page")) } // in «⋯» since 28 Nov
    private fun keyboardHeight() = kb.service.keys().height
    private fun label(code: Int) = keys().first { it.primaryCode == code }.label.toString()
    private fun app(name: String) = EditorInfo().apply { packageName = name; inputType = EditorInfo.TYPE_CLASS_TEXT }
    private fun switchName(on: Boolean) = MirzaCodeChipView.name(on)

    private fun sizeKeysFrame() {
        val w = 411
        val h = keyboardHeight() + kb.service.resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)
        kb.askContainer.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        kb.askContainer.layout(0, 0, w, h)
    }

    private fun openEditPage() {
        sizeKeysFrame()
        kb.tap(bar(), tr("بیشتر", "More"))
        kb.tap(bar(), tr("انتخاب", "Select"))
    }

    /** KEYCODE_C → "C": the names of Android's key codes, from its own constants. */
    private val keyNames: Map<Int, String> = KeyEvent::class.java.fields
        .filter { it.name.startsWith("KEYCODE_") }.associate { it.getInt(null) to it.name.removePrefix("KEYCODE_") }

    /** The key-down events the app got since the last call, as "Ctrl+Alt+Shift+KEYCODE" names. */
    private var seen = 0
    private fun newKeys(): List<String> = kb.field.keyDowns.drop(seen).map { e ->
        listOfNotNull("Ctrl".takeIf { e.isCtrlPressed }, "Alt".takeIf { e.isAltPressed }, "Shift".takeIf { e.isShiftPressed }, keyNames[e.keyCode] ?: e.keyCode.toString())
            .joinToString("+")
    }.also { seen = kb.field.keyDowns.size }

    // ---- پ۱۵: the edit page ----

    @Test
    fun `پ۱۵ «انتخاب» in «بیشتر» opens the edit page in the keys' frame with every button, and «کیبورد» closes it`() {
        openEditPage()
        val page = kb.editPanel.view
        assertEquals("the page is shown", View.VISIBLE, page.visibility)
        assertEquals("as tall as the keys: the keyboard keeps its height", keyboardHeight(), page.layoutParams.height)
        val names = kb.buttons(page).map(kb::name).toSet()
        assertEquals(EditAction.values().map(MirzaEditPanel::name).toSet() + MirzaEditPanel.KEYS, names)
        kb.tap(page, MirzaEditPanel.KEYS)
        assertEquals("the keys are back", View.GONE, page.visibility)
    }

    @Test
    fun `پ۱۵ select all, copy, cut and paste are the app's own menu actions`() {
        kb.type("سلام")
        kb.space()
        openEditPage()
        kb.field.pasteText = "دنیا"
        for (name in listOf("انتخاب همه", "کپی", "برش", "چسباندن")) kb.tap(kb.editPanel.view, name)
        assertEquals(listOf(android.R.id.selectAll, android.R.id.copy, android.R.id.cut, android.R.id.paste), kb.field.menuActions)
        assertEquals("the app pasted its clip at the cursor; the keyboard wrote nothing of its own", "سلام دنیا", kb.field.value)
    }

    @Test
    fun `پ۱۵ undo and redo send Ctrl+Z and Ctrl+Shift+Z, and the cursor buttons send their keys`() {
        kb.type("سلام")
        kb.space()
        openEditPage()
        newKeys()
        kb.tap(kb.editPanel.view, "برگرد")
        kb.tap(kb.editPanel.view, "دوباره")
        assertEquals(listOf("Ctrl+Z", "Ctrl+Shift+Z"), newKeys())
        for (name in listOf("چپ", "راست", "بالا", "پایین", "اول خط", "آخر خط")) kb.tap(kb.editPanel.view, name)
        assertEquals(listOf("DPAD_LEFT", "DPAD_RIGHT", "DPAD_UP", "DPAD_DOWN", "MOVE_HOME", "MOVE_END"), newKeys())
        assertEquals("nothing was typed by the buttons", "سلام ", kb.field.value)
    }

    @Test
    fun `پ۱۵ select word selects the word the cursor is in, in persian and in english`() {
        kb.field.appReplace("سلام دنیای خوب", cursor = 7)
        kb.idle()
        openEditPage()
        kb.tap(kb.editPanel.view, "انتخاب واژه")
        assertEquals("«دنیای»", 5 to 10, kb.field.selection)
        kb.field.appReplace("hello world", cursor = 11)
        kb.idle()
        kb.tap(kb.editPanel.view, "انتخاب واژه")
        assertEquals("the word before the cursor at the end of the text", 6 to 11, kb.field.selection)
        kb.field.appReplace("a  b", cursor = 2)
        kb.idle()
        kb.tap(kb.editPanel.view, "انتخاب واژه")
        assertEquals("between two spaces nothing is selected", 2 to 2, kb.field.selection)
    }

    // ---- پ۱۶: the code page, Ctrl and Alt ----

    @Test
    fun `پ۱۶ the code page opens from the symbols bar with every code key at the keyboard's height, and its keys write what they show`() {
        val height = keyboardHeight()
        // Owner, 4 Dec: the number row and the space row are shorter than the letter rows on every page, so the code page
        // is held to the letters row by row (the key heights of each row, top to bottom).
        fun rowHeights() = keys().groupBy { it.y }.toSortedMap().values.map { row -> row.map { it.height }.toSet() }
        val letterRows = rowHeights()
        codePage()
        val codes = keys().map { it.primaryCode }.toSet()
        for (c in "{}[]<>|\\~^&*=_`#$%@'\":;/?!") assertTrue("the code page has the key $c", c.code in codes)
        for (code in listOf(KeyCodes.TAB, KeyCodes.ESCAPE, MirzaCodeKeys.CTRL, MirzaCodeKeys.ALT, KeyCodes.ARROW_LEFT, KeyCodes.ARROW_RIGHT, KeyCodes.ARROW_UP, KeyCodes.ARROW_DOWN))
            assertTrue("the code page has the key $code", code in codes)
        // Owner, 5 Dec: inverted-T arrows (up directly above down, flanked by left/right) and PC-like Esc/Tab on left edge.
        val up = keys().first { it.primaryCode == KeyCodes.ARROW_UP }
        val down = keys().first { it.primaryCode == KeyCodes.ARROW_DOWN }
        val left = keys().first { it.primaryCode == KeyCodes.ARROW_LEFT }
        val right = keys().first { it.primaryCode == KeyCodes.ARROW_RIGHT }
        val esc = keys().first { it.primaryCode == KeyCodes.ESCAPE }
        val tab = keys().first { it.primaryCode == KeyCodes.TAB }
        assertTrue("up sits above down", up.y < down.y)
        assertEquals("up is aligned horizontally with down", down.x + down.width / 2.0, up.x + up.width / 2.0, 3.0)
        assertEquals("left, down, right share the same row", down.y, left.y)
        assertEquals("left, down, right share the same row", down.y, right.y)
        assertTrue("left < down < right", left.x < down.x && down.x < right.x)
        val leftEdge = keys().minOf { it.x }
        assertEquals("Esc sits at the top-left edge", leftEdge, esc.x)
        assertEquals("Tab sits at the left edge directly under Esc", leftEdge, tab.x)
        assertTrue("Tab is on the row below Esc", tab.y > esc.y)
        assertEquals("same keyboard height as the letters (owner's rule)", height, keyboardHeight())
        assertEquals("the key back to the Persian letters is named as on the symbols pages", "اب", label(KeyCodes.KEYBOARD_MODE_CHANGE))
        assertEquals("each row as tall as the same row of the letters", letterRows, rowHeights())
        // The code page writes every key exactly as labelled.
        kb.type("({[<>]})")
        assertEquals("({[<>]})", kb.field.value)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertTrue("the page key goes back to the first symbols page", '٪'.code in keys().map { it.primaryCode })
        kb.tap(bar(), tr("بیشتر", "More")); kb.tap(bar(), tr("صفحه‌ی کد", "Code page")) // in «⋯» since 28 Nov
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        assertTrue("«ABC» goes back to the letters", 'ص'.code in keys().map { it.primaryCode })
    }

    @Test
    fun `پ۱۶ Ctrl then c copies through the app's menu once, and the next letter is typed`() {
        english()
        codePage()
        assertEquals("the key back to the English letters", "ABC", label(KeyCodes.KEYBOARD_MODE_CHANGE))
        kb.press(MirzaCodeKeys.CTRL)
        assertEquals("the key shows it is armed", "[Ctrl]", label(MirzaCodeKeys.CTRL))
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE) // back to the letters: Ctrl stays armed
        newKeys()
        kb.press('c'.code)
        // Owner, 14 Dec 2026: Ctrl+C did nothing in many apps; in a text field it is the app's own copy.
        assertEquals(listOf(android.R.id.copy), kb.field.menuActions)
        assertEquals("no key event", emptyList<String>(), newKeys())
        assertEquals("no letter was written", "", kb.field.value)
        kb.press('c'.code)
        assertEquals("one shot: the next c is a letter", "c", kb.field.value)
        assertEquals(emptyList<String>(), newKeys())
        codePage()
        assertEquals("Ctrl is not armed any more", "Ctrl", label(MirzaCodeKeys.CTRL))
    }

    @Test
    fun `پ۱۶ Ctrl and Alt together, a second tap to disarm, and Tab, Esc, arrows and signs as key events`() {
        english()
        codePage()
        newKeys()
        kb.press(KeyCodes.TAB)
        kb.press(KeyCodes.ESCAPE)
        kb.press(KeyCodes.ARROW_LEFT)
        kb.press(KeyCodes.ARROW_UP)
        assertEquals("without Ctrl or Alt they are plain keys", listOf("TAB", "ESCAPE", "DPAD_LEFT", "DPAD_UP"), newKeys())
        kb.press(MirzaCodeKeys.CTRL)
        kb.press(MirzaCodeKeys.ALT)
        assertEquals("[Alt]", label(MirzaCodeKeys.ALT))
        kb.press(KeyCodes.TAB)
        assertEquals(listOf("Ctrl+Alt+TAB"), newKeys())
        assertEquals("Alt", label(MirzaCodeKeys.ALT))
        kb.press(MirzaCodeKeys.ALT)
        kb.press(KeyCodes.ARROW_LEFT)
        kb.press(MirzaCodeKeys.CTRL)
        kb.press('/'.code)
        kb.press(MirzaCodeKeys.CTRL)
        kb.press('{'.code)
        assertEquals(listOf("Alt+DPAD_LEFT", "Ctrl+SLASH", "Ctrl+Shift+LEFT_BRACKET"), newKeys())
        kb.press(MirzaCodeKeys.CTRL)
        kb.press(MirzaCodeKeys.CTRL)
        assertEquals("a second tap disarms", "Ctrl", label(MirzaCodeKeys.CTRL))
        kb.press('/'.code)
        assertEquals("/", kb.field.value)
        // Capital letters: Ctrl+Shift+S.
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        codePage()
        kb.press(MirzaCodeKeys.CTRL)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        newKeys()
        kb.press('S'.code)
        assertEquals(listOf("Ctrl+Shift+S"), newKeys())
    }

    @Test
    fun `پ۱۶ on the persian letters Ctrl uses the key of the persian PC keyboard, and a new field starts with nothing armed`() {
        codePage()
        kb.press(MirzaCodeKeys.CTRL)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        newKeys()
        kb.press('ز'.code)
        assertEquals("«ز» is on the C key of a Persian PC keyboard", listOf(android.R.id.copy), kb.field.menuActions)
        assertEquals("", kb.field.value)
        codePage()
        kb.press(MirzaCodeKeys.CTRL)
        kb.open(app("com.example.other"))
        kb.press('ز'.code)
        assertEquals("ز", kb.field.value)
    }

    // ---- Owner, 14 Dec 2026: the code keys row and shortcuts that work ----

    private fun codeKeysRow(): List<View> = kb.buttons(bar()).filter { kb.name(it) in rowNames }
    private val rowNames = MirzaCodeChipView.KEYS.map { it.third } + MirzaCodeChipView.SHORTCUTS.map { it.second }

    @Test
    fun `the code page shows a row of PC keys and shortcuts above the keyboard, and each one works`() {
        kb.type("سلام")
        kb.space()
        codePage()
        assertEquals("every key and shortcut is in the row", rowNames, codeKeysRow().map { kb.name(it) })
        newKeys()
        for (name in listOf("Esc", "Tab", tr("چپ", "Left"), "Home")) kb.tap(bar(), name)
        assertEquals(listOf("ESCAPE", "TAB", "DPAD_LEFT", "MOVE_HOME"), newKeys())
        kb.field.pasteText = "دنیا"
        for (name in listOf("انتخاب همه", "کپی", "برش", "چسباندن")) kb.tap(bar(), tr(name, name))
        assertEquals(listOf(android.R.id.selectAll, android.R.id.copy, android.R.id.cut, android.R.id.paste), kb.field.menuActions)
        kb.tap(bar(), tr("برگرد", "Undo"))
        assertEquals(listOf("Ctrl+Z"), newKeys())
    }

    @Test
    fun `Ctrl in the row lights up, and Ctrl then a selects all in a text field`() {
        codePage()
        kb.tap(bar(), "Ctrl")
        assertTrue("Ctrl is lit", codeKeysRow().first { kb.name(it) == "Ctrl" }.isSelected)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press('a'.code)
        assertEquals(listOf(android.R.id.selectAll), kb.field.menuActions)
        assertEquals("", kb.field.value)
    }

    @Test
    fun `in a terminal Ctrl then c stays a key event, so it can stop a program`() {
        kb.open(EditorInfo().apply { packageName = "com.termux"; inputType = android.text.InputType.TYPE_NULL })
        kb.tap(bar(), switchName(false)) // code mode on for the terminal: the row of keys shows on the letters
        kb.tap(bar(), "Ctrl")
        newKeys()
        kb.press('c'.code)
        assertEquals(listOf("Ctrl+C"), newKeys())
        assertEquals(emptyList<Int>(), kb.field.menuActions)
    }

    @Test
    fun `off code mode the row of keys is not shown`() {
        assertEquals(emptyList<String>(), codeKeysRow().map { kb.name(it) })
    }

    // ---- پ۱۷: code mode ----

    @Test
    fun `پ۱۷ on the code page a mark after a space stays where it is typed, and a word typed before is kept as typed`() {
        english()
        kb.type("hello")
        kb.space()
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press('.'.code)
        assertEquals("the ordinary pages move the mark to the word (the control of this test)", "hello. ", kb.field.value)
        kb.field.appReplace("")
        kb.idle()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.type("hello")
        kb.space()
        codePage()
        kb.press('.'.code)
        kb.space()
        kb.space()
        assertEquals("no space moved, none added, no period from two spaces", "hello .  ", kb.field.value)
    }

    @Test
    fun `پ۱۷ a terminal app is only offered code mode, and the person's choice is remembered for that app`() {
        kb.open(app("com.termux"))
        assertEquals("not by itself: the number row is still Persian", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        assertTrue("the bar offers code mode", kb.buttons(bar()).any { kb.name(it) == switchName(false) })
        kb.type("سلم")
        kb.space()
        assertEquals("still the ordinary keyboard: the word is corrected", "سلام ", kb.field.value)
        assertFalse("the offer goes at the first key", kb.buttons(bar()).any { kb.name(it) == switchName(false) })

        kb.field.appReplace("")
        kb.open(app("com.termux"))
        kb.tap(bar(), switchName(false))
        assertEquals("code mode: Latin digits on the Persian letters", "1234567890", kb.numberRow())
        kb.service.learnAsks.clear()
        kb.type("سلم")
        kb.space()
        kb.type("میروم")
        kb.space()
        kb.press('۱'.code)
        assertEquals("no correction, no half-space, a Latin digit", "سلم میروم 1", kb.field.value)
        assertEquals("nothing is offered for the word", emptyList<String>(), kb.service.strip())
        assertTrue("nothing may be learned: ${kb.service.learnAsks}", kb.service.learnAsks.none { it })
        assertFalse("code mode by choice", kb.service.mayLearnNow())

        kb.field.appReplace("")
        kb.open(app("com.example.notes"))
        assertEquals("another app: the ordinary keyboard", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        kb.type("سلم")
        kb.space()
        assertEquals("سلام ", kb.field.value)

        // The keyboard's process starts again: the choice comes from the phone.
        MirzaCodeModeStore.awaitIdle()
        kb.start(corrections)
        MirzaCodeModeStore.awaitIdle()
        if (kb.voiceView.visibility == View.VISIBLE) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.open(app("com.termux"))
        assertEquals("remembered for the terminal app", "1234567890", kb.numberRow())
        assertFalse("no offer once the person chose", kb.buttons(bar()).any { kb.name(it) == switchName(false) })
        assertTrue("active code-mode chip stays visible so it can be turned off", kb.buttons(bar()).any { kb.name(it) == switchName(true) })
        kb.open(app("com.example.notes"))
        assertEquals("۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
    }

    @Test
    fun `پ۱۷ the offer in a terminal app can be closed and does not come back`() {
        kb.open(app("org.connectbot"))
        kb.tap(bar(), tr("نه، ممنون", "No, thanks"))
        assertEquals("۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        kb.open(app("org.connectbot"))
        assertFalse(kb.buttons(bar()).any { kb.name(it) == switchName(false) })
        kb.open(app("com.sonelli.juicessh"))
        assertTrue("another terminal app is offered", kb.buttons(bar()).any { kb.name(it) == switchName(false) })
    }

    @Test
    fun `پ۱۷ the switch on the code page turns code mode on and off for any app, and a parenthesis key writes what it shows`() {
        assertFalse("an ordinary app gets no offer", kb.buttons(bar()).any { kb.name(it) == switchName(false) })
        codePage()
        kb.tap(bar(), switchName(false))
        assertTrue("the switch shows the choice", kb.buttons(bar()).any { kb.name(it) == switchName(true) })
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        assertEquals("1234567890", kb.numberRow())
        kb.type("میروم")
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press('('.code)
        kb.press(')'.code)
        assertEquals("the Persian symbols page writes the parentheses as shown, with no hidden mark", "میروم()", kb.field.value)
        kb.tap(bar(), tr("ابزارها", "Tools"))
        kb.tap(bar(), tr("بیشتر", "More")); kb.tap(bar(), tr("صفحه‌ی کد", "Code page")) // in «⋯» since 28 Nov
        kb.tap(bar(), switchName(true))
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        assertEquals("off again: Persian digits", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        kb.field.appReplace("")
        kb.idle()
        kb.type("میروم")
        kb.space()
        assertEquals("and the half-space rule works again", "می‌روم ", kb.field.value)
    }

    @Test
    fun `پ۱۷ a password field never gets code mode, also in an app where the person chose it`() {
        kb.open(app("com.termux"))
        kb.tap(bar(), switchName(false))
        assertEquals("1234567890", kb.numberRow())
        kb.open(EditorInfo().apply { packageName = "com.termux"; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        assertEquals("the password field keeps the layout's digits", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
    }

    @Test
    fun `پ۱۷ while code mode is on, the top bar keeps a visible chip on letters so one tap turns it off`() {
        kb.open(app("com.example.chat"))
        kb.press(MirzaCodeKeys.CODE_PAGE)
        kb.tap(bar(), switchName(false))
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE) // back to normal letters
        assertFalse("predictions off while code mode is on", kb.service.isPredictionOnForTests())
        assertEquals("code mode chip stays visible on letters", View.VISIBLE, kb.views(bar()).first { it.contentDescription == switchName(true) }.visibility)
        val close = kb.views(bar()).first { it.contentDescription == tr("خاموش کردن حالت کد", "Turn off code mode") }
        assertEquals("close button visible to turn code mode off", View.VISIBLE, close.visibility)
        close.performClick()
        kb.idle()
        assertTrue("predictions immediately restored", kb.service.isPredictionOnForTests())
        assertEquals("Persian digits restored", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
    }

    @Test
    fun `a terminal that says it is not a text field gets each key at once and no word help`() {
        // Termux by default: inputType TYPE_NULL. Holding the word until space made typing there slow (5 Dec).
        kb.open(EditorInfo().apply { packageName = "com.termux"; inputType = EditorInfo.TYPE_NULL })
        kb.type("سلم")
        assertEquals("each key reaches the terminal at once", "", kb.field.composingText)
        assertEquals("سلم", kb.field.value)
        kb.space()
        assertEquals("no correction", "سلم ", kb.field.value)
        assertEquals("nothing is offered for the word", emptyList<String>(), kb.service.strip())
        assertEquals("not code mode by itself: the number row is still Persian", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())

        kb.field.appReplace("")
        kb.open(app("com.example.notes"))
        kb.type("سلم")
        assertEquals("an ordinary text field still holds the word (the control of this test)", "سلم", kb.field.composingText)
    }

    @Test
    fun `in a terminal a space and a period stay where they were typed`() {
        // Review, 5 Dec: the space-period swap and two spaces to a period ran in Termux too («git add .» -> «git add. »).
        kb.open(EditorInfo().apply { packageName = "com.termux"; inputType = EditorInfo.TYPE_NULL })
        kb.press(KeyCodes.MODE_ALPHABET)
        assertEquals("en", kb.service.keys().defaultDictionaryLocale.orEmpty().take(2))
        kb.type("git add")
        kb.space()
        kb.press('.'.code)
        kb.space()
        kb.space()
        assertEquals("git add .  ", kb.field.value)
    }

    // ---- پ۱۸: math on long presses ----

    @Test
    fun `پ۱۸ long presses give the math signs, after the choices each key already had`() {
        // Persian letters: the number row keeps the other digit shape and its sign first.
        for ((key, old, math) in listOf(Triple('۲', "2@", '²'), Triple('۳', "3#", '³'), Triple('۸', "8*", '∞'), Triple('۰', "0)", '°'))) {
            val popup = keys().first { it.primaryCode == key.code }.popupCharacters.toString()
            assertEquals("$key keeps its choices first", old + math, popup)
            kb.longPress(key.code, math)
        }
        assertEquals("²³∞°", kb.field.value)
        kb.field.appReplace("")
        kb.idle() // the app's report reaches the keyboard on the letters, not on the symbols page opened next
        // Persian symbols page (ع۶: page 1 has the Latin digits while the letters show Persian ones).
        kb.press(KeyCodes.MODE_SYMBOLS)
        for ((key, math) in listOf('2' to '²', '3' to '³', '8' to '∞', '0' to '°', '=' to '≠', '<' to '≤', '>' to '≥', '+' to '±', '*' to '×', '/' to '√', '/' to '÷')) kb.longPress(key.code, math)
        assertEquals("²³∞°≠≤≥±×√÷", kb.field.value)
        assertTrue("the Latin digit offers its Persian digit first", keys().first { it.primaryCode == '2'.code }.popupCharacters.toString().startsWith("۲"))
        kb.press(KeyCodes.MODE_SYMBOLS) // page 2: Persian digits
        kb.field.appReplace("") // an emptied field sends the symbols page back to the letters (19 Dec): open page 2 again
        kb.idle()
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press(KeyCodes.MODE_SYMBOLS)
        for ((key, math) in listOf('۲' to '²', '۳' to '³', '۸' to '∞', '۰' to '°')) kb.longPress(key.code, math)
        assertEquals("²³∞°", kb.field.value)
        assertTrue("the Persian digit still offers its Latin digit first", keys().first { it.primaryCode == '۲'.code }.popupCharacters.toString().startsWith("2"))
        // English letters and symbols.
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        english()
        kb.field.appReplace("")
        kb.idle()
        for ((key, math) in listOf('2' to '²', '3' to '³', '8' to '∞', '0' to '°', 'p' to 'π')) kb.longPress(key.code, math)
        kb.press(KeyCodes.MODE_SYMBOLS)
        for ((key, math) in listOf('2' to '²', '3' to '³', '8' to '∞', '0' to '°', '=' to '≠', '<' to '≤', '>' to '≥', '+' to '±', '*' to '×', '/' to '√', '/' to '÷')) kb.longPress(key.code, math)
        assertEquals("²³∞°π²³∞°≠≤≥±×√÷", kb.field.value.replace(" ", ""))
    }

    // ---- پ۱۹: names for the screen reader ----

    private fun spoken(code: Int): String {
        val view = kb.service.inputView as AnyKeyboardViewBase
        return view.accessibilityNodeProvider!!.createAccessibilityNodeInfo(keys().indexOfFirst { it.primaryCode == code })!!.contentDescription?.toString().orEmpty()
    }

    @Test
    fun `پ۱۹ every key of the code page and every button of the edit page has a spoken name in persian and english`() {
        val persian = mapOf(
            MirzaCodeKeys.CTRL to "کنترل", MirzaCodeKeys.ALT to "آلت", KeyCodes.TAB to "تب", KeyCodes.ESCAPE to "اسکیپ",
            KeyCodes.ARROW_LEFT to "چپ", KeyCodes.ARROW_RIGHT to "راست", KeyCodes.ARROW_UP to "بالا", KeyCodes.ARROW_DOWN to "پایین",
            '{'.code to "آکولاد باز", '|'.code to "خط عمودی", '\\'.code to "ممیز وارونه", '~'.code to "مَد", '`'.code to "بک‌تیک", '='.code to "مساوی",
        )
        val english = mapOf(
            MirzaCodeKeys.CTRL to "Control", MirzaCodeKeys.ALT to "Alt", KeyCodes.TAB to "Tab", KeyCodes.ESCAPE to "Escape",
            KeyCodes.ARROW_LEFT to "Left", KeyCodes.ARROW_RIGHT to "Right", KeyCodes.ARROW_UP to "Up", KeyCodes.ARROW_DOWN to "Down",
            '{'.code to "Left brace", '|'.code to "Vertical bar", '\\'.code to "Backslash", '~'.code to "Tilde", '`'.code to "Backtick", '='.code to "Equals",
        )
        codePage()
        for ((lang, names) in listOf(Lang.FA to persian, Lang.EN to english)) {
            AppLanguage.current = lang
            for ((code, name) in names) assertEquals("$lang key $code", name, spoken(code))
            // A sign is never read as the bare character: every key of the page has a word.
            for (key in keys()) {
                val name = spoken(key.primaryCode)
                assertTrue("$lang: key ${key.primaryCode} «${key.label}» has a name of words: «$name»", name.length > 1 || key.primaryCode in listOf('('.code, ')'.code))
            }
        }
        AppLanguage.current = Lang.FA
        kb.press(MirzaCodeKeys.CTRL)
        assertEquals("the armed state is spoken", "کنترل، روشن", spoken(MirzaCodeKeys.CTRL))
        AppLanguage.current = Lang.EN
        assertEquals("Control, on", spoken(MirzaCodeKeys.CTRL))
        kb.press(MirzaCodeKeys.CTRL)
        // The math signs of the long presses.
        for ((lang, names) in listOf(Lang.FA to listOf("توان دو", "توان سه", "رادیکال", "عدد پی", "نامساوی", "کوچک‌تر یا مساوی", "بزرگ‌تر یا مساوی", "مثبت و منفی", "ضرب", "تقسیم", "بی‌نهایت", "درجه"),
            Lang.EN to listOf("Squared", "Cubed", "Square root", "Pi", "Not equal", "Less than or equal", "Greater than or equal", "Plus or minus", "Times", "Divided by", "Infinity", "Degree"))) {
            AppLanguage.current = lang
            assertEquals(names, "²³√π≠≤≥±×÷∞°".map { MirzaKeyNames.of(it.code, it.toString(), null, false, false) })
        }
        // The edit page: a word for every button in both languages, and the arrows are not read as arrows.
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        for (lang in listOf(Lang.FA, Lang.EN)) {
            AppLanguage.current = lang
            kb.service.setInputView(kb.service.onCreateInputView())
            openEditPage()
            val names = kb.buttons(kb.editPanel.view).map(kb::name)
            assertEquals("$lang: one name per button", 14, names.toSet().size)
            assertTrue("$lang: $names", names.all { n -> n.length > 1 && n.none { it in "←→↑↓⇤⇥" } })
            assertTrue(names.contains(if (lang == Lang.FA) "انتخاب همه" else "Select all"))
        }
    }
}
