package app.getmirza.keyboard.full

import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.KeyboardActivity
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.Prefs
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Owner, 15 Dec 2026: «on the second page I tap the Mirza keyboard and the settings do not open». The row that looks
 * like Android's list opens the keyboard list, as the button under it does.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaOnboardingKeyboardStepTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before fun setUp() {
        KeyboardSettingsExtras.sections = MirzaKeysSettings::sections
        // Another keyboard is on and in use: Mirza is not on yet.
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_INPUT_METHODS, "com.example/.Kb")
        Settings.Secure.putString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD, "com.example/.Kb")
        Prefs(context).onboardingCompleted = false
        Prefs(context).onboardingStep = "KEYBOARD"
    }

    @After fun tearDown() { KeyboardSettingsExtras.sections = null }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    @Test fun `the keyboard row and the button both open android's keyboard list`() {
        val activity = Robolectric.buildActivity(KeyboardActivity::class.java).setup().get()
        shadowOf(android.os.Looper.getMainLooper()).idle()
        val root = activity.window.decorView
        val label = views(root).filterIsInstance<TextView>().first { it.text.toString().startsWith("روشن کردن") }.text.toString()
        val row = views(root).single { it !is TextView && it.contentDescription?.toString() == label }
        row.performClick()
        assertEquals("the row", Settings.ACTION_INPUT_METHOD_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
        val button = views(root).filterIsInstance<TextView>().last { it.text.toString() == label }
        button.performClick()
        assertEquals("the button", Settings.ACTION_INPUT_METHOD_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
    }
}
