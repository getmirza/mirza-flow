package app.getmirza.keyboard.full

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethod
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.rx.TestRxSchedulers
import org.junit.Assert.assertTrue
import org.robolectric.Robolectric

/**
 * The real full keyboard on a fake field, for the feature guard (spec rows in keyboard/SPEC_TESTS.md): the real
 * [MirzaFullKeyboardService] and the engine under it, driven by key presses, swipes, suggestion picks and taps on its
 * own views. The same way of driving as [MirzaBackspaceTest]; run it under that test's app and word list
 * (`@Config(application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])`).
 */
class KeyboardHarness {
    /** The real service, with access to the keys and the strip that the engine keeps protected. */
    class Service : MirzaFullKeyboardService() {
        fun keys(): AnyKeyboard = currentKeyboard!!
        override fun shotSource(): ShotSource = KeyboardHarness.shotSource ?: super.shotSource()
        override fun shotIo(): java.util.concurrent.Executor = KeyboardHarness.shotIo ?: super.shotIo()
        /** The read of the text before a word runs on the main looper after the key, as a worker's answer comes back later. */
        override fun beforeWordReader(): java.util.concurrent.Executor = KeyboardHarness.beforeWordReader
            ?: java.util.concurrent.Executor { android.os.Handler(android.os.Looper.getMainLooper()).post(it) }
        /** Key latency test: told the name of each engine callback of a key as it starts. */
        var probe: ((String) -> Unit)? = null
        override fun onPress(primaryCode: Int) { probe?.invoke("onPress"); super.onPress(primaryCode) }
        override fun onRelease(primaryCode: Int) { probe?.invoke("onRelease"); super.onRelease(primaryCode) }
        override fun onKey(primaryCode: Int, key: Keyboard.Key?, multiTapIndex: Int, nearByKeyCodes: IntArray?, fromUI: Boolean) {
            probe?.invoke("onKey")
            super.onKey(primaryCode, key, multiTapIndex, nearByKeyCodes, fromUI)
        }
        override fun onGestureTypingInputStart(x: Int, y: Int, key: AnyKeyboard.AnyKey, eventTime: Long): Boolean {
            probe?.invoke("gestureStart")
            return super.onGestureTypingInputStart(x, y, key, eventTime).also { probe?.invoke("gestureStartDone") }
        }
        /** How long each suggestion update took, in ms (F2 speed guard). */
        val suggestionMs = mutableListOf<Long>()
        /** How many reads of the field each suggestion update made (F2 speed guard: none). */
        val suggestionReads = mutableListOf<Int>()
        var fieldReads: () -> Int = { 0 }
        override fun performUpdateSuggestions() {
            val r = fieldReads()
            val t = System.nanoTime()
            super.performUpdateSuggestions()
            suggestionMs += (System.nanoTime() - t) / 1_000_000
            suggestionReads += fieldReads() - r
        }
        /** One edit of the keyboard's own that is not a key (as a paste, a saved text, a restore write it). */
        fun ownEdit(text: String) { editConnection?.commitText(text, 1) }
        /** The keyboard asks the app to paste: what is written and where, only the app knows. */
        fun appPaste() { editConnection?.performContextMenuAction(android.R.id.paste) }
        /** How often the engine restarted suggestions on the word at the cursor. */
        var restarts = 0
        override fun performRestartWordSuggestion(ic: android.view.inputmethod.InputConnection) {
            restarts++
            super.performRestartWordSuggestion(ic)
        }
        fun privateMode(on: Boolean) = setIncognito(on, true)
        /** The engine believes a word is still being typed (a state seen only as its effect, on a phone). */
        var forcePredicting = false
        override fun isCurrentlyPredicting(): Boolean = forcePredicting || super.isCurrentlyPredicting()
        /** The word being typed (the engine's composer). */
        fun typedNow(): String = currentComposedWord.typedWord.toString()
        /** Every answer the engine got when it asked whether it may learn the word just typed or picked. */
        val learnAsks = mutableListOf<Boolean>()
        override fun mayLearnTypedWord(): Boolean = super.mayLearnTypedWord().also { learnAsks += it }
        fun mayLearnNow(): Boolean = super.mayLearnTypedWord()
        fun isPrivateNow() = suggest.isIncognitoMode
        fun knows(word: String) = suggest.isValidWord(word)
        /** Puts [word] in the personal dictionary, as «افزودن به فرهنگ واژه» does. */
        fun addUserWord(word: String) = addWordToDictionary(word)
        fun keysShown() = inputView?.isShown == true
        fun strip(): List<String> = inputViewContainer?.candidateView?.suggestions.orEmpty().map { it.toString() }
        /** How often the engine or the keyboard asked the system to hide the keyboard (a back press does). */
        fun candidateView(): View? = inputViewContainer?.candidateView
        var hides = 0
        /** The keyboard asked the system to hide itself (requestHideSelf), and where from, for a failing test's message. */
        var hideRequests = 0
        val hideCallers = mutableListOf<String>()
        override fun requestHideSelf(flags: Int) {
            hideRequests++
            hideCallers += Throwable().stackTrace.drop(1).take(4).joinToString(" < ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        }
    }

    lateinit var service: Service

    companion object {
        /** Screenshot tests: a fake image library and its worker, given to the next started service. */
        var shotSource: ShotSource? = null
        var shotIo: java.util.concurrent.Executor? = null
        /** F2 tests: where the next started service reads the text before a word (null: the main looper, after the key). */
        var beforeWordReader: java.util.concurrent.Executor? = null
    }
    lateinit var field: FakeField
    lateinit var im: android.inputmethodservice.AbstractInputMethodService.AbstractInputMethodImpl

    /** Starts a new keyboard service on a new field, as after the keyboard's process starts. */
    fun start(corrections: Map<String, String>? = null) {
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = corrections?.let { table ->
            AnySoftKeyboardSuggestions.SuggestionRewriter { typed, list, highlighted, autoCorrect ->
                MirzaHalfSpace.rewrite(table[typed.toString()], typed, list, highlighted, autoCorrect)
            }
        }
        MirzaClipStore.resetForTests()
        MirzaDigitMemoryStore.resetForTests()
        // The restored-word list is one store per process (review 3): each test starts with its own, as before.
        MirzaRestoredWordsStore.resetForTests()
        MirzaCodeModeStore.resetForTests() // the file on the phone stays: a new process reads it again
        service = Robolectric.buildService(Service::class.java).create().get()
        im = service.onCreateInputMethodInterface()
        im.createSession { session -> session.toggleSoftInput(InputMethod.SHOW_EXPLICIT, 0) }
        im.showSoftInput(InputMethod.SHOW_EXPLICIT, null)
        field = FakeField(service)
        service.fieldReads = { field.reads }
        im.startInput(field, textField())
        TestRxSchedulers.drainAllTasks()
        // As in MirzaBackspaceTest: the last step (a window on a screen) needs a token a test cannot get.
        runCatching { service.showWindow(true) }
        TestRxSchedulers.drainAllTasks()
    }

    /**
     * Puts the keyboard's window on a screen, so its views are shown. A test cannot get the window token the system
     * gives a real keyboard, so the window's views are added to the window manager directly. The engine restarts
     * suggestions on the word at the cursor only while its keys are shown.
     */
    fun putOnScreen() {
        attachWindow()
        assertTrue("keys shown", service.keysShown())
    }

    /** The keyboard's window is on the screen (it draws frames), whatever it shows. */
    fun attachWindow() {
        val decor = service.window.window!!.decorView
        if (decor.parent == null) {
            val wm = service.applicationContext.getSystemService(android.view.WindowManager::class.java)
            wm.addView(decor, android.view.WindowManager.LayoutParams())
        }
        settle()
    }

    fun stop() {
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaClipVariants.digitHook = null
    }

    /** The same field opens again as another kind of field (a phone field, a password field, another app). */
    fun open(info: EditorInfo) {
        im.restartInput(field, info)
        idle()
    }

    /**
     * A long press on the key of [code] and a tap on [choice] in its popup, as the engine sends it: the popup's own key
     * with the chosen character. Fails when the popup does not offer [choice].
     */
    fun longPress(code: Int, choice: Char) {
        val key = service.keys().keys.first { it.primaryCode == code }
        assertTrue("the long press of ${code.toChar()} offers $choice: ${key.popupCharacters}", key.popupCharacters?.contains(choice) == true)
        val popupKey = AnyKeyboard.AnyKey(key.row, PopupDimens)
        service.onPress(choice.code)
        service.onKey(choice.code, popupKey, 0, intArrayOf(choice.code), true)
        service.onRelease(choice.code)
        idle()
    }

    /** The labels of the Persian number row, left to right. */
    fun numberRow(): String = service.keys().keys.filter { it.primaryCode in 0x6F0..0x6F9 }.sortedBy { it.x }.joinToString("") { it.label.toString() }

    private object PopupDimens : com.anysoftkeyboard.keyboards.KeyboardDimens {
        override fun getKeyboardMaxWidth() = 1080
        override fun getKeyHorizontalGap() = 0f
        override fun getRowVerticalGap() = 0f
        override fun getNormalKeyHeight() = 100
        override fun getSmallKeyHeight() = 80
        override fun getLargeKeyHeight() = 120
        override fun getPaddingBottom() = 0f
    }

    fun textField() = EditorInfo().apply {
        packageName = "com.example.notes"
        inputType = EditorInfo.TYPE_CLASS_TEXT
    }

    /** The field opens again (the person taps it after the keyboard closed). */
    fun reopen() {
        im.restartInput(field, textField())
        idle()
    }

    /** The keyboard closes and opens again in the same field (the framework's calls; a test has no window). */
    fun closeAndOpen() {
        service.onFinishInputView(true)
        service.onStartInputView(textField(), false)
        settle()
    }

    fun idle(ms: Long = 200) = TestRxSchedulers.foregroundAdvanceBy(ms)

    /** After a settings change: the engine's settings listeners and their background work run. */
    fun settle() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        TestRxSchedulers.drainAllTasks()
        idle()
    }

    fun press(code: Int, waitForApp: Boolean = true) {
        val key = service.keys().keys.firstOrNull { it.primaryCode == code }
        service.onPress(code)
        service.onKey(code, key, 0, intArrayOf(code), true)
        service.onRelease(code)
        if (waitForApp) idle()
    }

    fun type(text: String) = text.forEach { press(it.code) }
    fun space() = press(KeyCodes.SPACE)
    fun backspace() = press(KeyCodes.DELETE)

    fun pick(word: String) {
        service.pickSuggestionManually(0, word)
        idle()
    }

    /** A swipe through the keys of [word], as MirzaBackspaceTest does it. True: the engine wrote a word. */
    fun swipe(word: String, mustWrite: Boolean = true): Boolean {
        val keyboard = service.keys()
        fun key(c: Char): Keyboard.Key = keyboard.keys.first { it.primaryCode == c.code }
        var from = key(word[0])
        service.onPress(from.primaryCode)
        assertTrue("swipe start", service.onGestureTypingInputStart(Keyboard.Key.getCenterX(from), Keyboard.Key.getCenterY(from), from as AnyKeyboard.AnyKey, SystemClock.uptimeMillis()))
        for (c in word.drop(1)) {
            val to = key(c)
            for (i in 1..6) {
                idle(16)
                val x = Keyboard.Key.getCenterX(from) + (Keyboard.Key.getCenterX(to) - Keyboard.Key.getCenterX(from)) * i / 6
                val y = Keyboard.Key.getCenterY(from) + (Keyboard.Key.getCenterY(to) - Keyboard.Key.getCenterY(from)) * i / 6
                service.onGestureTypingInput(x, y, SystemClock.uptimeMillis())
            }
            from = to
        }
        idle(16)
        val accepted = service.onGestureTypingInputDone()
        if (mustWrite) assertTrue("swipe accepted", accepted)
        service.onRelease(from.primaryCode)
        idle()
        return accepted
    }

    /** Gives the swipe decoder of the current keys the test word list. */
    fun swipeReady(list: List<String> = ShadowTestWordList.WORDS) {
        val f = com.anysoftkeyboard.ime.AnySoftKeyboardWithGestureTyping::class.java.getDeclaredField("mCurrentGestureDetector")
        val detector = f.apply { isAccessible = true }.get(service) as com.anysoftkeyboard.gesturetyping.GestureTypingDetector
        val words = list.map { it.toCharArray() }.toTypedArray()
        detector.setWords(listOf(words), listOf(IntArray(words.size) { 150 }))
        TestRxSchedulers.drainAllTasks()
        idle()
    }

    fun waitFor(what: String, timeoutMs: Long = 10_000, check: () -> Boolean) {
        val until = System.currentTimeMillis() + timeoutMs
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < until)
            idle(10)
            Thread.sleep(10)
        }
    }

    // ---- The service's own views ----

    @Suppress("UNCHECKED_CAST")
    private fun <T> own(name: String): T =
        MirzaFullKeyboardService::class.java.getDeclaredField(name).apply { isAccessible = true }.get(service) as T

    val topBar: MirzaTopBar get() = own("topBar")
    val voiceView: View get() = own("voiceView")
    val keysView: View get() = own("askShell")
    val emojiPanel: MirzaEmojiPanel get() = own("emojiPanel")
    val clipPanel: MirzaClipboardPanel get() = own("clipPanel")
    val rewritePanel: MirzaRewritePanel get() = own("rewritePanel")
    val clipSearch: MirzaClipSearchBar get() = own("clipSearch")
    val editPanel: MirzaEditPanel get() = own("editPanel")
    /** The keys' container (the candidate strip is its top part), laid out by a test when it needs a size. */
    val askContainer: View get() = own("askContainerView")

    /** Presses the phone's back key as the system sends it: down, then up. Returns what the keyboard did with the down. */
    fun back(): Boolean {
        val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_BACK)
        val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_BACK)
        val consumed = service.onKeyDown(android.view.KeyEvent.KEYCODE_BACK, down)
        service.onKeyUp(android.view.KeyEvent.KEYCODE_BACK, up)
        idle()
        return consumed
    }

    /**
     * The Back gesture (a swipe from the screen's edge) as Android 14 and later deliver it to a keyboard: not as a key,
     * but to the callback the keyboard has registered on its window.
     */
    fun backGesture() {
        val helper = com.anysoftkeyboard.ime.AnySoftKeyboardBase::class.java.getDeclaredField("mDismissAnimationHelper")
            .apply { isAccessible = true }.get(service) as? com.anysoftkeyboard.ime.MainKeyboardBackAnimationHelper
            ?: error("the keyboard has no Back gesture callback on its window")
        (helper.callback as android.window.OnBackInvokedCallback).onBackInvoked()
        idle()
    }

    fun views(v: View): List<View> =
        listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    /** [v] and every parent up to [root] are visible (the views are not on a screen, so View.isShown cannot tell). */
    fun shown(v: View, root: View): Boolean {
        var at: View? = v
        while (at != null) {
            if (at.visibility != View.VISIBLE) return false
            if (at === root) return true
            at = at.parent as? View
        }
        return false
    }

    /** The visible, clickable views under [root] with a name for the screen reader or a label. */
    fun buttons(root: View): List<View> = views(root).filter { it.isClickable && shown(it, root) && it !== root }

    fun name(v: View): String = v.contentDescription?.toString() ?: (v as? android.widget.TextView)?.text?.toString().orEmpty()

    fun tap(root: View, name: String) {
        val target = buttons(root).firstOrNull { name(it) == name } ?: error("no visible button «$name» in ${buttons(root).map(::name)}")
        target.performClick()
        idle()
    }
}
