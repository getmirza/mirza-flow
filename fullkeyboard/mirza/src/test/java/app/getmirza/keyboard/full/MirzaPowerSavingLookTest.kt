package app.getmirza.keyboard.full

import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.overlay.OverlayData
import com.anysoftkeyboard.rx.TestRxSchedulers
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

/**
 * Mr Zare, 22 Dec (Trello «رنگ کیبورد و نوار بالا ناپایدار»): the keys were sometimes grey, sometimes almost black.
 * The engine painted its own black «power saving» colours over Mirza's theme when the phone's battery saver was on
 * or the battery was low. The keys keep the theme of the «ظاهر کیبورد» setting in every battery state.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaPowerSavingLookTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        // The field's app has a launcher page, as a real app does: the engine paints its overlay only for such apps.
        val app = ComponentName("com.example.notes", "com.example.notes.Main")
        val pm = Shadows.shadowOf(RuntimeEnvironment.getApplication().packageManager)
        pm.addActivityIfNotPresent(app)
        pm.addIntentFilterForActivity(app, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.putOnScreen()
    }

    @After
    fun tearDown() = kb.stop()

    private fun overlay(): OverlayData {
        val view = kb.service.inputView as AnyKeyboardViewBase
        val field = AnyKeyboardViewBase::class.java.getDeclaredField("mThemeOverlay").apply { isAccessible = true }
        return field.get(view) as OverlayData
    }

    private fun send(action: String) {
        kb.service.applicationContext.sendBroadcast(Intent(action))
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        TestRxSchedulers.drainAllTasks()
        kb.settle()
    }

    /** The test reaches the overlay: the engine's «power saving always» mode still paints it (a control, not a want). */
    @Test
    fun controlAlwaysModeReachesTheOverlay() {
        com.menny.android.anysoftkeyboard.AnyApplication.prefs(kb.service).getBoolean(
            com.menny.android.anysoftkeyboard.R.string.settings_key_power_save_mode_theme_control,
            com.menny.android.anysoftkeyboard.R.bool.settings_default_true,
        ).set(true)
        com.menny.android.anysoftkeyboard.AnyApplication.prefs(kb.service).getString(
            com.menny.android.anysoftkeyboard.R.string.settings_key_power_save_mode,
            com.menny.android.anysoftkeyboard.R.string.settings_default_power_save_mode_value,
        ).set("always")
        TestRxSchedulers.drainAllTasks()
        kb.settle()
        org.junit.Assert.assertTrue("the overlay is reachable in this test", overlay().isValid)
    }

    @Test
    fun lowBatteryKeepsTheKeysColours() {
        send(Intent.ACTION_BATTERY_LOW)
        assertFalse("low battery: no black overlay on Mirza's keys", overlay().isValid)
    }

    @Test
    fun phoneBatterySaverKeepsTheKeysColours() {
        val pm = kb.service.getSystemService(PowerManager::class.java)
        Shadows.shadowOf(pm).setIsPowerSaveMode(true)
        send(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        assertFalse("battery saver: no black overlay on Mirza's keys", overlay().isValid)
    }
}
