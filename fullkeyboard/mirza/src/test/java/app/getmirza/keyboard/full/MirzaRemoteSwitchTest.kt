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
}
