package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.Lang
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * C3 (spec ا۵, م۸; keyboard/SPEC_TESTS.md): names for the screen reader on every key and top-bar button, the key
 * font size and high-contrast settings, equal key height at every setting, and WCAG AA contrast in every look.
 * Driven through the real service on a fake field: the real key view's accessibility node provider (what TalkBack
 * reads), the real settings page, and the real theme resources.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaAccessibilityTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        AppLanguage.current = Lang.FA
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        AppLanguage.current = Lang.FA
        MirzaKeyFont.set(context, MirzaKeyFont.NORMAL)
        MirzaHighContrast.set(context, false)
        height().set(100)
    }

    private fun height() = AnyApplication.prefs(context).getInteger(AskR.string.settings_key_zoom_percent_in_portrait, AskR.integer.settings_default_zoom_percent_in_portrait)
    private fun keyView() = kb.service.inputView as AnyKeyboardViewBase
    private fun keys() = kb.service.keys().keys
    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()

    /** What the screen reader reads for the key at [index] of the keys now shown, through the view's real node provider. */
    private fun node(index: Int): AccessibilityNodeInfo {
        val provider = keyView().accessibilityNodeProvider
        assertNotNull("the key view gives the screen reader its keys", provider)
        return provider!!.createAccessibilityNodeInfo(index)!!
    }

    private fun nameOf(code: Int): String = node(keys().indexOfFirst { it.primaryCode == code }).contentDescription?.toString().orEmpty()

    private fun field(type: Int) = EditorInfo().apply {
        inputType = type
        packageName = "com.example.notes"
        fieldId = 7
    }

    /** Every key of the page now shown has a non-empty name for the screen reader and the key's own bounds. */
    private fun assertNamed(page: String) {
        val root = keyView().accessibilityNodeProvider!!.createAccessibilityNodeInfo(View.NO_ID)!!
        val left = keyView().paddingLeft
        val top = keyView().paddingTop
        // The top padding is 0 since 14 Dec 2026 (the row gap alone above the first row); the left one proves the offset.
        assertTrue("$page: the key view has padding (else this check proves nothing)", left > 0)
        assertEquals("$page: one node per key", keys().size, root.childCount)
        keys().forEachIndexed { i, key ->
            val info = node(i)
            assertFalse("$page: key ${key.primaryCode} «${key.label}» has a name", info.contentDescription.isNullOrBlank())
            val bounds = Rect().also { info.getBoundsInParent(it) }
            assertEquals("$page: key ${key.primaryCode} bounds", Rect(key.x + left, key.y + top, key.x + left + key.width, key.y + top + key.height), bounds)
            assertTrue("$page: key ${key.primaryCode} can be pressed", info.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK })
        }
    }

    // ---- ا۵: names for the screen reader ----

    @Test
    fun `ا۵ every key on every page has a name for the screen reader`() {
        assertTrue(locale().startsWith("fa"))
        assertNamed("persian letters")
        kb.press(KeyCodes.SHIFT)
        assertNamed("persian shifted")
        kb.press(KeyCodes.SHIFT)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertNamed("persian symbols 1")
        kb.press(KeyCodes.MODE_SYMBOLS) // «۱/۲»
        assertNamed("persian symbols 2")
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertNamed("english letters")
        kb.press(KeyCodes.SHIFT)
        assertNamed("english shifted")
        kb.press(KeyCodes.SHIFT)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertNamed("english symbols")
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertNamed("arabic letters")
        kb.open(field(EditorInfo.TYPE_CLASS_NUMBER))
        assertNamed("number pad")
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
        assertNamed("phone pad")
    }

    @Test
    fun `ا۵ the special keys have persian names, and english names when the app is in english`() {
        val persian = mapOf(
            KeyCodes.SHIFT to "شیفت",
            KeyCodes.DELETE to "پاک کردن",
            KeyCodes.ENTER to "اینتر",
            KeyCodes.SPACE to "فاصله",
            KeyCodes.MODE_ALPHABET to "زبان بعدی",
            KeyCodes.MODE_SYMBOLS to "نشانه‌ها",
            0x200C to "نیم‌فاصله",
        )
        for ((code, name) in persian) assertEquals("key $code", name, nameOf(code))
        assertEquals("a letter is read as the letter", "ب", nameOf('ب'.code))

        kb.press(KeyCodes.MODE_SYMBOLS)
        assertEquals("the key back to the letters", "حروف", nameOf(KeyCodes.KEYBOARD_MODE_CHANGE))
        assertEquals("the period has a spoken name", "نقطه", nameOf('.'.code))
        assertEquals("«۱/۲» is the next symbols page", "نشانه‌های بیشتر", nameOf(KeyCodes.MODE_SYMBOLS))
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)

        AppLanguage.current = Lang.EN
        val english = mapOf(
            KeyCodes.SHIFT to "Shift",
            KeyCodes.DELETE to "Delete",
            KeyCodes.ENTER to "Enter",
            KeyCodes.SPACE to "Space",
            KeyCodes.MODE_ALPHABET to "Next language",
            KeyCodes.MODE_SYMBOLS to "Symbols",
            0x200C to "Half-space",
        )
        for ((code, name) in english) assertEquals("key $code in english", name, nameOf(code))
    }

    @Test
    fun `ا۵ the shift key says when it is on`() {
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue(locale().startsWith("en"))
        assertEquals("Shift off", "شیفت", nameOf(KeyCodes.SHIFT))
        kb.press(KeyCodes.SHIFT)
        assertEquals("شیفت، روشن", nameOf(KeyCodes.SHIFT))
        assertEquals("a shifted letter is read as the capital", "Q", nameOf('q'.code))
    }

    @Test
    fun `ا۵ the screen reader's double tap types the key, deletes and changes the page`() {
        val provider = keyView().accessibilityNodeProvider!!
        fun click(code: Int) {
            assertTrue("click on $code", provider.performAction(keys().indexOfFirst { it.primaryCode == code }, AccessibilityNodeInfo.ACTION_CLICK, null))
            kb.idle()
        }
        click('ب'.code)
        click('ا'.code)
        assertEquals("با", kb.field.value)
        click(KeyCodes.DELETE)
        assertEquals("ب", kb.field.value)
        click(KeyCodes.MODE_SYMBOLS)
        assertTrue("symbols page has the back-to-letters key", keys().any { it.primaryCode == KeyCodes.KEYBOARD_MODE_CHANGE })
    }

    // ---- ا۵: the characters of a long press (K2) ----

    /** The actions the screen reader offers on the key of [code] besides the standard ones: label to action id. */
    private fun longPressActions(code: Int): Map<String, Int> =
        node(keys().indexOfFirst { it.primaryCode == code }).actionList
            .filter { it.label != null }
            .associate { it.label.toString() to it.id }

    /** A long press that is a function (the language list), not characters. */
    private fun functionLongPress(key: Keyboard.Key): Boolean = ((key as? AnyKeyboard.AnyKey)?.longPressCode ?: 0) != 0

    /** The number of keys in the popup keyboard file of [key]'s long press, counted in the file itself. */
    private fun popupFileKeys(key: Keyboard.Key): Int {
        if (key.popupResId == 0 || key.popupCharacters != null || functionLongPress(key)) return 0
        val xml = context.resources.getXml(key.popupResId)
        var count = 0
        while (xml.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if (xml.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && xml.name == "Key") count++
        }
        return count
    }

    private fun choose(code: Int, label: String) {
        val id = longPressActions(code)[label] ?: error("no action «$label» on key $code: ${longPressActions(code).keys}")
        assertTrue("action «$label»", keyView().accessibilityNodeProvider!!.performAction(keys().indexOfFirst { it.primaryCode == code }, id, null))
        kb.idle()
    }

    @Test
    fun `ا۵ the characters of a long press are named actions of the key for the screen reader`() {
        assertEquals("«ا» offers its four forms and the small alef", listOf("نوشتن آ", "نوشتن أ", "نوشتن إ", "نوشتن ء", "نوشتن الف کوچک"), longPressActions('ا'.code).keys.toList())
        assertEquals("«ه»", listOf("نوشتن ۀ", "نوشتن ة"), longPressActions('ه'.code).keys.toList())
        // A bare vowel mark has no sound of its own for a voice: each one has a spoken name. The marks live only under «.» (owner, 14 Dec).
        val marks = longPressActions('.'.code).keys
        for (name in listOf("نوشتن فتحه", "نوشتن کسره", "نوشتن ضمه", "نوشتن تشدید", "نوشتن سکون")) assertTrue("«.» offers «$name»: $marks", name in marks)
        assertTrue("a key without a long press offers nothing more: ${longPressActions('ب'.code)}", longPressActions('ب'.code).isEmpty())

        // Every long-press character of every key on every page is offered, each under its own name.
        fun assertAllOffered(page: String) {
            for (key in keys()) {
                val chars = key.popupCharacters?.toString().orEmpty()
                // The engine's popup shows a finger at most three rows of five (AnyPopupKeyboard). The English «.» listed
                // 16 and its last one, «&», was shown to nobody (K2 review 2); its «,» went, as the row has a comma key.
                assertTrue("$page: key «${key.label}» lists more than a popup shows: «$chars»", chars.codePointCount(0, chars.length) <= 15)
                val characters = if (functionLongPress(key)) 0 else if (chars.isNotEmpty()) minOf(15, chars.codePointCount(0, chars.length)) else popupFileKeys(key)
                val count = characters + if (key.primaryCode == KeyCodes.SPACE) 1 else 0
                val offered = node(keys().indexOf(key)).actionList.filter { it.label != null }
                assertEquals("$page: key «${key.label}» offers each of «$chars»: ${offered.map { it.label }}", count, offered.size)
                assertEquals("$page: key «${key.label}» names differ", count, offered.map { it.label.toString() }.toSet().size)
                assertEquals("$page: key «${key.label}» action ids differ", count, offered.map { it.id }.toSet().size)
                assertTrue("$page: key «${key.label}» has no blank name", offered.none { it.label.toString().removePrefix("نوشتن").isBlank() })
            }
        }
        MirzaSpaceLanguage.set(context, true) // the space bar then has one more action, «زبان بعدی» (owner, 27 Nov)
        assertAllOffered("persian letters")
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertAllOffered("persian symbols 1")
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertAllOffered("persian symbols 2")
        // The English pages (review 1): most of their long presses come from popup keyboard files.
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue(locale().startsWith("en"))
        assertTrue("the english page has long presses from popup files", keys().sumOf { popupFileKeys(it) } > 20)
        assertAllOffered("english letters")
        kb.press(KeyCodes.SHIFT)
        assertAllOffered("english shifted")
        kb.press(KeyCodes.SHIFT)
        kb.press(KeyCodes.MODE_SYMBOLS)
        assertAllOffered("english symbols")
    }

    @Test
    fun `ا۵ choosing a long-press action writes that character, and the capital on a shifted english key`() {
        choose('ا'.code, "نوشتن آ")
        choose('.'.code, "نوشتن تشدید")
        assertEquals("آّ", kb.field.value)

        // The English «e» takes its long press from a popup keyboard file, not from a list of characters.
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue(locale().startsWith("en"))
        AppLanguage.current = Lang.EN
        assertTrue("«e» offers é: ${longPressActions('e'.code).keys}", "Type é" in longPressActions('e'.code).keys)
        choose('e'.code, "Type é")
        assertEquals("آّé", kb.field.value)
        kb.press(KeyCodes.SHIFT)
        assertTrue("shifted «e» offers É: ${longPressActions('e'.code).keys}", "Type É" in longPressActions('e'.code).keys)
        choose('e'.code, "Type É")
        assertEquals("آّéÉ", kb.field.value)
    }

    @Test
    fun `ا۵ the space bar offers the half-space, and the next language while its slide switches the language`() {
        try {
            MirzaSpaceLanguage.set(context, false)
            assertEquals(listOf("نوشتن نیم‌فاصله"), longPressActions(KeyCodes.SPACE).keys.toList())
            kb.type("می")
            choose(KeyCodes.SPACE, "نوشتن نیم‌فاصله")
            assertEquals("می‌", kb.field.value)
            // Owner, 27 Nov: the long press is the key's own again; a screen reader cannot slide, so it gets an action.
            MirzaSpaceLanguage.set(context, true)
            assertEquals(listOf("نوشتن نیم‌فاصله", "زبان بعدی"), longPressActions(KeyCodes.SPACE).keys.toList())
            choose(KeyCodes.SPACE, "نوشتن نیم‌فاصله")
            assertEquals("می‌‌", kb.field.value)
            choose(KeyCodes.SPACE, "زبان بعدی")
            assertTrue("the action gives English: ${locale()}", locale().startsWith("en"))
        } finally {
            MirzaSpaceLanguage.set(context, true)
        }
    }

    /**
     * The accessibility events the key view sends up towards the window (where the screen reader gets them). A named
     * function, not a lambda in the test: a class inside a test with a Persian name breaks incremental compilation.
     */
    private fun recordEventsSentUp(): MutableList<android.view.accessibility.AccessibilityEvent> {
        val sent = mutableListOf<android.view.accessibility.AccessibilityEvent>()
        (keyView().parent as android.view.ViewGroup).accessibilityDelegate = EventRecorder(sent)
        return sent
    }

    private class EventRecorder(private val sent: MutableList<android.view.accessibility.AccessibilityEvent>) : View.AccessibilityDelegate() {
        override fun onRequestSendAccessibilityEvent(host: android.view.ViewGroup, child: View, event: android.view.accessibility.AccessibilityEvent): Boolean {
            sent += android.view.accessibility.AccessibilityEvent(event)
            return false
        }
    }

    @Test
    fun `ا۵ with touch exploration on, a finger over a key is taken by the screen reader`() {
        val am = context.getSystemService(AccessibilityManager::class.java)
        shadowOf(am).setEnabled(true)
        shadowOf(am).setTouchExplorationEnabled(true)
        try {
            val key = keys().first { it.primaryCode == 'ب'.code }
            val now = SystemClock.uptimeMillis()
            val hover = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_ENTER, (Keyboard.Key.getCenterX(key) + keyView().paddingLeft).toFloat(), (Keyboard.Key.getCenterY(key) + keyView().paddingTop).toFloat(), 0)
            // What the key view sends up to the window: the screen reader reads the event's name.
            val sent = recordEventsSentUp()
            assertTrue("hover over a key is handled", keyView().dispatchGenericMotionEvent(hover))
            val enter = sent.filter { it.eventType == android.view.accessibility.AccessibilityEvent.TYPE_VIEW_HOVER_ENTER }
            assertEquals("the key under the finger is announced: ${sent.map { it.eventType to it.contentDescription }}", listOf("ب"), enter.map { it.contentDescription?.toString() })
            assertEquals("nothing is typed by hovering", "", kb.field.value)
            // A finger just inside the key's top-left corner, as the engine draws it (key.x + padding): still that key.
            sent.clear()
            val edge = MotionEvent.obtain(now, now, MotionEvent.ACTION_HOVER_MOVE, (key.x + keyView().paddingLeft + 1).toFloat(), (key.y + keyView().paddingTop + 1).toFloat(), 0)
            keyView().dispatchGenericMotionEvent(edge)
            val moved = sent.filter { it.eventType == android.view.accessibility.AccessibilityEvent.TYPE_VIEW_HOVER_ENTER }.map { it.contentDescription?.toString() }
            assertTrue("the corner of «ب» is «ب», not its neighbour: $moved", moved.isEmpty() || moved == listOf("ب"))
        } finally {
            shadowOf(am).setTouchExplorationEnabled(false)
            shadowOf(am).setEnabled(false)
        }
    }

    @Test
    fun `ا۵ the screen reader hears the shift state and the new page, and focus leaves the old page's key`() {
        val am = context.getSystemService(AccessibilityManager::class.java)
        shadowOf(am).setEnabled(true)
        try {
            kb.press(KeyCodes.MODE_ALPHABET) // English: shift has a visible state
            assertTrue(locale().startsWith("en"))
            val provider = keyView().accessibilityNodeProvider!!
            fun index(code: Int) = keys().indexOfFirst { it.primaryCode == code }
            val sent = recordEventsSentUp()
            fun announced() = sent.filter { it.eventType == android.view.accessibility.AccessibilityEvent.TYPE_ANNOUNCEMENT }.map { it.text.joinToString("") }
            fun subtreeChanged() = sent.any {
                it.eventType == android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
                    (it.contentChangeTypes and android.view.accessibility.AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE) != 0
            }

            assertTrue(provider.performAction(index(KeyCodes.SHIFT), AccessibilityNodeInfo.ACTION_CLICK, null))
            kb.idle()
            assertEquals("shift on is said", listOf("شیفت، روشن"), announced())
            assertTrue("the keys' names changed: ${sent.map { it.eventType }}", subtreeChanged())
            assertEquals("Q", nameOf('q'.code))

            sent.clear()
            val q = index('q'.code)
            assertTrue(provider.performAction(q, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null))
            // The page key: «?123» on the English letters, «ABC» on the symbols (its code differs by layout).
            fun pageKey() = keys().indexOfFirst { it.primaryCode == KeyCodes.MODE_SYMBOLS || it.primaryCode == KeyCodes.KEYBOARD_MODE_CHANGE }
            assertTrue(provider.performAction(pageKey(), AccessibilityNodeInfo.ACTION_CLICK, null))
            kb.idle()
            assertTrue("the symbols page is said: ${announced()}", "نشانه‌ها" in announced())
            assertTrue("the page's keys changed", subtreeChanged())
            assertFalse("no key of the symbols page keeps the old page's focus", keys().indices.any { node(it).isAccessibilityFocused })

            sent.clear()
            // «ABC» back to the letters (the symbols page also has «1/2», which stays on symbols and says nothing new).
            assertTrue(provider.performAction(index(KeyCodes.KEYBOARD_MODE_CHANGE), AccessibilityNodeInfo.ACTION_CLICK, null))
            kb.idle()
            assertTrue("back on the letters something is said: ${announced()}", announced().any { it.isNotBlank() && it != "نشانه‌ها" })
        } finally {
            shadowOf(am).setEnabled(false)
        }
    }

    @Test
    fun `ا۵ every top-bar button has a name in every state of the bar`() {
        val bar = kb.topBar.view
        fun assertAllNamed(state: String) {
            val buttons = kb.buttons(bar)
            assertTrue("$state: buttons shown", buttons.isNotEmpty())
            for (b in buttons) assertFalse("$state: ${b.javaClass.simpleName} has a name", kb.name(b).isBlank())
        }
        assertAllNamed("tools")
        kb.tap(bar, tr("بیشتر", "More"))
        assertAllNamed("more")
        kb.tap(bar, tr("بستن", "Close"))
        kb.type("سلا")
        assertAllNamed("suggestions")
        kb.space()
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        assertAllNamed("mirza")
    }

    // ---- م۸: key font size, high contrast, height ----

    private fun layoutPage(): View = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[2].view!!

    private fun choose(choice: String) {
        kb.views(layoutPage()).filterIsInstance<TextView>().first { it.text.toString() == choice }.performClick()
        kb.settle()
    }

    @Test
    fun `م۸ the key font size setting makes the key letters larger and smaller, and stays after a restart`() {
        val normal = keyView().keyTextSize
        choose(tr("درشت", "Large"))
        kb.closeAndOpen()
        val large = keyView().keyTextSize
        assertTrue("large $large > normal $normal", large > normal)
        kb.start() // a new keyboard process reads the saved choice
        assertEquals("large after a restart", large, keyView().keyTextSize, 0.01f)
        choose(tr("ریز", "Small"))
        kb.closeAndOpen()
        assertTrue("small ${keyView().keyTextSize} < normal $normal", keyView().keyTextSize < normal)
        choose(tr("متوسط", "Medium"))
        kb.closeAndOpen()
        assertEquals("normal again", normal, keyView().keyTextSize, 0.01f)
    }

    @Test
    fun `م۸ the high-contrast setting gives the keys and the bar the high-contrast look, and stays after a restart`() {
        fun themeId() = AnyApplication.getKeyboardThemeFactory(context).enabledAddOn.id
        val before = themeId()
        assertFalse(MirzaLook.isHighContrastTheme(before))
        val page = layoutPage()
        kb.views(page).first { it.contentDescription?.toString() == tr("کنتراست بالا", "High contrast") }.performClick()
        kb.settle()
        kb.closeAndOpen()
        assertTrue("keys: ${themeId()}", MirzaLook.isHighContrastTheme(themeId()))
        val hc = if (MirzaFullKeyboardApp.isDarkLook(context)) TopBarPalette.HIGH_CONTRAST_DARK else TopBarPalette.HIGH_CONTRAST_LIGHT
        val barColours = kb.views(kb.topBar.view).mapNotNull { (it.background as? android.graphics.drawable.ColorDrawable)?.color }
        assertTrue("bar background is the high-contrast one: ${barColours.map { "#%06X".format(it and 0xFFFFFF) }}", hc.background in barColours)
        // The open page's button gets a pill: it must not be the icon's own colour (a solid blob).
        kb.tap(kb.topBar.view, tr("ایموجی", "Emoji"))
        val emoji = kb.views(kb.topBar.view).first { it.contentDescription?.toString() == tr("ایموجی", "Emoji") && it.background != null }
        val pill = (emoji.background as GradientDrawable).color!!.defaultColor
        assertTrue("open-page pill #%06X against icon #%06X".format(pill and 0xFFFFFF, hc.icon and 0xFFFFFF), contrast(hc.icon, pill) >= 3.0)
        kb.tap(kb.topBar.view, tr("ایموجی", "Emoji"))
        kb.start()
        assertTrue("after a restart: ${themeId()}", MirzaLook.isHighContrastTheme(themeId()))
        MirzaHighContrast.set(context, false)
        kb.closeAndOpen()
        assertFalse("off again: ${themeId()}", MirzaLook.isHighContrastTheme(themeId()))
    }

    /** Typing speed (س): with no setting changed, a new open keeps the same key view (no rebuild on the open path). */
    @Test
    fun `م۸ opening again without a settings change keeps the same key view`() {
        val view = keyView()
        kb.closeAndOpen()
        kb.closeAndOpen()
        kb.reopen()
        assertTrue("same key view after opening again", view === keyView())
        MirzaKeyFont.set(context, MirzaKeyFont.LARGE)
        kb.closeAndOpen()
        assertFalse("a changed setting makes a new view", view === keyView())
    }

    @Test
    fun `م۸ the height chosen in settings stays after a restart`() {
        val normal = keys().first().height
        choose(tr("بلند", "Tall"))
        kb.start()
        assertTrue("tall after a restart", keys().first().height > normal)
    }

    /**
     * The engine draws a label smaller (÷1.5, ÷2.5) when it is wider than its key. At the largest letter size no key of
     * these pages may fall back: the person chose large letters.
     */
    private fun labelsThatShrink(page: String): List<String> {
        val out = mutableListOf<String>()
        for (key in keys()) {
            val label = key.label?.toString() ?: continue
            if (label.isBlank() || key.primaryCode == KeyCodes.SPACE) continue
            val paint = android.graphics.Paint()
            keyView().setPaintToKeyText(paint)
            if (label.length > 1 && key.codesCount < 2) {
                paint.textSize = keyView().labelTextSize
                paint.typeface = android.graphics.Typeface.create(paint.typeface, android.graphics.Typeface.BOLD)
            }
            val width = paint.measureText(label)
            if (width > key.width) out += "$page «$label» %.0f > ${key.width}".format(width)
        }
        return out
    }

    @Test
    fun `م۸ at the largest letter size no key label falls back to a smaller size`() {
        assertEquals("largest step (reviewer, 26 Nov: 115 %)", 115, MirzaKeyFont.LARGE)
        MirzaKeyFont.set(context, MirzaKeyFont.LARGE)
        kb.closeAndOpen()
        val shrink = mutableListOf<String>()
        shrink += labelsThatShrink("persian letters")
        kb.press(KeyCodes.MODE_SYMBOLS); shrink += labelsThatShrink("persian symbols 1")
        kb.press(KeyCodes.MODE_SYMBOLS); shrink += labelsThatShrink("persian symbols 2")
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.press(KeyCodes.MODE_ALPHABET); shrink += labelsThatShrink("english letters")
        kb.press(KeyCodes.MODE_SYMBOLS); shrink += labelsThatShrink("english symbols")
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI)); shrink += labelsThatShrink("web address")
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)); shrink += labelsThatShrink("e-mail")
        kb.open(field(EditorInfo.TYPE_CLASS_NUMBER)); shrink += labelsThatShrink("number pad")
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE)); shrink += labelsThatShrink("phone pad")
        assertTrue(shrink.joinToString("\n"), shrink.isEmpty())
    }

    /**
     * The key height of each row of the page now showing, top to bottom. Owner, 4 Dec: the number row and the space row
     * are shorter than the letter rows (Samsung's proportions), so a page has one height per row, the same on every page.
     */
    private fun keyHeights(): List<Int> = keys().groupBy { it.y }.toSortedMap().values.map { row ->
        val heights = row.map { it.height }.toSet()
        assertEquals("one key height in a row: $heights", 1, heights.size)
        heights.single()
    }

    @Test
    fun `م۸ every key on every page has the same height at each height step, with the largest font and high contrast`() {
        MirzaKeyFont.set(context, MirzaKeyFont.LARGE)
        MirzaHighContrast.set(context, true)
        val byStep = mutableListOf<Int>()
        for (percent in MirzaKeyboardHeight.PERCENTS) {
            height().set(percent)
            kb.closeAndOpen()
            val reference = keyHeights()
            assertEquals("$percent%: one key height in the letter rows: $reference", 1, reference.subList(1, reference.size - 1).toSet().size)
            byStep += reference[1]
            kb.press(KeyCodes.MODE_ALPHABET)
            assertEquals("$percent%: english letters", reference, keyHeights())
            kb.press(KeyCodes.MODE_SYMBOLS)
            assertEquals("$percent%: english symbols", reference, keyHeights())
            kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
            kb.press(KeyCodes.MODE_ALPHABET)
            assertEquals("$percent%: arabic letters", reference, keyHeights())
            kb.press(KeyCodes.MODE_ALPHABET)
            kb.press(KeyCodes.MODE_SYMBOLS)
            assertEquals("$percent%: persian symbols", reference, keyHeights())
            kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
            kb.open(field(EditorInfo.TYPE_CLASS_NUMBER))
            assertEquals("$percent%: number pad", reference, keyHeights())
            kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
            assertEquals("$percent%: phone pad", reference, keyHeights())
            kb.open(kb.textField())
        }
        assertEquals("each step has its own height: $byStep", byStep.sorted(), byStep)
        assertEquals("each step has its own height: $byStep", byStep.size, byStep.toSet().size)
    }

    // ---- ا۵: contrast (WCAG 2.1 AA) ----

    private fun luminance(color: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((color shr 16) and 0xFF) + 0.7152 * ch((color shr 8) and 0xFF) + 0.0722 * ch(color and 0xFF)
    }

    private fun contrast(a: Int, b: Int): Double {
        val (dark, light) = listOf(luminance(a), luminance(b)).sorted()
        return (light + 0.05) / (dark + 0.05)
    }

    /**
     * The fills of the key background selector, read from the real drawable: every state ([resting] = false), or only the
     * resting keys (normal, side and action keys, not pressed or checked).
     */
    private fun keyFills(res: Int, resting: Boolean = false): List<Int> {
        val d = context.getDrawable(res) as StateListDrawable
        val busy = setOf(android.R.attr.state_pressed, android.R.attr.state_checked)
        return (0 until d.stateCount)
            .filter { i -> !resting || d.getStateSet(i).none { it in busy } }
            .map { (d.getStateDrawable(it) as GradientDrawable).color!!.defaultColor }.distinct()
    }

    private val themeDir = "../ime/addons/keyboard_themes/src/main/res"

    /** The colour an icon is drawn in: its tint, or else its fill. */
    private fun iconColor(file: String): Int {
        val xml = File("$themeDir/drawable/$file.xml").readText()
        val hex = (Regex("android:tint=\"#([0-9A-Fa-f]{8})\"").find(xml) ?: Regex("android:fillColor=\"#([0-9A-Fa-f]{8})\"").find(xml))!!.groupValues[1]
        return hex.toLong(16).toInt()
    }

    private fun drawableName(res: Int) = context.resources.getResourceEntryName(res)

    /** Icon drawables a theme's icon style names, following selectors to their items. */
    private fun icons(style: Int): List<String> {
        val attrs = intArrayOf(
            com.anysoftkeyboard.api.R.attr.iconKeyShift,
            com.anysoftkeyboard.api.R.attr.iconKeyBackspace,
            com.anysoftkeyboard.api.R.attr.iconKeyGlobe,
            com.anysoftkeyboard.api.R.attr.iconKeyAction,
        ).sortedArray()
        val a = context.obtainStyledAttributes(style, attrs)
        val names = (attrs.indices).map { drawableName(a.getResourceId(it, 0)) }
        a.recycle()
        return names.flatMap { name ->
            val xml = File("$themeDir/drawable/$name.xml").readText()
            if (xml.contains("<selector")) Regex("@drawable/(\\w+)").findAll(xml).map { it.groupValues[1] }.toList() else listOf(name)
        }.distinct()
    }

    @Test
    fun `ا۵ key labels, hints, icons and the bar meet WCAG AA in the light, dark and high-contrast looks`() {
        val factory = AnyApplication.getKeyboardThemeFactory(context)
        val looks = MirzaLook.THEMES
        assertEquals("light, dark, high-contrast light and dark", 4, looks.size)
        val attrs = intArrayOf(
            com.anysoftkeyboard.api.R.attr.keyTextColor,
            com.anysoftkeyboard.api.R.attr.hintTextColor,
            com.anysoftkeyboard.api.R.attr.keyboardNameTextColor,
            com.anysoftkeyboard.api.R.attr.keyBackground,
            android.R.attr.background,
        ).sortedArray()
        fun at(a: android.content.res.TypedArray, attr: Int) = attrs.indexOf(attr)
        val failures = mutableListOf<String>()
        fun check(what: String, fg: Int, bg: Int, min: Double) {
            val r = contrast(fg, bg)
            if (r < min) failures += "$what: %.2f < $min (#%06X on #%06X)".format(r, fg and 0xFFFFFF, bg and 0xFFFFFF)
        }
        for (id in looks) {
            val theme = factory.getAddOnById(id)!!
            val a = context.obtainStyledAttributes(theme.themeResId, attrs)
            val label = a.getColor(at(a, com.anysoftkeyboard.api.R.attr.keyTextColor), 0)
            val hint = a.getColor(at(a, com.anysoftkeyboard.api.R.attr.hintTextColor), 0)
            val name = a.getColor(at(a, com.anysoftkeyboard.api.R.attr.keyboardNameTextColor), 0)
            val fills = keyFills(a.getResourceId(at(a, com.anysoftkeyboard.api.R.attr.keyBackground), 0))
            val resting = keyFills(a.getResourceId(at(a, com.anysoftkeyboard.api.R.attr.keyBackground), 0), resting = true)
            val surface = a.getColor(at(a, android.R.attr.background), 0)
            a.recycle()
            val look = theme.name
            // Labels and icons in every state, also under the finger; the small hint letters and the space bar's language
            // name on resting keys (a pressed key is under the finger and shows its preview above).
            for (fill in fills) {
                check("$look key label", label, fill, 4.5)
                for (icon in icons(theme.iconsThemeResId)) check("$look icon $icon", iconColor(icon), fill, 3.0)
            }
            for (fill in resting) {
                check("$look space bar language name", name, fill, 4.5)
                check("$look hint letter", hint, fill, 4.5)
            }
            if (MirzaLook.isHighContrastTheme(id)) {
                // WCAG 1.4.11: in high contrast each key's edge stands out from the keyboard (3:1).
                val keyXml = File("$themeDir/drawable/${drawableName(context.obtainStyledAttributes(theme.themeResId, intArrayOf(com.anysoftkeyboard.api.R.attr.keyBackground)).getResourceId(0, 0))}.xml").readText()
                val normal = Regex("@drawable/(\\w+)\" />\\s*</selector>").find(keyXml)!!.groupValues[1]
                val stroke = Regex("<stroke[^>]*android:color=\"#([0-9A-Fa-f]{6})\"").find(File("$themeDir/drawable/$normal.xml").readText())
                assertNotNull("$look: the key has an edge", stroke)
                check("$look key edge", stroke!!.groupValues[1].toInt(16), surface, 3.0)
            }
        }
        for ((name, p) in listOf("light" to TopBarPalette.LIGHT, "dark" to TopBarPalette.DARK, "high contrast light" to TopBarPalette.HIGH_CONTRAST_LIGHT, "high contrast dark" to TopBarPalette.HIGH_CONTRAST_DARK)) {
            check("$name bar icon", p.icon, p.background, 3.0)
            check("$name bar microphone", p.accent, p.background, 3.0)
            check("$name open-page pill: icon on it", p.icon, p.pill, 3.0)
        }
        for ((name, p) in listOf("high contrast light" to TopBarPalette.HIGH_CONTRAST_LIGHT, "high contrast dark" to TopBarPalette.HIGH_CONTRAST_DARK)) {
            check("$name bar icon (text level)", p.icon, p.background, 7.0)
            check("$name bar microphone (text level)", p.accent, p.background, 4.5)
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
