package app.getmirza.keyboard.full

import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Emulator, 3 Dec (alpha73): the phone's night mode was switched off while the keyboard was open, and the keyboard
 * showed an empty panel without keys until the app was stopped. A change of the phone's look makes the keyboard's
 * view again; the view on the screen must still have its keys.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaNightModeKeysTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
    }

    @After
    fun tearDown() = kb.stop()

    /** The phone's look changes as `cmd uimode night yes/no` changes it: the configuration, then the service is told. */
    private fun phoneLook(qualifier: String) {
        RuntimeEnvironment.setQualifiers(qualifier)
        kb.service.onConfigurationChanged(kb.service.resources.configuration)
        kb.settle()
    }

    private fun assertKeysShown(step: String) {
        val keyView = kb.service.inputView as? AnyKeyboardViewBase
        assertNotNull("$step: a key view", keyView)
        assertSame("$step: the key view is the one in the keyboard's window", kb.askContainer, kb.service.inputViewContainer)
        val keys = keyView!!.keyboard
        assertNotNull("$step: the key view has a keyboard (an empty panel otherwise)", keys)
        assertTrue("$step: the keyboard has keys", keys!!.keys.isNotEmpty())
    }

    @Test
    fun `the keys stay after night mode is switched on and off with the keyboard open`() {
        assertKeysShown("before")
        phoneLook("+night")
        assertKeysShown("night yes")
        phoneLook("+notnight")
        assertKeysShown("night no")
        phoneLook("+night")
        assertKeysShown("night yes again")
    }

    @Test
    fun `the keys are there when the keyboard opens again after night mode changed while it was hidden`() {
        kb.im.hideSoftInput(0, null)
        kb.settle()
        phoneLook("+night")
        phoneLook("+notnight")
        kb.im.showSoftInput(android.view.inputmethod.InputMethod.SHOW_EXPLICIT, null)
        kb.closeAndOpen()
        assertKeysShown("opened again")
    }
}
