package app.getmirza.keyboard.full

import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.widget.EditText
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 22 Dec 2026 (Bank Melli's app, a web page's name field, English keys): every key wrote the whole word again
 * («hhehelhellhello»). The page keeps the text of the word being typed and drops its composing region, so the next
 * update of the word is inserted instead of replacing it. The keyboard sees the report without a composing region,
 * checks once that the word is in the field, and writes letter by letter until the next field.
 * A field that composes as it should keeps its suggestions and corrections.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaComposingLostTest {
    private val kb = KeyboardHarness()

    @Before fun setUp() {
        // Under Android 13 the engine's receiver needs the app's own permission, which Robolectric does not grant by itself.
        org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication())
            .grantPermissions("app.getmirza.keyboard.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        kb.start(mapOf("teh" to "the"))
    }
    @After fun tearDown() = kb.stop()

    private fun english() = kb.press(KeyCodes.MODE_ALPHABET)

    /** How often this keyboard service saw a field lose the composing region ([`the loss is counted once and the next field composes again`] fails if the count is gone). */
    private fun lostEvents(): Int = runCatching {
        MirzaFullKeyboardService::class.java.getDeclaredField("composingLostSeen").apply { isAccessible = true }.getInt(kb.service)
    }.getOrDefault(0)

    /** The field keeps the text of a composing update and drops its composing region: one report, no region. */
    private inner class DropsComposing(val target: FakeField, val restart: Boolean) : InputConnectionWrapper(target, true) {
        lateinit var info: EditorInfo
        private fun dropped() {
            target.finishComposingText()
            target.endBatchEdit()
            // Chromium: a script that changes the value cancels the composition and may restart the input.
            if (restart) Handler(Looper.getMainLooper()).post { kb.im.restartInput(this, info) }
        }
        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            target.beginBatchEdit()
            target.setComposingText(text, newCursorPosition)
            dropped()
            return true
        }
        override fun setComposingRegion(start: Int, end: Int): Boolean {
            target.beginBatchEdit()
            target.setComposingRegion(start, end)
            dropped()
            return true
        }
    }

    private fun webField(app: String = "com.example.web") = EditorInfo().apply {
        packageName = app
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT
    }

    private fun broken(restart: Boolean = false, englishKeys: Boolean = true) {
        val ic = DropsComposing(kb.field, restart)
        ic.info = webField()
        kb.im.restartInput(ic, ic.info)
        kb.idle()
        if (englishKeys) english()
    }

    // ---- The field that drops the composing region

    @Test
    fun `letters are written once in a field that drops the composing region`() {
        broken()
        kb.type("hello")
        assertEquals("hello", kb.field.value)
    }

    @Test
    fun `a word and a space are written once`() {
        broken()
        kb.type("hello"); kb.space()
        kb.type("the"); kb.space()
        assertEquals("hello the ", kb.field.value)
    }

    @Test
    fun `space writes no second copy of a word it would have corrected`() {
        broken()
        kb.type("teh"); kb.space()
        assertEquals("teh ", kb.field.value)
    }

    @Test
    fun `backspace deletes one letter and writes nothing`() {
        broken()
        kb.type("hel"); kb.backspace(); kb.type("p")
        assertEquals("hep", kb.field.value)
    }

    @Test
    fun `persian letters are written once`() {
        broken(englishKeys = false)
        kb.type("سلام"); kb.space()
        assertEquals("سلام ", kb.field.value)
    }

    @Test
    fun `a swiped word is written once and the space after it writes no second copy`() {
        broken(englishKeys = false)
        kb.swipeReady()
        kb.swipe("سلام")
        assertEquals("سلام", kb.field.value)
        kb.space()
        kb.type("من")
        assertEquals("سلام من", kb.field.value)
    }

    @Test
    fun `the loss is counted once and the next field composes again`() {
        broken()
        kb.type("hello"); kb.space(); kb.type("hello")
        assertEquals(1, lostEvents())
        assertFalse("letter by letter in this field", kb.service.isPredictionOnForTests())
        // The next field keeps its composing region: suggestions and corrections are back.
        kb.field.appReplace("")
        kb.reopen()
        assertTrue("predictions in the next field", kb.service.isPredictionOnForTests())
        kb.type("teh"); kb.space()
        assertEquals("the ", kb.field.value)
        assertEquals(1, lostEvents())
    }

    @Test
    fun `a field that also restarts the input after each drop writes letters once`() {
        broken(restart = true)
        kb.type("hello"); kb.space()
        assertEquals("hello ", kb.field.value)
    }

    // ---- Owner, 26 Dec 2026: the same app still doubled, and the loss was never detected on a real phone

    /** The page adds each composing update to what it holds and gives no sign of it. */
    private inner class AddsEachUpdate(val target: FakeField) : InputConnectionWrapper(target, true) {
        override fun setComposingText(text: CharSequence, newCursorPosition: Int) = target.commitText(text, newCursorPosition)
        override fun setComposingRegion(start: Int, end: Int) = true
    }

    private fun bank() {
        val info = webField("ir.bmi.bam.nativeweb")
        kb.im.restartInput(AddsEachUpdate(kb.field), info)
        kb.idle()
    }

    @Test
    fun `the bank app gets each letter once, and a correction replaces the word`() {
        bank()
        english()
        kb.type("teh"); kb.space(); kb.type("moham")
        assertEquals("the moham", kb.field.value)
        assertTrue("suggestions stay on", kb.service.isPredictionOnForTests())
    }

    @Test
    fun `the bank app takes a backspace into a word and goes on`() {
        bank()
        english()
        kb.type("hel"); kb.backspace(); kb.type("p"); kb.space(); kb.backspace(); kb.type("s")
        assertEquals("heps", kb.field.value)
    }

    @Test
    fun `swipe works in the bank app and the word is written once`() {
        bank()
        kb.swipeReady()
        kb.swipe("سلام")
        assertEquals("سلام", kb.field.value)
        kb.space(); kb.type("من")
        assertEquals("سلام من", kb.field.value)
    }

    // ---- Fields that compose as they should: nothing changes

    private fun healthyEnglish() { english(); assertTrue(kb.service.isPredictionOnForTests()) }

    @Test
    fun `a field that keeps its composing region is corrected as before`() {
        healthyEnglish()
        kb.type("teh")
        assertEquals("teh", kb.field.composingText)
        kb.space()
        assertEquals("the ", kb.field.value)
        assertEquals(0, lostEvents())
        assertTrue(kb.service.isPredictionOnForTests())
    }

    @Test
    fun `late reports of a busy app do not switch the word off`() {
        healthyEnglish()
        kb.field.holdReports = true
        "teh".forEach { kb.press(it.code, waitForApp = false) }
        kb.field.releaseReports()
        kb.idle()
        assertEquals("teh", kb.field.composingText)
        kb.space()
        assertEquals("the ", kb.field.value)
        assertEquals(0, lostEvents())
    }

    @Test
    fun `one report for several letters does not switch the word off`() {
        healthyEnglish()
        kb.field.holdReports = true
        "te".forEach { kb.press(it.code, waitForApp = false) }
        kb.field.releaseNewestOnly()
        kb.idle()
        kb.type("h"); kb.space()
        assertEquals("the ", kb.field.value)
        assertEquals(0, lostEvents())
    }

    /** The app first reports the new cursor without the composing region, then the region (two reports for one edit). */
    private inner class RegionReportedLate(val target: FakeField) : InputConnectionWrapper(target, true) {
        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            val old = target.cursor
            target.holdReports = true
            val done = target.setComposingText(text, newCursorPosition)
            val now = target.cursor
            Handler(Looper.getMainLooper()).post { kb.service.onUpdateSelection(old, old, now, now, -1, -1) }
            target.releaseReports()
            return done
        }
    }

    @Test
    fun `a region that is reported a moment after the cursor does not switch the word off`() {
        val ic = RegionReportedLate(kb.field)
        kb.im.restartInput(ic, kb.textField())
        kb.idle()
        healthyEnglish()
        kb.type("teh")
        assertEquals("teh", kb.field.composingText)
        kb.space()
        assertEquals("the ", kb.field.value)
        assertEquals(0, lostEvents())
        assertTrue(kb.service.isPredictionOnForTests())
    }

    /**
     * A real Android text field whose reports never name the composing region (an app with its own reporting). The
     * field still composes: on Android 13 and later the keyboard asks the field itself and leaves it alone.
     */
    private inner class NeverReportsRegion {
        val editor = EditText(kb.service.applicationContext).apply { inputType = InputType.TYPE_CLASS_TEXT }
        private val main = Handler(Looper.getMainLooper())
        private var last = intArrayOf(0, 0)
        private var depth = 0
        private fun sync() {
            if (depth > 0) return
            val now = intArrayOf(editor.selectionStart, editor.selectionEnd)
            if (now.contentEquals(last)) return
            val old = last
            last = now
            main.post { kb.service.onUpdateSelection(old[0], old[1], now[0], now[1], -1, -1) }
        }
        inner class Wire(base: InputConnection) : InputConnectionWrapper(base, true) {
            override fun beginBatchEdit(): Boolean { depth++; return super.beginBatchEdit() }
            override fun endBatchEdit(): Boolean { depth = maxOf(0, depth - 1); return super.endBatchEdit().also { sync() } }
            override fun commitText(text: CharSequence, newCursorPosition: Int) = super.commitText(text, newCursorPosition).also { sync() }
            override fun setComposingText(text: CharSequence, newCursorPosition: Int) = super.setComposingText(text, newCursorPosition).also { sync() }
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int) = super.deleteSurroundingText(beforeLength, afterLength).also { sync() }
            override fun finishComposingText() = super.finishComposingText().also { sync() }
        }
        fun connect() {
            val info = EditorInfo()
            val base = editor.onCreateInputConnection(info)!!
            info.packageName = "com.example.editor"
            kb.im.restartInput(Wire(base), info)
            kb.idle()
        }
        val composing: String get() {
            val s = BaseInputConnection.getComposingSpanStart(editor.text)
            return if (s < 0) "" else editor.text.substring(s, BaseInputConnection.getComposingSpanEnd(editor.text))
        }
    }

    @Test
    fun `a field that composes but never reports its region keeps its corrections`() {
        val field = NeverReportsRegion()
        field.connect()
        healthyEnglish()
        kb.type("teh")
        assertEquals("teh", field.composing)
        kb.space()
        assertEquals("the ", field.editor.text.toString())
        assertEquals(0, lostEvents())
        assertTrue(kb.service.isPredictionOnForTests())
    }

    @Test
    @Config(sdk = [31])
    fun `before Android 13 an ordinary field that never reports its region keeps its corrections`() =
        `a field that composes but never reports its region keeps its corrections`()
}
