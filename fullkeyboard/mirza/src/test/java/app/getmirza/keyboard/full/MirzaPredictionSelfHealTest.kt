package app.getmirza.keyboard.full

import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import app.getmirza.qalam.Monitoring
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 10 Dec 2026 (report A on 1.0.41): suggestions and swipe stop in the middle of typing in a web chat editor. The
 * event of 9 Dec 18:02 showed a plain text field (class 1, variation 0, no flag, suggestions on) with predictions off and
 * code mode off. Hypothesis 1: Android finished the input view (predictions off until the next start of the view) and
 * then restarted the input in the same field without starting the view again, while the keys stayed on the screen.
 * A key or a swipe in such a field turns predictions on again (self-heal); a password, a field whose app asked for no
 * suggestions, a sensitive field and code mode never get them. The swipe event and the self-heal event carry the order
 * of the last start and finish calls (no text), so the next stop tells which call came last.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaPredictionSelfHealTest {
    private val kb = KeyboardHarness()
    private val events = mutableListOf<String>()

    @Before
    fun setUp() {
        SharedPrefsHelper.setPrefsValue(R.string.settings_key_gesture_typing, true)
        Monitoring.errors = object : Monitoring.ErrorSink {
            override fun setUser(id: String?) {}
            override fun setTag(key: String, value: String) {}
            override fun breadcrumb(category: String, message: String) { if (category == "action") events += message }
        }
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        Monitoring.errors = null
        MirzaCodeModeStore.resetForTests()
    }

    private fun chat() = EditorInfo().apply {
        packageName = "com.android.chrome"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> if (v.isShown || v.visibility == View.VISIBLE) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> if (v.visibility == View.VISIBLE) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
        else -> emptyList()
    }

    private fun noticeShown() = texts(kb.topBar.view).contains(MirzaSwipeNotice.text(MirzaSwipeNotice.Reason.FIELD_NO_PREDICTIONS))

    /** A drag over the letter keys of [word], as the key view sends it (MirzaSwipeAvailabilityTest). */
    private fun drag(word: String) {
        val keyboard = kb.service.keys()
        fun key(c: Char): com.anysoftkeyboard.keyboards.Keyboard.Key = keyboard.keys.first { it.primaryCode == c.code }
        var from = key(word[0])
        kb.service.onGestureTypingInputStart(
            com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterX(from), com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterY(from),
            from as com.anysoftkeyboard.keyboards.AnyKeyboard.AnyKey, android.os.SystemClock.uptimeMillis(),
        )
        for (c in word.drop(1)) {
            val to = key(c)
            for (i in 1..6) {
                kb.idle(16)
                val x = com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterX(from) + (com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterX(to) - com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterX(from)) * i / 6
                val y = com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterY(from) + (com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterY(to) - com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterY(from)) * i / 6
                kb.service.onGestureTypingInput(x, y, android.os.SystemClock.uptimeMillis())
            }
            from = to
        }
        kb.idle(16)
        kb.service.onGestureTypingInputDone()
        kb.idle()
    }

    /** Hypothesis 1: the input view finishes, then the input restarts in the same field and the view is not started again. */
    private fun finishViewThenRestartWithoutView(info: EditorInfo) {
        kb.service.onFinishInputView(true)
        kb.service.onFinishInput()
        kb.service.onStartInput(info, true)
        kb.idle()
    }

    @Test
    fun `hypothesis 1 leaves predictions off in a plain field, and a swipe turns them on again and writes the word`() {
        kb.open(chat())
        assertTrue("predictions on at the start of the field", kb.service.isPredictionOnForTests())
        finishViewThenRestartWithoutView(chat())
        assertFalse("the stale state of report A is reproduced", kb.service.isPredictionOnForTests())

        kb.swipeReady()
        kb.swipe("سلام")
        assertTrue("predictions on again after the swipe", kb.service.isPredictionOnForTests())
        assertTrue("the swipe wrote the word: «${kb.field.value}»", "سلام" in kb.field.value)
        assertFalse("no «swipe does not work here» line", noticeShown())
        assertEquals(events.toString(), 0, events.count { it.startsWith(MirzaSwipeNotice.EVENT) })
        val healed = events.filter { it.startsWith(MirzaPredictionHeal.EVENT) }
        assertEquals(events.toString(), 1, healed.size)
        // The order of the last calls, oldest first: start view, finish view (finishing input), finish input, restart input.
        assertTrue(healed.single(), Regex("lifecycle=\\S*V[01]>F1>f>S1(\\s|$)").containsMatchIn(healed.single()))
        assertTrue(healed.single(), "trigger=swipe" in healed.single())
        assertTrue(healed.single(), Regex("since_start_ms=\\d+").containsMatchIn(healed.single()))
        assertFalse("no text of the field in the event", healed.single().contains("سلام"))
    }

    @Test
    fun `hypothesis 1, then a tapped key turns predictions on again and the strip offers words`() {
        kb.open(chat())
        finishViewThenRestartWithoutView(chat())
        assertFalse(kb.service.isPredictionOnForTests())
        kb.type("سل")
        assertTrue("predictions on again after a key", kb.service.isPredictionOnForTests())
        assertTrue("the strip offers words: ${kb.service.strip()}", kb.service.strip().isNotEmpty())
        assertTrue(events.single { it.startsWith(MirzaPredictionHeal.EVENT) }.contains("trigger=key"))
    }

    @Test
    fun `a password, a no-suggestion field, a one-time code and code mode never get predictions back`() {
        val never = listOf(
            "password" to EditorInfo().apply { packageName = "com.android.chrome"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD },
            "web password" to EditorInfo().apply { packageName = "com.android.chrome"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD },
            "address with no suggestions" to EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS },
            "filter" to EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS },
            "one-time code" to EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; hintText = "کد تأیید" },
            "no type (a terminal)" to EditorInfo().apply { inputType = InputType.TYPE_NULL },
        )
        for ((name, info) in never) {
            kb.open(info)
            assertFalse("$name: off at the start", kb.service.isPredictionOnForTests())
            finishViewThenRestartWithoutView(info)
            kb.type("سل")
            kb.idle()
            assertFalse("$name: still off after a key", kb.service.isPredictionOnForTests())
        }
        // Code mode on in a plain field: a key does not turn suggestions on.
        MirzaCodeModeStore.get(kb.service).set("com.android.chrome", true)
        kb.open(chat())
        finishViewThenRestartWithoutView(chat())
        kb.type("سل")
        assertFalse("code mode: still off", kb.service.isPredictionOnForTests())
        MirzaCodeModeStore.resetForTests()
        assertEquals(events.toString(), 0, events.count { it.startsWith(MirzaPredictionHeal.EVENT) })
    }

    private fun healEvents() = events.count { it.startsWith(MirzaPredictionHeal.EVENT) }

    @Test
    fun `an incognito field gets predictions back but sends no event`() {
        val incognito = chat().apply { imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        kb.open(incognito)
        val atStart = kb.service.isPredictionOnForTests()
        finishViewThenRestartWithoutView(incognito)
        kb.type("سل")
        assertEquals("as at the start of the field", atStart, kb.service.isPredictionOnForTests())
        assertEquals(events.toString(), 0, healEvents())
    }

    @Test
    fun `an e-mail field never gets predictions back`() {
        val email = EditorInfo().apply { packageName = "com.android.chrome"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        kb.open(email)
        finishViewThenRestartWithoutView(email)
        kb.type("ab")
        assertFalse(kb.service.isPredictionOnForTests())
        assertEquals(events.toString(), 0, healEvents())
    }

    @Test
    fun `suggestions turned off in the settings stay off`() {
        SharedPrefsHelper.setPrefsValue(R.string.settings_key_show_suggestions, false)
        kb.idle()
        kb.open(chat())
        finishViewThenRestartWithoutView(chat())
        kb.type("سل")
        assertFalse(kb.service.isPredictionOnForTests())
        assertEquals(events.toString(), 0, healEvents())
    }

    @Test
    fun `a restart into another field waits for that field's own start`() {
        kb.open(chat().apply { fieldId = 1 })
        kb.service.onFinishInputView(true)
        kb.service.onFinishInput()
        kb.service.onStartInput(chat().apply { fieldId = 2 }, false)
        kb.idle()
        kb.type("سل")
        assertFalse("another field: no self-heal", kb.service.isPredictionOnForTests())
        assertEquals(events.toString(), 0, healEvents())
    }

    // Re-review of a357e345, finding 3: Android may give a new field the id of the last one. The field's own kind decides.
    @Test
    fun `a restart into a password field with the same field id never turns predictions on`() {
        kb.open(chat())
        val password = EditorInfo().apply { packageName = "com.android.chrome"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD }
        finishViewThenRestartWithoutView(password)
        kb.type("ab")
        assertFalse(kb.service.isPredictionOnForTests())
        assertEquals(events.toString(), 0, healEvents())
    }

    @Test
    fun `a restart into an e-mail field with the same field id never turns predictions on`() {
        kb.open(chat())
        val email = EditorInfo().apply { packageName = "com.android.chrome"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        finishViewThenRestartWithoutView(email)
        kb.type("ab")
        assertFalse(kb.service.isPredictionOnForTests())
        assertEquals(events.toString(), 0, healEvents())
    }

    @Test
    fun `hardware keys with the keyboard hidden do not turn predictions on`() {
        kb.open(chat())
        finishViewThenRestartWithoutView(chat())
        kb.service.hideWindow()
        kb.idle()
        assertFalse("the keys are hidden", kb.service.isInputViewShown())
        kb.type("سل")
        assertFalse(kb.service.isPredictionOnForTests())
        assertEquals(events.toString(), 0, healEvents())
    }

    @Test
    fun `one event per input session, however often the state goes stale in it`() {
        kb.open(chat())
        finishViewThenRestartWithoutView(chat())
        kb.type("سل")
        assertTrue(kb.service.isPredictionOnForTests())
        // The same session goes stale again (the input finishes and restarts; the view does not).
        kb.service.onFinishInput()
        kb.service.onStartInput(chat(), true)
        kb.idle()
        assertFalse(kb.service.isPredictionOnForTests())
        kb.type("ام")
        assertTrue("healed again", kb.service.isPredictionOnForTests())
        assertEquals(events.toString(), 1, healEvents())
    }

    @Test
    fun `the swipe-unavailable event carries the order of the last start and finish calls and the time since the start`() {
        val url = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS }
        kb.open(url)
        drag("سلام")
        drag("سلام")
        val sent = events.filter { it.startsWith(MirzaSwipeNotice.EVENT) }
        assertEquals(events.toString(), 1, sent.size)
        assertTrue(sent.single(), Regex("lifecycle=[SVfF01>]*S1>V1").containsMatchIn(sent.single()))
        assertTrue(sent.single(), Regex("since_start_ms=\\d+").containsMatchIn(sent.single()))
        assertTrue(sent.single(), Regex("since_start_view_ms=\\d+").containsMatchIn(sent.single()))
    }

    @Test
    fun `the trail keeps the last eight calls, oldest first, and says how long ago each start was`() {
        val trail = MirzaInputLifecycle()
        assertEquals("", trail.order())
        assertEquals(null, trail.sinceStartInput(1_000))
        trail.startInput(restarting = false, now = 100)
        trail.startInputView(restarting = false, now = 110)
        trail.finishInputView(finishingInput = true, now = 500)
        trail.finishInput(now = 501)
        trail.startInput(restarting = true, now = 700)
        assertEquals("S0>V0>F1>f>S1", trail.order())
        assertEquals(300L, trail.sinceStartInput(1_000))
        assertEquals(890L, trail.sinceStartInputView(1_000))
        repeat(10) { trail.finishInput(now = 800L + it) }
        assertEquals("the last eight only", 8, trail.order().split('>').size)
    }
}
