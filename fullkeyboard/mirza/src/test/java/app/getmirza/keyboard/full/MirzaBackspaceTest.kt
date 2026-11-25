package app.getmirza.keyboard.full

import android.content.SharedPreferences
import android.os.SystemClock
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethod
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.anysoftkeyboard.saywhat.PublicNotice
import com.menny.android.anysoftkeyboard.AnyApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Backspace after a word the keyboard wrote in one action (spec پ۴, پ۴ب; owner, 25 Nov 2026 on 1.0.14-alpha15:
 * "when it writes a word and I press backspace, it deletes letter by letter"). Drives the real full keyboard service
 * (MirzaFullKeyboardService and the engine under it) with key presses, swipes and suggestion picks on a fake field.
 * Corrections come from Mirza's real suggestion rewriter step ([MirzaHalfSpace.rewrite]) with a small test table,
 * because the native dictionary does not run here.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaBackspaceTest {
    /** The full keyboard's app without sign-in, reporting and updates; Persian, English and Arabic keys on. */
    class TestApp : AnyApplication() {
        override fun createPublicNotices(): List<PublicNotice> = emptyList()
        override fun onSharedPreferencesReady(sp: SharedPreferences) {}
        override fun onCreate() {
            super.onCreate()
            val factory = getKeyboardFactory(this)
            factory.allAddOns
            val order = listOf(
                MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID,
                MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID,
                MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID,
            )
            order.forEach { factory.setAddOnEnabled(it, true) }
            factory.setAddOnIdsOrder(order)
        }
    }

    /** The real service, with access to the current keys and the swipe word list for the test. */
    class Service : MirzaFullKeyboardService() {
        fun keys(): AnyKeyboard = currentKeyboard!!
        fun privateMode(on: Boolean) = setIncognito(on, true)
    }

    /** Typed word -> the word the keyboard writes on space (auto-correct). */
    private val corrections = mapOf(
        "سلم" to "سلام",
        "میروم" to "می‌روم",
        "teh" to "the",
        "السلم" to "السلام",
    )

    private lateinit var service: Service
    private lateinit var field: FakeField
    private lateinit var im: android.inputmethodservice.AbstractInputMethodService.AbstractInputMethodImpl

    @Before
    fun setUp() {
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter =
            AnySoftKeyboardSuggestions.SuggestionRewriter { typed, list, highlighted, autoCorrect ->
                MirzaHalfSpace.rewrite(corrections[typed.toString()], typed, list, highlighted, autoCorrect)
            }
        service = Robolectric.buildService(Service::class.java).create().get()
        im = service.onCreateInputMethodInterface()
        im.createSession { session -> session.toggleSoftInput(InputMethod.SHOW_EXPLICIT, 0) }
        im.showSoftInput(InputMethod.SHOW_EXPLICIT, null)
        field = FakeField(service)
        im.startInput(field, textField())
        TestRxSchedulers.drainAllTasks()
        // Shows the keys (creates the input view and starts it); the last step, putting the window on a screen, needs
        // a window token that a test has no way to get, and the keys work without it.
        runCatching { service.showWindow(true) }
        TestRxSchedulers.drainAllTasks()
    }

    @After
    fun tearDown() {
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
    }

    private fun textField() = EditorInfo().apply {
        packageName = "com.example.notes"
        inputType = EditorInfo.TYPE_CLASS_TEXT
    }

    private fun idle(ms: Long = 200) = TestRxSchedulers.foregroundAdvanceBy(ms)

    private fun press(code: Int, waitForApp: Boolean = true) {
        val key = service.keys().keys.firstOrNull { it.primaryCode == code }
        service.onPress(code)
        service.onKey(code, key, 0, intArrayOf(code), true)
        service.onRelease(code)
        if (waitForApp) idle()
    }

    private fun type(text: String) = text.forEach { press(it.code) }
    private fun space() = press(KeyCodes.SPACE)
    private fun backspace(waitForApp: Boolean = true) = press(KeyCodes.DELETE, waitForApp)

    private fun pick(word: String) {
        service.pickSuggestionManually(0, word)
        idle()
    }

    /** A swipe through the keys of [word] (the engine's own test path: start, points every third of a key, done). */
    private fun swipe(word: String) {
        val keyboard = service.keys()
        fun key(c: Char): Keyboard.Key = keyboard.keys.first { it.primaryCode == c.code }
        var from = key(word[0])
        service.onPress(from.primaryCode)
        assertTrue(
            "swipe start",
            service.onGestureTypingInputStart(Keyboard.Key.getCenterX(from), Keyboard.Key.getCenterY(from), from as AnyKeyboard.AnyKey, SystemClock.uptimeMillis()),
        )
        for (c in word.drop(1)) {
            val to = key(c)
            val steps = 6
            for (i in 1..steps) {
                idle(16)
                val x = Keyboard.Key.getCenterX(from) + (Keyboard.Key.getCenterX(to) - Keyboard.Key.getCenterX(from)) * i / steps
                val y = Keyboard.Key.getCenterY(from) + (Keyboard.Key.getCenterY(to) - Keyboard.Key.getCenterY(from)) * i / steps
                service.onGestureTypingInput(x, y, SystemClock.uptimeMillis())
            }
            from = to
        }
        idle(16)
        assertTrue("swipe accepted", service.onGestureTypingInputDone())
        service.onRelease(from.primaryCode)
        idle()
    }

    /** Gives the engine's swipe decoder for the current keys the test word list, and waits until it is ready. */
    private fun swipeReady() {
        val field = com.anysoftkeyboard.ime.AnySoftKeyboardWithGestureTyping::class.java.getDeclaredField("mCurrentGestureDetector")
        val detector = field.apply { isAccessible = true }.get(service) as com.anysoftkeyboard.gesturetyping.GestureTypingDetector
        val words = ShadowTestWordList.WORDS.map { it.toCharArray() }.toTypedArray()
        detector.setWords(listOf(words), listOf(IntArray(words.size) { 150 }))
        TestRxSchedulers.drainAllTasks()
        idle()
    }

    // ---- 1. Swipe word and picked suggestion: the first backspace removes the whole word and its space ----

    @Test
    fun `a swiped word goes with one backspace`() {
        swipeReady()
        swipe("سلام")
        assertEquals("سلام", field.value)
        backspace()
        assertEquals("", field.value)
    }

    @Test
    fun `a swiped word after typed text goes with the space the swipe added, then letters go one by one`() {
        swipeReady()
        type("من")
        swipe("سلام")
        assertEquals("من سلام", field.value)
        backspace()
        assertEquals("من", field.value)
        backspace()
        assertEquals("م", field.value)
    }

    @Test
    fun `a second swiped word goes alone and leaves the first word`() {
        swipeReady()
        swipe("سلام")
        swipe("سلام")
        assertEquals("سلام سلام", field.value)
        backspace()
        assertEquals("سلام ", field.value)
    }

    @Test
    fun `a picked suggestion goes with its automatic space in one backspace`() {
        type("من ")
        type("سل")
        pick("سلام")
        assertEquals("من سلام ", field.value)
        backspace()
        assertEquals("من ", field.value)
        backspace()
        assertEquals("من", field.value)
    }

    @Test
    fun `a picked next word goes with one backspace`() {
        type("سلام")
        space()
        pick("خوبی")
        assertEquals("سلام خوبی ", field.value)
        backspace()
        assertEquals("سلام ", field.value)
    }

    @Test
    fun `an english and an arabic picked word go with one backspace`() {
        type("th")
        pick("the")
        assertEquals("the ", field.value)
        backspace()
        assertEquals("", field.value)
        type("مر")
        pick("مرحبا")
        assertEquals("مرحبا ", field.value)
        backspace()
        assertEquals("", field.value)
    }

    @Test
    fun `holding backspace after a picked word removes the word then single letters`() {
        type("من ")
        pick("سلام")
        // A held key repeats DELETE without waiting for the app between repeats.
        backspace(waitForApp = false)
        backspace(waitForApp = false)
        idle()
        assertEquals("من", field.value)
    }

    // ---- 2. Auto-corrected word: the first backspace brings back the user's own word ----

    @Test
    fun `backspace after an auto-correction restores the typed word`() {
        type("سلم")
        space()
        assertEquals("سلام ", field.value)
        backspace()
        assertEquals("سلم", field.value)
        space()
        assertEquals("the restored word is not corrected again on the next space", "سلم ", field.value)
    }

    @Test
    fun `backspace after the half-space rewrite restores the typed word`() {
        type("میروم")
        space()
        assertEquals("می‌روم ", field.value)
        backspace()
        assertEquals("میروم", field.value)
    }

    @Test
    fun `english and arabic corrections are restored too`() {
        type("teh")
        space()
        assertEquals("the ", field.value)
        backspace()
        assertEquals("teh", field.value)
        space()
        type("السلم")
        space()
        assertEquals("teh السلام ", field.value)
        backspace()
        assertEquals("teh السلم", field.value)
    }

    @Test
    fun `backspace right after space, before the app reports the cursor, still restores the typed word`() {
        type("سلم")
        press(KeyCodes.SPACE, waitForApp = false)
        backspace(waitForApp = false)
        idle()
        assertEquals("سلم", field.value)
    }

    // ---- 3. A word typed letter by letter and not changed: letter by letter (owner's decision) ----

    @Test
    fun `a typed word deletes letter by letter`() {
        type("سلام")
        backspace()
        assertEquals("سلا", field.value)
        type("م")
        space()
        assertEquals("سلام ", field.value)
        backspace()
        assertEquals("سلام", field.value)
        backspace()
        assertEquals("سلا", field.value)
    }

    // ---- 4. Moving the cursor, another key, or another field cancels the whole-word delete ----

    @Test
    fun `moving the cursor after a pick cancels the whole-word delete`() {
        type("من ")
        pick("سلام")
        field.setSelection(2, 2)
        idle()
        field.setSelection(field.value.length, field.value.length)
        idle()
        backspace()
        assertEquals("من سلام", field.value)
    }

    @Test
    fun `moving the cursor into a swiped word cancels the whole-word delete`() {
        swipeReady()
        swipe("سلام")
        field.setSelection(2, 2)
        idle()
        backspace()
        assertEquals("سام", field.value)
    }

    @Test
    fun `another key after a pick cancels the whole-word delete`() {
        type("من ")
        pick("سلام")
        type("ب")
        backspace()
        assertEquals("من سلام ", field.value)
        backspace()
        assertEquals("من سلام", field.value)
    }

    @Test
    fun `another field cancels the whole-word delete`() {
        type("من ")
        pick("سلام")
        im.restartInput(field, textField())
        idle()
        backspace()
        assertEquals("من سلام", field.value)
    }

    @Test
    fun `moving the cursor after a correction cancels the restore`() {
        type("سلم")
        space()
        field.setSelection(1, 1)
        idle()
        field.setSelection(field.value.length, field.value.length)
        idle()
        backspace()
        assertEquals("سلام", field.value)
    }

    // ---- 5. A word restored twice is never auto-corrected again ----

    private fun restoreOnce() {
        type("سلم")
        space()
        assertEquals("سلام ", field.value.takeLast(5))
        backspace()
        space()
    }

    @Test
    fun `a word restored twice is not auto-corrected again`() {
        restoreOnce()
        restoreOnce()
        type("سلم")
        space()
        assertEquals("سلم سلم سلم ", field.value)
    }

    @Test
    fun `restores in private mode are not remembered`() {
        service.privateMode(true)
        restoreOnce()
        restoreOnce()
        service.privateMode(false)
        type("سلم")
        space()
        assertEquals("سلم سلم سلام ", field.value)
    }

    @Test
    fun `the restored-twice list is kept on the phone and read when the keyboard starts again`() {
        restoreOnce()
        restoreOnce()
        val prefs = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("mirza_restored_words", android.content.Context.MODE_PRIVATE)
        waitFor("saved") { prefs.getString("words", "") == "سلم\t2" }
        setUp() // a new keyboard service, as after the phone restarts the keyboard
        waitFor("read") {
            val field = MirzaFullKeyboardService::class.java.getDeclaredField("restoredWords").apply { isAccessible = true }
            !(field.get(service) as MirzaRestoredWords).mayCorrect("سلم")
        }
        type("سلم")
        space()
        assertEquals("سلم ", field.value)
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < until)
            Thread.sleep(10)
        }
    }

    @Test
    fun `picking another swipe candidate deletes it with the swipe's space`() {
        swipeReady()
        type("من")
        swipe("سلام")
        pick("سال")
        assertEquals("من سال ", field.value)
        backspace()
        assertEquals("من", field.value)
    }
}
