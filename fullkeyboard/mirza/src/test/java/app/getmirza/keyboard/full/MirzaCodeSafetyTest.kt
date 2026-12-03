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
 * Spec پ۱۵, پ۱۶ after review 1 of K1: Ctrl and Alt never wait unseen (they live on the code page and on the letters
 * reached straight from it, where the top bar shows them; anything else clears them), the edit page offers no copy or
 * cut in a sensitive field, undo and redo carry the same meta bits as the code page's Ctrl, and a one-shot Shift is
 * used up by Ctrl+letter. The real keyboard on a fake field. What and why: keyboard/CODE_AND_MATH.md.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaCodeSafetyTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        AppLanguage.current = Lang.FA
        MirzaSymbolStore.resetForTests()
        kb.start(emptyMap())
        if (kb.voiceView.visibility == View.VISIBLE) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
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
    private fun label(code: Int) = keys().first { it.primaryCode == code }.label.toString()
    private fun barNames() = kb.buttons(bar()).map(kb::name)

    private fun openEditPage() {
        val w = 411
        val h = kb.service.keys().height + kb.service.resources.getDimensionPixelSize(AskR.dimen.candidate_strip_height)
        kb.askContainer.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        kb.askContainer.layout(0, 0, w, h)
        kb.tap(bar(), tr("بیشتر", "More"))
        kb.tap(bar(), tr("انتخاب", "Select"))
    }

    /** Arms Ctrl on the code page and checks that nothing has been sent or written yet. */
    private fun armCtrl() {
        codePage()
        kb.press(MirzaCodeKeys.CTRL)
        assertEquals("[Ctrl]", label(MirzaCodeKeys.CTRL))
    }

    /** The next «c» is a plain letter: Ctrl is not waiting any more. */
    private fun assertCtrlGone(why: String) {
        val events = kb.field.keyDowns.size
        val before = kb.field.value
        if (keys().none { it.primaryCode == 'c'.code }) {
            if (keys().none { it.primaryCode == 'ص'.code }) kb.press(KeyCodes.KEYBOARD_MODE_CHANGE) // from a symbols page
            english()
        }
        kb.press('c'.code)
        assertEquals("$why: «c» is written", before + "c", kb.field.value)
        assertEquals("$why: no key event with Ctrl", events, kb.field.keyDowns.size)
        assertFalse("$why: the bar does not show Ctrl", barNames().contains(MirzaCodeChipView.armedName(ctrl = true, alt = false)))
        kb.field.appReplace("")
        kb.idle()
    }

    // ---- پ۱۶: Ctrl and Alt never wait unseen ----

    @Test
    fun `پ۱۶ Ctrl is cleared by another symbols page, another language, the voice page, a closed keyboard and a new field`() {
        english()
        armCtrl()
        kb.press(KeyCodes.MODE_SYMBOLS) // the first symbols page
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        assertCtrlGone("by way of a symbols page")

        armCtrl()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE) // straight to the letters: still armed
        kb.press(KeyCodes.MODE_ALPHABET) // another language
        english()
        assertCtrlGone("after a language change")

        armCtrl()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.tap(bar(), tr("حالت صوتی", "Voice mode")) // the voice page opens
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        assertCtrlGone("after the voice page opened")

        armCtrl()
        kb.closeAndOpen()
        assertCtrlGone("after the keyboard closed and opened in the same field")

        armCtrl()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.closeAndOpen()
        assertCtrlGone("armed on the letters, after the keyboard closed")

        armCtrl()
        kb.press(MirzaCodeKeys.ALT)
        kb.open(EditorInfo().apply { packageName = "com.example.other"; inputType = EditorInfo.TYPE_CLASS_TEXT })
        assertCtrlGone("in a new field")
        codePage()
        assertEquals("the keys show nothing armed", "Ctrl" to "Alt", label(MirzaCodeKeys.CTRL) to label(MirzaCodeKeys.ALT))
    }

    @Test
    fun `پ۱۶ on the letters reached from the code page the bar shows the armed Ctrl, and a tap on it cancels`() {
        english()
        kb.type("ab") // a word is being typed: the suggestions have the bar
        armCtrl()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        val armed = MirzaCodeChipView.armedName(ctrl = true, alt = false)
        assertTrue("the bar says Ctrl is waiting: ${barNames()}", barNames().contains(armed))
        kb.tap(bar(), armed)
        assertCtrlGone("after the tap on the bar")

        // Used by a letter: the bar's mark goes with it.
        armCtrl()
        kb.press(MirzaCodeKeys.ALT)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        assertTrue(barNames().contains(MirzaCodeChipView.armedName(ctrl = true, alt = true)))
        val events = kb.field.keyDowns.size
        kb.press('c'.code)
        assertEquals(1, kb.field.keyDowns.size - events)
        assertTrue(kb.field.keyDowns.last().let { it.isCtrlPressed && it.isAltPressed && it.keyCode == KeyEvent.KEYCODE_C })
        assertFalse("the mark is gone: ${barNames()}", barNames().any { it.startsWith("Ctrl") || it.startsWith("کنترل") })
        assertEquals("", kb.field.value)
    }

    @Test
    fun `پ۱۶ an armed Ctrl cannot be hidden by the tools toggle (K1 review 2)`() {
        english()
        kb.type("ab")
        armCtrl()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        val armed = MirzaCodeChipView.armedName(ctrl = true, alt = false)
        assertTrue("the bar says Ctrl is waiting: ${barNames()}", barNames().contains(armed))
        assertFalse(
            "no toggle can hide it while armed: ${barNames()}",
            barNames().any { it == tr("ابزارها", "Tools") || it == tr("پیشنهادها", "Suggestions") },
        )
        kb.tap(bar(), armed)
        assertCtrlGone("after the tap on the bar")
    }

    // ---- پ۱۶: a one-shot Shift is used up by Ctrl+letter ----

    @Test
    fun `پ۱۶ Shift before a letter with Ctrl armed sends Ctrl+Shift+letter, and the next letter is small`() {
        english()
        kb.type("a")
        armCtrl()
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.SHIFT)
        val events = kb.field.keyDowns.size
        kb.press('s'.code)
        assertEquals(1, kb.field.keyDowns.size - events)
        val e = kb.field.keyDowns.last()
        assertTrue("Ctrl+Shift+S, as a PC keyboard sends it", e.keyCode == KeyEvent.KEYCODE_S && e.isCtrlPressed && e.isShiftPressed)
        kb.press('s'.code)
        assertEquals("Shift was used by the shortcut: the next letter is small", "as", kb.field.value)
    }

    // ---- پ۱۵: undo and redo are the same Ctrl as the code page's ----

    @Test
    fun `پ۱۵ undo and redo carry the left Ctrl and left Shift bits on the key down and the key up`() {
        kb.type("سلام")
        kb.space()
        openEditPage()
        val ctrl = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        val shift = KeyEvent.META_SHIFT_ON or KeyEvent.META_SHIFT_LEFT_ON
        for ((name, meta) in listOf("برگرد" to ctrl, "دوباره" to (ctrl or shift))) {
            val downs = kb.field.keyDowns.size
            val ups = kb.field.keyUps.size
            kb.tap(kb.editPanel.view, name)
            assertEquals("$name: one key down and one key up", 1 to 1, (kb.field.keyDowns.size - downs) to (kb.field.keyUps.size - ups))
            for (e in listOf(kb.field.keyDowns.last(), kb.field.keyUps.last())) {
                assertEquals("$name is the Z key", KeyEvent.KEYCODE_Z, e.keyCode)
                assertEquals("$name: the meta bits of action ${e.action}", meta, e.metaState)
                assertEquals("$name: no repeat", 0, e.repeatCount)
            }
        }
    }

    // ---- پ۱۵: no copy and no cut in a sensitive field ----

    @Test
    fun `پ۱۵ in a password or another sensitive field the edit page has no copy and no cut, and the other buttons work`() {
        val text = EditorInfo.TYPE_CLASS_TEXT
        val fields = mapOf(
            "password" to (text or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD),
            "visible password" to (text or EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD),
            "web password" to (text or EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD),
            "number password" to (EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD),
            "phone" to EditorInfo.TYPE_CLASS_PHONE,
            "e-mail" to (text or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS),
        )
        val copy = MirzaEditPanel.name(EditAction.COPY)
        val cut = MirzaEditPanel.name(EditAction.CUT)
        for ((what, type) in fields) {
            kb.open(EditorInfo().apply { packageName = "com.example.bank"; inputType = type })
            if (kb.voiceView.visibility == View.VISIBLE) kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
            kb.field.menuActions.clear()
            kb.field.pasteText = "1"
            openEditPage()
            val page = kb.editPanel.view
            assertEquals("$what: the edit page opens", View.VISIBLE, page.visibility)
            val names = kb.buttons(page).map(kb::name)
            assertEquals("$what: every button but copy and cut", EditAction.values().map(MirzaEditPanel::name).toSet() + MirzaEditPanel.KEYS - copy - cut, names.toSet())
            // The hidden buttons do nothing even when something clicks them.
            kb.views(page).filter { kb.name(it) == copy || kb.name(it) == cut }.forEach { it.performClick() }
            val keysBefore = kb.field.keyDowns.size
            for (name in names - MirzaEditPanel.KEYS) kb.tap(page, name)
            assertEquals("$what: select all and paste reached the app, copy and cut did not", listOf(android.R.id.selectAll, android.R.id.paste), kb.field.menuActions)
            assertEquals("$what: undo, redo and the six cursor keys were sent", 8, kb.field.keyDowns.size - keysBefore)
            kb.tap(page, MirzaEditPanel.KEYS)
        }
        // The control: an ordinary field has both.
        kb.open(kb.textField())
        openEditPage()
        assertTrue(kb.buttons(kb.editPanel.view).map(kb::name).containsAll(listOf(copy, cut)))
    }
}
