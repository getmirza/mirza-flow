package app.getmirza.keyboard.full

import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertEquals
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

    // Review of alpha73: a light phone with dark keys was seen once after a night-mode change. Android makes the view
    // again on that change and starts it; the view and the keys' theme must then both be for the look of now.
    private fun remadeByAndroid() {
        kb.service.setInputView(kb.service.onCreateInputView())
        kb.service.onStartInputView(kb.textField(), true)
        kb.settle()
    }

    private fun themeNow() = com.menny.android.anysoftkeyboard.AnyApplication.getKeyboardThemeFactory(kb.service).getEnabledAddOn().id

    @Test
    fun `after a night-mode change the view and the keys' theme are for the look of now`() {
        phoneLook("+night")
        remadeByAndroid()
        assertEquals(MirzaLook.key(kb.service), kb.service.shownLook)
        assertEquals("dark keys on a dark phone", MirzaFullKeyboardApp.THEME_MIRZA_DARK, themeNow())
        phoneLook("+notnight")
        remadeByAndroid()
        assertEquals(MirzaLook.key(kb.service), kb.service.shownLook)
        assertEquals("light keys on a light phone", MirzaFullKeyboardApp.THEME_MIRZA_LIGHT, themeNow())
        assertKeysShown("light again")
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

    // alpha74 (emulator, 4 Dec): after night mode was switched, only the top bar showed over an empty full screen. The
    // keys' theme was switched while the input view was being made (alpha73 review fix), and the new view stood without
    // keys; without that switch the keys showed both ways. Making the view must not switch the theme; the theme follows
    // the phone's look when the configuration changes, before Android makes the view again.
    @Test
    fun `making the view does not switch the keys' theme, the configuration change does`() {
        phoneLook("+notnight")
        val factory = com.menny.android.anysoftkeyboard.AnyApplication.getKeyboardThemeFactory(kb.service)
        factory.setAddOnEnabled(MirzaFullKeyboardApp.THEME_MIRZA_LIGHT, true)
        RuntimeEnvironment.setQualifiers("+night")
        kb.service.onCreateInputView()
        assertEquals("making the view left the theme alone", MirzaFullKeyboardApp.THEME_MIRZA_LIGHT, themeNow())
        kb.service.onConfigurationChanged(kb.service.resources.configuration)
        kb.settle()
        assertEquals("the change of look switched it", MirzaFullKeyboardApp.THEME_MIRZA_DARK, themeNow())
    }

    // Review of alpha74, finding 1: at the next start after a night switch the voice panel sees its colours are old and
    // calls its rebuild, after the engine gave the view its keys; the rebuilt view must still have them.
    @Test
    fun `the voice panel's rebuild after a night switch keeps the keys`() {
        phoneLook("+night")
        val panel = MirzaFullKeyboardService::class.java.getDeclaredField("voicePanel").apply { isAccessible = true }.get(kb.service)
        val rebuild = panel.javaClass.getDeclaredField("rebuild").apply { isAccessible = true }.get(panel) as () -> Unit
        rebuild()
        kb.settle()
        assertKeysShown("after the voice panel's rebuild")
    }

    // Review of alpha74, finding 2: a keyboard started after the phone's look changed (its process was stopped) takes the
    // theme of the look of now, before its first view.
    @Test
    fun `a keyboard started after a night switch has the keys' theme of now`() {
        kb.stop()
        com.menny.android.anysoftkeyboard.AnyApplication.getKeyboardThemeFactory(androidx.test.core.app.ApplicationProvider.getApplicationContext())
            .setAddOnEnabled(MirzaFullKeyboardApp.THEME_MIRZA_LIGHT, true)
        RuntimeEnvironment.setQualifiers("+night")
        kb.start()
        assertEquals(MirzaFullKeyboardApp.THEME_MIRZA_DARK, themeNow())
    }
}
