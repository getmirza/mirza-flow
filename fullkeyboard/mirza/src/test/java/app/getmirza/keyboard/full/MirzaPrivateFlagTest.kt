package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.MirzaUpdates
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.mirza.MirzaSpeed
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** KS-5: the keyboard's private flag, and the speed meter's pause, end with the field. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaPrivateFlagTest {
    private val kb = KeyboardHarness()

    @After
    fun tearDown() {
        MirzaUpdates.keyboardPrivate = false
        kb.stop()
    }

    @Test
    fun `KS-5 leaving a private field clears the private flag and the speed meter pause`() {
        kb.start()
        kb.service.privateMode(true)
        assertTrue(MirzaUpdates.keyboardPrivate)
        assertTrue(MirzaSpeed.sPaused)
        kb.service.onFinishInputView(true)
        assertFalse("usage events resume after the field closes", MirzaUpdates.keyboardPrivate)
        assertFalse("the speed meter measures again", MirzaSpeed.sPaused)
    }
}
