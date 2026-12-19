package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.menny.android.anysoftkeyboard.R as AskR
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 19 Dec 2026: with the Samsung-like layout chosen, the shift and half-space icons are the soft Samsung-style
 * ones; any other template keeps the old icons.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSoftIconsTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.SAMSUNG)
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.SAMSUNG)
    }

    private fun shiftIcon() = (kb.service.inputView as AnyKeyboardViewBase).getDrawableForKeyCode(KeyCodes.SHIFT)

    @Test
    fun `the flag follows the Samsung template only`() {
        assertTrue(AnyKeyboardViewBase.sMirzaSoftIcons)
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.GOOGLE)
        assertFalse(AnyKeyboardViewBase.sMirzaSoftIcons)
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.APPLE)
        assertFalse(AnyKeyboardViewBase.sMirzaSoftIcons)
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.SAMSUNG)
        assertTrue(AnyKeyboardViewBase.sMirzaSoftIcons)
        MirzaKeyBorders.set(context, false) // one setting changed: «سفارشی»
        assertFalse(AnyKeyboardViewBase.sMirzaSoftIcons)
    }

    @Test
    fun `the shift icon changes with the template`() {
        val soft = shiftIcon()!!
        assertNotNull(soft)
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.GOOGLE)
        val plain = shiftIcon()
        assertNotNull(plain)
        assertFalse("the soft and the plain shift icon are the same drawable", soft === plain)
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.SAMSUNG)
        assertEquals(soft.constantState?.javaClass, shiftIcon()!!.constantState?.javaClass)
    }
}
