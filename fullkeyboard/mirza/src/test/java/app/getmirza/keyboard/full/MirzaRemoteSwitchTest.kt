package app.getmirza.keyboard.full

import android.os.SystemClock
import app.getmirza.qalam.RemoteFlags
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.R
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The server's switches in the running keyboard (keyboard/REMOTE_CONFIG.md): off, the feature is not started. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi", shadows = [ShadowTestWordList::class])
class MirzaRemoteSwitchTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        SharedPrefsHelper.setPrefsValue(R.string.settings_key_gesture_typing, true)
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        RemoteFlags.values = emptyMap()
    }

    private fun swipeStarts(): Boolean {
        val key = kb.service.keys().keys.first { it.primaryCode == 'س'.code }
        return kb.service.onGestureTypingInputStart(Keyboard.Key.getCenterX(key), Keyboard.Key.getCenterY(key), key as AnyKeyboard.AnyKey, SystemClock.uptimeMillis())
    }

    @Test
    fun `with the swipe switch off a touch on a letter starts no swipe, and on again it does`() {
        assertTrue("the person's swipe setting is on", swipeStarts())
        RemoteFlags.values = mapOf(RemoteFlags.SWIPE.key to false)
        assertFalse(swipeStarts())
        RemoteFlags.values = emptyMap()
        assertTrue(swipeStarts())
    }

    private fun off(key: String, block: () -> Unit) {
        RemoteFlags.values = mapOf(key to false)
        try { block() } finally { RemoteFlags.values = emptyMap() }
    }

    @Test
    fun `an offer or a warning the server switched off is not shown`() {
        val day = 24L * 60 * 60 * 1000
        val asked = MirzaEnglishOffer.Asked()
        assertTrue(MirzaEnglishOffer.allowed(100 * day, asked))
        off("english_offer") { assertFalse(MirzaEnglishOffer.allowed(100 * day, asked)) }
        assertTrue(MirzaModelsReminder.due(100 * day, false, false, false, 0))
        off("model_offer") { assertFalse(MirzaModelsReminder.due(100 * day, false, false, false, 0)) }
        val rating = MirzaRatingPolicy.Input("bazaar", 100 * day, day, 9, 9, 9, 999, 100 * day, 0, false, 1, 80 * day, 0, 0L, false, true)
        assertTrue(MirzaRatingPolicy.shouldShow(rating))
        off("rating_prompt") { assertFalse(MirzaRatingPolicy.shouldShow(rating)) }
        RemoteFlags.values = mapOf("rating_later_days" to 30)
        assertFalse("20 days after «بعداً»", MirzaRatingPolicy.shouldShow(rating))
        assertTrue(MirzaTouchBias.allows(FieldKind.TEXT, true))
        off("touch_model") { assertFalse(MirzaTouchBias.allows(FieldKind.TEXT, true)) }
    }
}
