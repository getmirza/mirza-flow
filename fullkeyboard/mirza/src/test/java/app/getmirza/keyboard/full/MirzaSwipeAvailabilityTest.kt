package app.getmirza.keyboard.full

import android.content.Intent
import android.os.PowerManager
import android.os.SystemClock
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Owner, 2 Dec: swipe stopped working, with no word on why. Two causes. The engine turned swipe off in Android's
 * battery saver and on a low battery (S1): now only the person's swipe setting decides. And where swipe cannot run (a
 * field with suggestions off, such as a password, or the swipe words still loading) a drag over the letters wrote one
 * letter and said nothing (S2): now one short line says why, once per field, and one event says it happened (S3).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSwipeAvailabilityTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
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
        sendBattery(low = false)
        powerSave(false)
    }

    private fun sendBattery(low: Boolean) {
        context.sendBroadcast(Intent(if (low) Intent.ACTION_BATTERY_LOW else Intent.ACTION_BATTERY_OKAY))
        TestRxSchedulers.drainAllTasks()
    }

    private fun charger(on: Boolean) {
        context.sendBroadcast(Intent(if (on) Intent.ACTION_POWER_CONNECTED else Intent.ACTION_POWER_DISCONNECTED))
        TestRxSchedulers.drainAllTasks()
    }

    private fun powerSave(on: Boolean) {
        shadowOf(context.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(on)
        context.sendBroadcast(Intent(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        TestRxSchedulers.drainAllTasks()
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> if (v.isShown || v.visibility == View.VISIBLE) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> if (v.visibility == View.VISIBLE) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()
        else -> emptyList()
    }

    private fun barTexts() = texts(kb.topBar.view)

    private fun swipeEvents() = events.filter { it.startsWith(MirzaSwipeNotice.EVENT) }

    /** A drag over the letter keys of [word] when swipe cannot run: start, moves, end, as the key view sends them. */
    private fun drag(word: String) {
        val keyboard = kb.service.keys()
        fun key(c: Char): Keyboard.Key = keyboard.keys.first { it.primaryCode == c.code }
        var from = key(word[0])
        kb.service.onGestureTypingInputStart(Keyboard.Key.getCenterX(from), Keyboard.Key.getCenterY(from), from as AnyKeyboard.AnyKey, SystemClock.uptimeMillis())
        for (c in word.drop(1)) {
            val to = key(c)
            for (i in 1..6) {
                kb.idle(16)
                val x = Keyboard.Key.getCenterX(from) + (Keyboard.Key.getCenterX(to) - Keyboard.Key.getCenterX(from)) * i / 6
                val y = Keyboard.Key.getCenterY(from) + (Keyboard.Key.getCenterY(to) - Keyboard.Key.getCenterY(from)) * i / 6
                kb.service.onGestureTypingInput(x, y, SystemClock.uptimeMillis())
            }
            from = to
        }
        kb.idle(16)
        kb.service.onGestureTypingInputDone()
        kb.idle()
    }

    // ---- S1: swipe does not depend on the battery ----

    @Test
    fun `S1 swipe still writes a word on a low battery with the charger off`() {
        charger(false)
        sendBattery(low = true)
        kb.reopen()
        kb.swipeReady()
        kb.swipe("سلام")
        assertEquals("سلام", kb.field.value)
    }

    @Test
    fun `S1 swipe still writes a word in android's battery saver`() {
        powerSave(true)
        kb.reopen()
        kb.swipeReady()
        kb.swipe("سلام")
        assertEquals("سلام", kb.field.value)
    }

    // Review of alpha54, finding 5: in battery saver and on a low battery the strip still offers real words from the
    // word list, the same as without them.
    @Test
    fun `S1 the strip offers the same real words in battery saver and on a low battery`() {
        kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.putOnScreen()
        fun wordsFor(typed: String): List<String> {
            kb.reopen()
            kb.type(typed)
            kb.settle()
            return kb.service.strip()
        }
        val normal = wordsFor("سل")
        assertTrue(normal.toString(), normal.contains("سلام"))
        powerSave(true)
        assertEquals(normal, wordsFor("سل"))
        powerSave(false)
        charger(false)
        sendBattery(low = true)
        assertEquals(normal, wordsFor("سل"))
    }

    @Test
    fun `S1 the person's own swipe setting still turns it off`() {
        SharedPrefsHelper.setPrefsValue(R.string.settings_key_gesture_typing, false)
        TestRxSchedulers.drainAllTasks()
        kb.reopen()
        val key = kb.service.keys().keys.first { it.primaryCode == 'س'.code } as AnyKeyboard.AnyKey
        assertFalse(kb.service.onGestureTypingInputStart(Keyboard.Key.getCenterX(key), Keyboard.Key.getCenterY(key), key, SystemClock.uptimeMillis()))
    }

    // ---- S2, S3: where swipe cannot run, one line says why, once per field, and one event ----

    @Test
    fun `S2 a drag in a password field says why swipe does not work, once in the field, and sends no event there`() {
        kb.open(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
        drag("سلام")
        assertTrue(barTexts().toString(), barTexts().contains(MirzaSwipeNotice.text(MirzaSwipeNotice.Reason.FIELD_NO_PREDICTIONS)))
        // Review of alpha54, finding 3: no usage event in a sensitive field (the clipboard's rule).
        assertEquals(swipeEvents().toString(), 0, swipeEvents().size)
        // About three seconds later the line goes.
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(3_500))
        assertFalse(barTexts().contains(MirzaSwipeNotice.text(MirzaSwipeNotice.Reason.FIELD_NO_PREDICTIONS)))
        // Once per field: a second drag in the same field says nothing more.
        drag("سلام")
        assertFalse(barTexts().contains(MirzaSwipeNotice.text(MirzaSwipeNotice.Reason.FIELD_NO_PREDICTIONS)))
        // Another field, not sensitive, that asks for no suggestions (URL with NO_SUGGESTIONS): said again, and one event with its kind.
        kb.open(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS })
        drag("سلام")
        assertTrue(barTexts().contains(MirzaSwipeNotice.text(MirzaSwipeNotice.Reason.FIELD_NO_PREDICTIONS)))
        assertEquals(swipeEvents().toString(), 1, swipeEvents().size)
        assertTrue(swipeEvents().single(), "reason=field_no_predictions" in swipeEvents().single())
        assertTrue(swipeEvents().single(), "field=url" in swipeEvents().single())
        assertFalse("no text of the field is in the event", swipeEvents().any { "سلام" in it })
    }

    @Test
    fun `web and chat text fields with NO_SUGGESTIONS keep suggestions and swipe on like Gboard and Samsung`() {
        kb.open(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_EDIT_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        })
        assertTrue("predictions stay on in web text box", kb.service.isPredictionOnForTests())
        drag("سلام")
        assertFalse(barTexts().contains(MirzaSwipeNotice.text(MirzaSwipeNotice.Reason.FIELD_NO_PREDICTIONS)))

        kb.open(EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        })
        assertTrue("predictions stay on in ordinary text box with NO_SUGGESTIONS", kb.service.isPredictionOnForTests())

        // Negative boundaries: password, filter, email, and terminal (TYPE_NULL) still keep predictions off.
        for (inputType in listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_FILTER or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            InputType.TYPE_NULL,
        )) {
            kb.open(EditorInfo().apply { this.inputType = inputType })
            assertFalse("predictions stay off for inputType=0x${inputType.toString(16)}", kb.service.isPredictionOnForTests())
        }
    }

    @Test
    fun `S3 no swipe event in a one-time-code field or in private mode`() {
        kb.open(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; hintText = "کد تأیید" })
        drag("سلام")
        kb.open(kb.textField())
        kb.service.privateMode(true)
        drag("سلام")
        assertEquals(swipeEvents().toString(), 0, swipeEvents().size)
    }

    @Test
    fun `S2 a drag while the swipe words still load says so`() {
        // No word list given to the decoder yet (swipeReady not called): it is not ready.
        drag("سلام")
        assertTrue(barTexts().toString(), barTexts().contains(MirzaSwipeNotice.text(MirzaSwipeNotice.Reason.DETECTOR_NOT_READY)))
        assertTrue(swipeEvents().toString(), swipeEvents().single().contains("reason=detector_not_ready"))
    }

    @Test
    fun `S2 a tap is not a drag, and a ready swipe says nothing`() {
        kb.open(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
        kb.press('س'.code)
        assertTrue(swipeEvents().isEmpty())
        kb.open(kb.textField())
        kb.swipeReady()
        kb.swipe("سلام")
        assertTrue(swipeEvents().isEmpty())
        MirzaSwipeNotice.Reason.entries.forEach { assertFalse(barTexts().contains(MirzaSwipeNotice.text(it))) }
    }

    @Test
    fun `S2 nothing is said on the numbers and symbols page`() {
        kb.open(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
        assertEquals(null, MirzaSwipeNotice.reason(swipeOn = true, alphabet = false, predictionOn = false, layoutSupports = true, detectorReady = false))
    }

    @Test
    fun `S2 the reasons, plain`() {
        val r = { swipeOn: Boolean, alphabet: Boolean, predictionOn: Boolean, layoutSupports: Boolean, detectorReady: Boolean ->
            MirzaSwipeNotice.reason(swipeOn, alphabet, predictionOn, layoutSupports, detectorReady)
        }
        assertEquals(MirzaSwipeNotice.Reason.FIELD_NO_PREDICTIONS, r(true, true, false, true, true))
        assertEquals(MirzaSwipeNotice.Reason.CODE_MODE, MirzaSwipeNotice.reason(true, true, false, true, true, codeMode = true))
        assertEquals(MirzaSwipeNotice.Reason.LAYOUT, r(true, true, true, false, false))
        assertEquals(MirzaSwipeNotice.Reason.DETECTOR_NOT_READY, r(true, true, true, true, false))
        assertEquals(null, r(true, true, true, true, true))
        assertEquals("the person turned swipe off", null, r(false, true, false, true, false))
    }

    @Test
    fun `S2 the lines follow the persian writing rules`() {
        for (reason in MirzaSwipeNotice.Reason.entries) {
            val t = MirzaSwipeNotice.text(reason)
            assertFalse(t, t.contains('ۀ') || t.contains("هٔ"))
            assertTrue(t, t.length <= 60)
        }
    }

    @Test
    fun `fast horizontal flick across letters never switches language or symbols while backspace swipe still deletes word`() {
        kb.attachWindow()
        val view = kb.service.inputView as View
        fun lang() = kb.service.keys().defaultDictionaryLocale.orEmpty().substringBefore('_').substringBefore('-')
        fun fastFlick(startX: Float, endX: Float, y: Float) {
            val down = SystemClock.uptimeMillis()
            val e0 = MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, startX, y, 0)
            view.dispatchTouchEvent(e0); e0.recycle()
            for (i in 1..4) {
                val t = down + i * 5L
                val x = startX + (endX - startX) * i / 4f
                val em = MotionEvent.obtain(down, t, MotionEvent.ACTION_MOVE, x, y, 0)
                view.dispatchTouchEvent(em); em.recycle()
            }
            val eu = MotionEvent.obtain(down, down + 25L, MotionEvent.ACTION_UP, endX, y, 0)
            view.dispatchTouchEvent(eu); eu.recycle()
            kb.idle(50)
        }

        val leftKey = kb.service.keys().keys.first { it.primaryCode == 'ش'.code }
        val rightKey = kb.service.keys().keys.first { it.primaryCode == 'ک'.code }
        val rowY = Keyboard.Key.getCenterY(leftKey).toFloat()

        assertEquals("fa", lang())
        // Fast flick left -> right across letter row (< 40ms): previously triggered legacy onSwipeRight -> switched language!
        fastFlick(Keyboard.Key.getCenterX(leftKey).toFloat(), Keyboard.Key.getCenterX(rightKey).toFloat(), rowY)
        assertEquals("fast flick right on letters must keep Persian", "fa", lang())
        assertTrue("fast flick right on letters must keep alphabet mode", kb.service.keys().keys.any { it.primaryCode == 'ش'.code })

        // Fast flick right -> left across letter row (< 40ms): previously triggered legacy onSwipeLeft -> switched to symbols!
        fastFlick(Keyboard.Key.getCenterX(rightKey).toFloat(), Keyboard.Key.getCenterX(leftKey).toFloat(), rowY)
        assertEquals("fast flick left on letters must keep Persian", "fa", lang())
        assertTrue("fast flick left on letters must keep alphabet mode", kb.service.keys().keys.any { it.primaryCode == 'ش'.code })

        // Backspace swipe-left still deletes the previous word.
        val prefix = kb.field.value
        kb.type(" سلام دنیا")
        val del = kb.service.keys().keys.first { it.primaryCode == KeyCodes.DELETE }
        val delX = Keyboard.Key.getCenterX(del).toFloat()
        val delY = Keyboard.Key.getCenterY(del).toFloat()
        fastFlick(delX, delX - 240f, delY)
        assertEquals("backspace swipe-left must still delete last word", "$prefix سلام ", kb.field.value)
    }

    @Test
    fun `legacy cancel-suggestions action never shows and onWindowHidden never disables suggestions or swipe mid-chat`() {
        kb.attachWindow()
        kb.open(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE })
        assertTrue("suggestions on at open", kb.service.isPredictionOnForTests())

        // Showing suggestions must never attach or show ASK's cancel-suggestions icon over Mirza's top bar.
        kb.type("سل")
        val cancelField = com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions::class.java.getDeclaredField("mCancelSuggestionsAction")
        val cancelAction = cancelField.apply { isAccessible = true }.get(kb.service)
        val rootField = cancelAction.javaClass.getDeclaredField("mRootView").apply { isAccessible = true }
        assertEquals("cancel-suggestions strip action is never inflated/attached", null, rootField.get(cancelAction))

        // Invoking mCancelPrediction directly must also be a no-op.
        val cancelRunField = cancelAction.javaClass.getDeclaredField("mCancelPrediction").apply { isAccessible = true }
        (cancelRunField.get(cancelAction) as Runnable).run()
        assertTrue("cancel-suggestions callback cannot turn predictions off", kb.service.isPredictionOnForTests())

        // Hiding the window (e.g. app popup or transient focus change in messaging app) must not leave mPredictionOn=false.
        kb.service.onWindowHidden()
        assertTrue("predictions stay on after onWindowHidden", kb.service.isPredictionOnForTests())
        kb.swipeReady()
        kb.swipe("سلام")
        assertTrue("swipe still writes after onWindowHidden: «${kb.field.value}»", "سلام" in kb.field.value)

        // Diagnostics props keep existing keys and include non-PII inputType flags when given.
        val props = MirzaSwipeNotice.props(
            MirzaSwipeNotice.Reason.FIELD_NO_PREDICTIONS,
            FieldKind.TEXT,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            showSuggestions = true,
        )
        assertEquals("field_no_predictions", props["reason"])
        assertEquals("text", props["field"])
        assertEquals(InputType.TYPE_CLASS_TEXT, props["input_class"])
        assertEquals(InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE, props["input_variation"])
        assertEquals(true, props["no_suggestions_flag"])
        assertEquals(true, props["show_suggestions"])
    }
}
