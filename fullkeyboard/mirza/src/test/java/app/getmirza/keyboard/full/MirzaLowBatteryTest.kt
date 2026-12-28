package app.getmirza.keyboard.full

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.android.PowerSaving
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Owner, 14 Dec 2026: low battery must not change the keyboard. With the battery low, unplugged, and Android's battery
 * saver on, the engine's power-saving state stays off, so colours, sound, vibration and animation stay as they are.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaLowBatteryTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `the default is never`() {
        assertEquals("never", context.getString(com.menny.android.anysoftkeyboard.R.string.settings_default_power_save_mode_value))
    }

    @Test
    fun `low battery and battery saver leave power saving off for every control`() {
        val pm = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        Shadows.shadowOf(pm).setIsPowerSaveMode(true)
        val app = Shadows.shadowOf(context as android.app.Application)
        val states = mutableListOf<Boolean>()
        val subs = listOf(
            0,
            com.menny.android.anysoftkeyboard.R.string.settings_key_power_save_mode_theme_control,
            com.menny.android.anysoftkeyboard.R.string.settings_key_power_save_mode_sound_control,
            com.menny.android.anysoftkeyboard.R.string.settings_key_power_save_mode_vibration_control,
            com.menny.android.anysoftkeyboard.R.string.settings_key_power_save_mode_animation_control,
        ).map { key -> PowerSaving.observePowerSavingState(context, key).subscribe { states += it } }
        context.sendBroadcast(Intent(Intent.ACTION_POWER_DISCONNECTED))
        context.sendBroadcast(Intent(Intent.ACTION_BATTERY_LOW))
        context.sendBroadcast(Intent(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        subs.forEach { it.dispose() }
        assertEquals("every control saw power saving off: $states", true, states.isNotEmpty() && states.none { it })
        app.hashCode()
    }
}
