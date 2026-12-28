package app.getmirza.keyboard.full

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.KeyboardLook
import app.getmirza.qalam.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Card 118 (feedback, 9 Azar 1405): on a fresh install the keys follow the phone's light or dark look, and change with
 * it. Guard: nothing stored means «مثل گوشی», and the keys' theme and the bar's colours come from the phone's night mode.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MirzaDefaultLookTest {
    @Test
    fun `a fresh install follows the phone's light or dark look`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertEquals("nothing stored: like the phone", KeyboardLook.PHONE, Prefs(context).keyboardLook)
        RuntimeEnvironment.setQualifiers("+night")
        assertEquals(true, MirzaFullKeyboardApp.isDarkLook(context))
        assertEquals(TopBarPalette.DARK, MirzaLook.palette(context))
        RuntimeEnvironment.setQualifiers("+notnight")
        assertEquals(false, MirzaFullKeyboardApp.isDarkLook(context))
        assertEquals(TopBarPalette.LIGHT, MirzaLook.palette(context))
    }
}
