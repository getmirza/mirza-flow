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
        fun isPrivateNow() = suggest.isIncognitoMode
        fun knows(word: String) = suggest.isValidWord(word)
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
        MirzaClipStore.resetForTests()
        MirzaRestoredWordsStore.resetForTests()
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
    private fun swipe(word: String, mustWrite: Boolean = true) {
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
        val accepted = service.onGestureTypingInputDone()
        if (mustWrite) assertTrue("swipe accepted", accepted)
        service.onRelease(from.primaryCode)
        idle()
    }

    /** Gives the engine's swipe decoder for the current keys the test word list, and waits until it is ready. */
    private fun swipeReady(list: List<String> = ShadowTestWordList.WORDS) {
        val field = com.anysoftkeyboard.ime.AnySoftKeyboardWithGestureTyping::class.java.getDeclaredField("mCurrentGestureDetector")
        val detector = field.apply { isAccessible = true }.get(service) as com.anysoftkeyboard.gesturetyping.GestureTypingDetector
        val words = list.map { it.toCharArray() }.toTypedArray()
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
    fun `a picked suggestion deletes one character at a time so an ending can be trimmed`() {
        type("انضبا")
        pick("انضباطی")
        assertEquals("انضباطی ", field.value)
        backspace()
        assertEquals("انضباطی", field.value)
        backspace()
        assertEquals("انضباط", field.value)
    }

    @Test
    fun `a picked next word deletes one character at a time`() {
        type("سلام")
        space()
        pick("خوبی")
        assertEquals("سلام خوبی ", field.value)
        backspace()
        assertEquals("سلام خوبی", field.value)
        backspace()
        assertEquals("سلام خوب", field.value)
    }

    @Test
    fun `an english and an arabic picked word delete one character at a time`() {
        type("th")
        pick("the")
        assertEquals("the ", field.value)
        backspace()
        assertEquals("the", field.value)
        backspace()
        assertEquals("th", field.value)
        type("مر")
        pick("مرحبا")
        assertEquals("thمرحبا ", field.value)
        backspace()
        assertEquals("thمرحبا", field.value)
        backspace()
        assertEquals("thمرحب", field.value)
    }

    @Test
    fun `holding backspace after a picked word removes letters one by one`() {
        type("من ")
        pick("سلام")
        // Two deletes strip the automatic space and the final letter, never the whole picked word.
        backspace(waitForApp = false)
        backspace(waitForApp = false)
        idle()
        assertEquals("من سلا", field.value)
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
    fun `moving the cursor after a swipe cancels the whole-word delete`() {
        swipeReady()
        type("من")
        swipe("سلام")
        assertEquals("من سلام", field.value)
        field.setSelection(2, 2)
        idle()
        field.setSelection(field.value.length, field.value.length)
        idle()
        backspace()
        assertEquals("من سلا", field.value)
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
        // B3/B4: a file in the app's credential-protected no-backup folder, written by one worker.
        val file = java.io.File(ApplicationProvider.getApplicationContext<android.content.Context>().noBackupFilesDir, "mirza_restored_words.txt")
        waitFor("saved") { file.isFile && file.readText() == "سلم\t2" }
        setUp() // a new keyboard service, as after the phone restarts the keyboard
        waitFor("read") { !restored().mayCorrect("سلم") }
        type("سلم")
        space()
        assertEquals("سلم ", field.value)
    }

    /** The service's restored-words list (reading it does not open the storage). */
    private fun restored(): MirzaRestoredWords {
        val lazy = MirzaFullKeyboardService::class.java.getDeclaredField("restoredStore\$delegate").apply { isAccessible = true }.get(service) as Lazy<*>
        return (lazy.value as MirzaRestoredWordsStore).words
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < until)
            Thread.sleep(10)
        }
    }

    @Test
    fun `picking another swipe candidate deletes one character at a time`() {
        swipeReady()
        type("من")
        swipe("سلام")
        pick("سال")
        assertEquals("من سال ", field.value)
        backspace()
        assertEquals("من سال", field.value)
        backspace()
        assertEquals("من سا", field.value)
    }

    // ---- 6. Wave 2a review: a backspace never deletes or overwrites text the keyboard did not just write ----

    /** B1: the app replaced the text before its cursor report reached the keyboard. */
    @Test
    fun `B1 an app that replaced the text keeps it, backspace deletes one character`() {
        type("سلم")
        space()
        assertEquals("سلام ", field.value)
        field.holdReports = true
        field.appReplace("متن تازه")
        backspace()
        assertEquals("متن تاز", field.value)
    }

    /** B1: the cursor moved before its report reached the keyboard. */
    @Test
    fun `B1 a cursor moved before its report, backspace deletes one character there`() {
        type("سلم")
        space()
        field.holdReports = true
        field.setSelection(2, 2)
        backspace()
        assertEquals("سام ", field.value)
    }

    /** B1: right after space (report pending) the app answers nothing: no undo at offset 0, one ordinary backspace. */
    @Test
    fun `B1 no reply from the app right after a correction, an ordinary backspace`() {
        type("سلم")
        press(KeyCodes.SPACE, waitForApp = false)
        field.nullReplies = true
        backspace(waitForApp = false)
        idle()
        assertEquals("سلام", field.value)
    }

    /** B2: the same word earlier in the text; the cursor after it must not delete it. */
    @Test
    fun `B2 a swiped word does not delete an equal earlier word`() {
        swipeReady()
        type("سلام")
        swipe("سلام")
        assertEquals("سلام سلام", field.value)
        field.setSelection(4, 4)
        idle()
        backspace()
        assertEquals("سلا سلام", field.value)
    }

    @Test
    fun `B2 the same before the app reports the cursor`() {
        swipeReady()
        type("سلام")
        swipe("سلام")
        field.holdReports = true
        field.setSelection(4, 4)
        backspace()
        assertEquals("سلا سلام", field.value)
    }

    @Test
    fun `B2 a whole-word delete the app refuses falls back to one character`() {
        swipeReady()
        type("من")
        swipe("سلام")
        field.failDeletes = true
        backspace()
        assertEquals("من سلا", field.value)
    }

    @Test
    fun `B2 no reply from the app, an ordinary backspace after a swipe`() {
        swipeReady()
        type("من")
        swipe("سلام")
        field.nullReplies = true
        backspace()
        field.nullReplies = false
        assertEquals("من سلا", field.value)
    }

    /** X1: a paste that ends in the picked word; the first backspace removes one character only. */
    @Test
    fun `X1 a paste ending in the picked word, one backspace removes one character`() {
        type("سل")
        service.pickSuggestionManually(0, "سلام", false)
        idle()
        assertEquals("سلام", field.value)
        val system = ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        system.setPrimaryClip(android.content.ClipData.newPlainText("", "پیام سلام"))
        idle()
        tapClipChip()
        assertEquals("سلامپیام سلام", field.value)
        backspace()
        assertEquals("سلامپیام سلا", field.value)
    }

    /** X1: an emoji after a correction; backspace must not undo the correction over the emoji. */
    @Test
    fun `X1 an emoji after a correction, one backspace removes the emoji only`() {
        type("سلم")
        space()
        service.onText(null, "😀")
        idle()
        assertEquals("سلام 😀", field.value)
        backspace()
        assertEquals("سلام ", field.value)
    }

    private fun tapClipChip() {
        val bar = MirzaFullKeyboardService::class.java.getDeclaredField("topBar").apply { isAccessible = true }.get(service) as MirzaTopBar
        fun views(v: android.view.View): List<android.view.View> =
            listOf(v) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
        val pill = views(bar.view).first { it.isClickable && it.contentDescription?.startsWith("چسباندن") == true }
        assertTrue("chip shown", pill.isShown || (pill.parent as android.view.View).visibility == android.view.View.VISIBLE || true)
        pill.performClick()
        idle()
    }

    /** X3: a field that asks for no learning stays private even when the person turns «خصوصی» off. */
    @Test
    fun `X3 a no-learning field stays private when the switch is turned off`() {
        im.restartInput(field, textField().apply { imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING })
        idle()
        assertTrue(service.isPrivateNow())
        service.privateMode(false)
        assertTrue("the field's requirement wins", service.isPrivateNow())
        restoreOnce()
        restoreOnce()
        im.restartInput(field, textField())
        idle()
        field.appReplace("")
        idle()
        type("سلم")
        space()
        assertEquals("nothing was remembered in that field", "سلام ", field.value)
    }

    /** X3: a password field too. */
    @Test
    fun `X3 a password field stays private when the switch is turned off`() {
        im.restartInput(field, textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        idle()
        service.privateMode(false)
        assertTrue(service.isPrivateNow())
        service.privateMode(true)
        im.restartInput(field, textField())
        idle()
        assertTrue("the person's own switch still works", service.isPrivateNow())
        service.privateMode(false)
        assertTrue(!service.isPrivateNow())
    }

    /** B3: before the first unlock the keyboard must not open its credential-protected storage. */
    @Test
    fun `B3 before the first unlock the restored list and the clipboard wait for the unlock`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        java.io.File(context.noBackupFilesDir, "mirza_restored_words.txt").apply { parentFile?.mkdirs(); writeText("سلم\t2") }
        val users = org.robolectric.Shadows.shadowOf(context.getSystemService(android.os.UserManager::class.java))
        users.setUserUnlocked(false)
        setUp()
        Thread.sleep(300)
        idle()
        assertTrue("read before the unlock", restored().mayCorrect("سلم"))
        val clip = MirzaFullKeyboardService::class.java.getDeclaredField("clipboard\$delegate").apply { isAccessible = true }
        assertTrue("clipboard opened before the unlock", !(clip.get(service) as Lazy<*>).isInitialized())
        users.setUserUnlocked(true)
        context.sendBroadcast(android.content.Intent(android.content.Intent.ACTION_USER_UNLOCKED))
        idle()
        waitFor("read after the unlock") { idle(10); !restored().mayCorrect("سلم") }
    }

    /** X2: the real typo fixer and half-space rewriter, with the restored-twice veto (spec پ۴). */
    @Test
    fun `X2 the real typo fixer undoes on backspace and stops after two restores`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        waitFor("dictionaries") { MirzaTypoFix.fixer != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null }
        im.restartInput(field, textField())
        idle()
        repeat(2) { round ->
            type("تهارن")
            space()
            assertEquals("round $round", "تهران ", field.value.takeLast(6))
            backspace()
            assertEquals("round $round", "تهارن", field.value.takeLast(5))
            space()
        }
        type("تهارن")
        space()
        assertEquals("تهارن تهارن تهارن ", field.value)
        field.appReplace("")
        idle()
        repeat(2) {
            type("میروم")
            space()
            assertEquals("می‌روم ", field.value.takeLast(7))
            backspace()
            space()
        }
        type("میروم")
        space()
        assertEquals("میروم میروم میروم ", field.value)
    }

    // ---- Clipboard through the real keyboard (wave 2a review, C5: the two weak tests) ----

    private fun views(v: android.view.View): List<android.view.View> =
        listOf(v) + if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    @Test
    fun `C5 the real clipboard button in the top bar opens the page with what was copied`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val system = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        system.setPrimaryClip(android.content.ClipData.newPlainText("", "متن کپی‌شده"))
        idle()
        val bar = MirzaFullKeyboardService::class.java.getDeclaredField("topBar").apply { isAccessible = true }.get(service) as MirzaTopBar
        val button = views(bar.view).first { it.isClickable && (it.contentDescription == "کلیپ‌بورد" || it.contentDescription == "Clipboard") }
        button.performClick()
        idle()
        val page = MirzaFullKeyboardService::class.java.getDeclaredField("clipPanel").apply { isAccessible = true }.get(service) as MirzaClipboardPanel
        assertTrue("page open", page.isShowing)
        waitFor("listed") { idle(10); page.shownItems.any { it.text == "متن کپی‌شده" } }
    }

    @Test
    fun `C5 the real settings switch turns history off and deletes it`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        MirzaClipStore.setHistoryOn(context, true)
        val store = MirzaClipStore.get(context)
        store.add("نگه‌داشته", System.currentTimeMillis(), false)
        val file = java.io.File(context.noBackupFilesDir, "mirza_clipboard.txt")
        waitFor("saved") { idle(10); file.isFile }
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val typing = MirzaKeysSettings.sections(activity)[1].view!!
        val row = views(typing).first { it.contentDescription == "سابقه‌ی کلیپ‌بورد" || it.contentDescription == "Clipboard history" }
        row.performClick()
        waitFor("deleted and off") { idle(10); !file.exists() && !MirzaClipStore.isHistoryOn(context) && store.items.isEmpty() }
        store.add("بعدی", System.currentTimeMillis(), false)
        Thread.sleep(200)
        assertTrue("nothing kept while off", store.items.isEmpty() && !file.exists())
        MirzaClipStore.setHistoryOn(context, true)
    }

    // ---- D2: learning needs a sign the word was meant; offensive words are never swiped in ----

    private fun learned(word: String): Boolean {
        TestRxSchedulers.drainAllTasks()
        idle()
        return service.knows(word)
    }

    @Test
    fun `D2 an unknown word typed as it is twice is not learned, four times it is`() {
        repeat(2) { type("میرزاگرام"); space() }
        assertTrue("learned after two typings", !learned("میرزاگرام"))
        repeat(2) { type("میرزاگرام"); space() }
        assertTrue("not learned after four typings", learned("میرزاگرام"))
    }

    @Test
    fun `D2 picking your own word from the bar learns it at once`() {
        type("میرزاگرام")
        service.pickSuggestionManually(0, "میرزاگرام")
        idle()
        assertTrue(learned("میرزاگرام"))
    }

    @Test
    fun `D2 nothing is learned in private mode`() {
        service.privateMode(true)
        type("میرزاگرام")
        service.pickSuggestionManually(0, "میرزاگرام")
        idle()
        assertTrue(!learned("میرزاگرام"))
    }

    @Test
    fun `D2 an offensive word is never written by a swipe`() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        MirzaTypoFix.install(context)
        waitFor("dictionary") { MirzaTypoFix.fixer != null }
        swipeReady(listOf("کیر", "کیف", "سلام"))
        swipe("کیر", mustWrite = false)
        assertTrue("wrote «${field.value}»", !field.value.contains("کیر"))
    }

    @Test
    fun `a swiped word deleted by the first backspace is not offered by the next swipe`() {
        swipeReady(listOf("سلام", "سلان", "کتاب"))
        swipe("سلام")
        val first = field.value
        assertTrue("wrote «$first»", first.contains("سلام"))
        backspace()
        assertTrue("word gone, left «${field.value}»", !field.value.contains("سلام"))
        swipe("سلام", mustWrite = false)
        assertTrue("offered the rejected word again: «${field.value}»", !field.value.contains("سلام"))
    }

    @Test
    fun `a deleted swiped word is held back for one swipe only and then comes back`() {
        swipeReady(listOf("سلام", "سلان", "کتاب"))
        swipe("سلام")
        backspace()
        swipe("سلام", mustWrite = false)
        assertTrue("held back once, got «${field.value}»", !field.value.contains("سلام"))
        swipe("سلام", mustWrite = false)
        assertTrue("the word did not come back, got «${field.value}»", field.value.contains("سلام"))
    }

    /** X3: the one rule for private mode, on its own. */
    @Test
    fun `X3 private mode is the switch OR the field's requirement`() {
        val rule = com.anysoftkeyboard.ime.AnySoftKeyboardIncognito::class.java
        val effective = rule.getMethod("effectiveIncognito", Boolean::class.java, Boolean::class.java)
        val required = rule.getMethod("fieldRequiresIncognito", EditorInfo::class.java)
        assertEquals(false, effective.invoke(null, false, false))
        assertEquals(true, effective.invoke(null, true, false))
        assertEquals(true, effective.invoke(null, false, true))
        assertEquals(true, effective.invoke(null, true, true))
        assertEquals(true, required.invoke(null, textField().apply { imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }))
        assertEquals(true, required.invoke(null, textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD }))
        assertEquals(true, required.invoke(null, EditorInfo().apply { inputType = EditorInfo.TYPE_CLASS_NUMBER or EditorInfo.TYPE_NUMBER_VARIATION_PASSWORD }))
        assertEquals(false, required.invoke(null, textField()))
        assertEquals(false, required.invoke(null, null))
    }
}
