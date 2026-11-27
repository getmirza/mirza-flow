package app.getmirza.keyboard.full

import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Owner, 27 Nov (on 1.0.25), three reports, each with the real keyboard service on a fake field:
 * 1. "When I swipe the first word, the suggestion bar does not come."
 * 2. "The height still changes in voice mode, with bar and without bar." (rule of 24 Nov: one fixed height)
 * 3. "The buttons I said are not added (Enter, ...)": the voice screen's fixed bottom row.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaVoiceFrameTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private val keyboard get() = tr("صفحه‌کلید", "Keyboard")
    private val voiceMode get() = tr("حالت صوتی", "Voice mode")
    private val moreTools get() = tr("ابزارهای بیشتر", "More tools")
    private val letters get() = tr("حروف", "Letters")
    private val space get() = tr("فاصله", "Space")
    private val delete get() = tr("پاک کردن", "Delete")
    private val enter get() = tr("اینتر", "Enter")

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaNumberRow.set(context, true)
        setHeight(100)
    }

    private fun setHeight(percent: Int) {
        AnyApplication.prefs(context).getInteger(AskR.string.settings_key_zoom_percent_in_portrait, AskR.integer.settings_default_zoom_percent_in_portrait).set(percent)
    }

    private fun root() = kb.keysView.parent as FrameLayout

    /** The whole keyboard measured and laid out as the system does it: the full width, as tall as it asks for. */
    private fun height(width: Int = 411, most: Int = 891): Int {
        val root = root()
        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(most, View.MeasureSpec.AT_MOST))
        root.layout(0, 0, width, root.measuredHeight)
        return root.measuredHeight
    }

    /** Top and bottom of [view] inside the voice screen. */
    private fun span(view: View): IntRange {
        var top = view.top
        var p = view.parent as View
        while (p !== kb.voiceView) { top += p.top; p = p.parent as View }
        return top..(top + view.height)
    }

    /** The button of the voice screen with this name; of two (delete), the lower one: the bottom row's. */
    private fun voiceButton(name: String): View =
        kb.buttons(kb.voiceView).lastOrNull { kb.name(it) == name } ?: error("no «$name» on the voice screen: ${kb.buttons(kb.voiceView).map(kb::name)}")

    // ---- 1. The first word swiped in an empty field ----

    @Test
    fun `the first word swiped in an empty field brings its candidates to the bar`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard) // the first open is voice
        kb.swipeReady()
        kb.swipe("سلام")
        assertEquals("the swiped word is written", "سلام", kb.field.value)
        assertTrue("the strip has the swipe's candidates: ${kb.service.strip()}", "سلام" in kb.service.strip())
        val bar = kb.topBar.view
        assertEquals(
            "the bar shows the candidates, not its buttons: ${kb.buttons(bar).map(kb::name)}",
            android.graphics.Color.TRANSPARENT,
            (bar.background as? android.graphics.drawable.ColorDrawable)?.color,
        )
        assertTrue("no tool button covers them", tr("ایموجی", "Emoji") !in kb.buttons(bar).map(kb::name))
        // A second swiped word shows its candidates as before.
        kb.swipe("سلام")
        assertEquals("سلام سلام", kb.field.value)
        assertEquals(android.graphics.Color.TRANSPARENT, (bar.background as? android.graphics.drawable.ColorDrawable)?.color)
    }

    // ---- 2. One fixed height ----

    /** Every state of the voice screen in the field now open; each must have [keys], the height of the keys. */
    private fun assertVoiceStates(keys: Int, where: String) {
        fun same(state: String) {
            assertEquals("$where, voice $state: the height of the keys", keys, height())
            assertEquals("$where, voice $state: the voice screen fills the frame", keys, kb.voiceView.height)
            // Nothing of the voice screen is cut: the microphone and the bottom row are inside it.
            val mic = voiceButton(tr("شروع دیکته", "Start dictation"))
            for (view in listOf(mic, voiceButton(enter), voiceButton(letters))) {
                val at = span(view)
                assertTrue("$where, voice $state: «${kb.name(view)}» at $at is inside 0..$keys", at.first >= 0 && at.last <= keys && view.height > 0)
            }
            assertTrue("$where, voice $state: the microphone is above the bottom row", span(mic).last <= span(voiceButton(enter)).first)
        }
        same("as it opens")
        kb.tap(kb.voiceView, moreTools)
        same("with the tools bar")
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        assertEquals("$where, voice with a tools page: the height of the keys", keys, height())
        assertTrue("$where: the bottom row stays under a tools page", span(voiceButton(enter)).last <= keys)
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        kb.tap(kb.voiceView, moreTools)
        same("with the tools bar closed again")
    }

    @Test
    fun `voice has the height of the keys at every height setting, with and without the number row and the tools bar`() {
        for (numberRow in listOf(true, false)) for (percent in MirzaKeyboardHeight.PERCENTS) {
            val where = "number row ${if (numberRow) "on" else "off"}, height $percent%"
            MirzaNumberRow.set(context, numberRow)
            setHeight(percent)
            kb.start() // a new keyboard: the first open is voice, before the keys were ever shown
            val voiceFirst = height()
            kb.tap(kb.voiceView, keyboard)
            val keys = height()
            assertTrue("$where: the keys have a height: $keys", keys > 150)
            assertEquals("$where: voice opened first has the height of the keys", keys, voiceFirst)
            kb.tap(kb.topBar.view, voiceMode)
            assertVoiceStates(keys, where)
            // After a page of the keys (emoji), and with the tools over the suggestions.
            kb.tap(kb.voiceView, keyboard)
            kb.tap(kb.topBar.view, tr("ایموجی", "Emoji"))
            assertEquals("$where: the emoji page", keys, height())
            kb.tap(kb.topBar.view, voiceMode)
            assertVoiceStates(keys, "$where, after the emoji page")
            kb.tap(kb.voiceView, keyboard)
            assertEquals("$where: the keys again", keys, height())
            kb.press(KeyCodes.MODE_SYMBOLS)
            assertEquals("$where: the symbols", keys, height())
            kb.tap(kb.topBar.view, voiceMode) // left in voice: the next keyboard opens in voice
            kb.stop()
        }
    }

    @Test
    fun `voice has the height of the keys in a password field, a field with no suggestions and after the phone turns`() {
        kb.start()
        kb.tap(kb.voiceView, keyboard)
        val keys = height()
        // A password field opens with the keys; the microphone is asked for.
        kb.open(EditorInfo().apply {
            packageName = "ir.bank.mobile"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
        })
        assertEquals("password field, keys", keys, height())
        kb.tap(kb.topBar.view, voiceMode)
        assertVoiceStates(keys, "password field")
        // A field that asks for no suggestions, opened in voice.
        kb.open(EditorInfo().apply {
            packageName = "com.example.notes"
            inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        })
        assertVoiceStates(keys, "field with no suggestions")
        // The phone turns: the keyboard is made again in voice; it has the height of the keys of that screen.
        RuntimeEnvironment.setQualifiers("+w891dp-h411dp-land")
        kb.service.onConfigurationChanged(context.resources.configuration)
        kb.settle()
        val voiceTurned = height(891, 411)
        kb.tap(kb.voiceView, keyboard)
        val keysTurned = height(891, 411)
        assertEquals("turned: voice has the height of the keys", keysTurned, voiceTurned)
        kb.tap(kb.topBar.view, voiceMode)
        kb.tap(kb.voiceView, moreTools)
        assertEquals("turned: voice with the tools bar", keysTurned, height(891, 411))
        assertTrue("turned: the bottom row is inside the frame", span(voiceButton(enter)).last <= keysTurned)
    }

    // ---- 3. The fixed bottom row of the voice screen ----

    private fun field(options: Int, type: Int = EditorInfo.TYPE_CLASS_TEXT) = EditorInfo().apply {
        packageName = "com.example.chat"
        inputType = type
        imeOptions = options
    }

    @Test
    fun `the voice screen has a fixed row - letters, space, delete and enter - also under a tools page`() {
        kb.start()
        height()
        val names = listOf(letters, space, delete, enter)
        val row = names.map(::voiceButton)
        assertEquals("one row: ${row.map(::span)}", 1, row.map { span(it).first }.toSet().size)
        assertTrue("under the microphone", span(voiceButton(tr("شروع دیکته", "Start dictation"))).last <= span(row[0]).first)
        kb.tap(kb.voiceView, moreTools)
        kb.tap(kb.voiceView, tr("شکلک", "Emoji"))
        height()
        assertEquals("the same row under a tools page", row, names.map(::voiceButton))
    }

    @Test
    fun `space and enter on the voice screen write, and enter does the field's action`() {
        kb.start()
        kb.field.commitText("سلام", 1)
        kb.idle()
        kb.tap(kb.voiceView, space)
        assertEquals("سلام ", kb.field.value)
        // A chat field with «send»: the action, no new line.
        kb.open(field(EditorInfo.IME_ACTION_SEND))
        kb.tap(kb.voiceView, enter)
        assertEquals("send asked once", listOf(EditorInfo.IME_ACTION_SEND), kb.field.editorActions)
        // A note of many lines: a new line, no action.
        kb.field.editorActions.clear()
        val before = kb.field.value
        kb.open(field(EditorInfo.IME_FLAG_NO_ENTER_ACTION, EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE))
        kb.tap(kb.voiceView, enter)
        assertEquals(before + "\n", kb.field.value)
        assertEquals("no action", emptyList<Int>(), kb.field.editorActions)
    }

    /** [drawable] drawn alone, 48 x 48. */
    private fun picture(drawable: android.graphics.drawable.Drawable): List<Int> {
        val bitmap = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 48, 48)
        drawable.draw(android.graphics.Canvas(bitmap))
        return IntArray(48 * 48).also { bitmap.getPixels(it, 0, 48, 0, 0, 48, 48) }.toList()
    }

    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `enter on the voice screen shows the picture of the keys' enter for the field's action`() {
        val seen = mutableSetOf<List<Int>>()
        for (action in listOf(EditorInfo.IME_ACTION_NONE, EditorInfo.IME_ACTION_SEARCH, EditorInfo.IME_ACTION_DONE, EditorInfo.IME_ACTION_GO)) {
            kb.start()
            kb.open(field(action))
            // What the keys' Enter draws in this field: its icon in the state the engine gave it.
            val keys = kb.service.keys().keys.first { it.primaryCode == KeyCodes.ENTER }.icon ?: error("action $action: the keys' enter has no icon")
            val wanted = picture(keys.current)
            assertTrue("action $action: the keys' enter draws something", wanted.any { it != 0 })
            val voice = (voiceButton(enter) as android.widget.ImageView)
            assertEquals("action $action: the same picture as the keys' enter", wanted, picture(voice.drawable))
            assertEquals("action $action: not recoloured", null, voice.colorFilter)
            seen += wanted
            kb.stop()
        }
        assertTrue("the picture follows the field's action (search is not the return arrow)", seen.size > 1)
    }

    @Test
    fun `delete on the voice screen's row deletes one letter and goes on while held`() {
        kb.start()
        kb.field.commitText("سلام دنیا", 1)
        kb.idle()
        val key = voiceButton(delete)
        fun touch(action: Int) {
            val t = android.os.SystemClock.uptimeMillis()
            val e = android.view.MotionEvent.obtain(t, t, action, 5f, 5f, 0)
            key.dispatchTouchEvent(e)
            e.recycle()
        }
        // The row's key, not the round one beside the microphone.
        assertEquals("in the bottom row", span(voiceButton(enter)).first, span(key).first)
        touch(android.view.MotionEvent.ACTION_DOWN)
        touch(android.view.MotionEvent.ACTION_UP)
        kb.idle()
        assertEquals("سلام دنی", kb.field.value)
        touch(android.view.MotionEvent.ACTION_DOWN)
        kb.idle(3000)
        touch(android.view.MotionEvent.ACTION_UP)
        kb.idle()
        assertTrue("held: more than one letter went: «${kb.field.value}»", kb.field.value.length < "سلام دن".length)
    }

    @Test
    fun `the letters key of the voice row shows the keys`() {
        kb.start()
        kb.tap(kb.voiceView, letters)
        assertEquals(View.GONE, kb.voiceView.visibility)
        assertEquals(View.VISIBLE, kb.keysView.visibility)
        kb.type("م")
        assertEquals("م", kb.field.value)
    }
}
