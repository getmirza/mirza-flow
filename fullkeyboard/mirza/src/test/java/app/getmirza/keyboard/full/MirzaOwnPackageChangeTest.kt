package app.getmirza.keyboard.full

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.saywhat.PublicNotice
import com.menny.android.anysoftkeyboard.AnyApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Emulator, 25 Nov (U1): WorkManager switches its own receiver of this app on and off around the update download.
 * The engine took each switch for an add-on change of the keyboard's package and hid the keys while the person typed.
 * The real service on a fake field; the app counts how often the engine's add-on reload is asked.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaOwnPackageChangeTest.CountingApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaOwnPackageChangeTest {
    /** [MirzaBackspaceTest.TestApp]'s keyboards, and a count of the engine's package-change checks. */
    class CountingApp : AnyApplication() {
        var packageChecks = 0
        override fun createPublicNotices(): List<PublicNotice> = emptyList()
        override fun onSharedPreferencesReady(sp: SharedPreferences) {}
        override fun onCreate() {
            super.onCreate()
            val factory = getKeyboardFactory(this)
            factory.allAddOns
            val order = listOf(MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID)
            order.forEach { factory.setAddOnEnabled(it, true) }
            factory.setAddOnIdsOrder(order)
        }
        override fun onPackageChanged(eventIntent: Intent): Boolean {
            packageChecks++
            return super.onPackageChanged(eventIntent)
        }
    }

    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
    }

    @After
    fun tearDown() = kb.stop()

    private fun changed(vararg components: String) =
        Intent(Intent.ACTION_PACKAGE_CHANGED, Uri.parse("package:${kb.service.packageName}"))
            .putExtra(Intent.EXTRA_CHANGED_COMPONENT_NAME_LIST, arrayOf(*components))

    @Test
    fun `the update download's component switch never reaches the engine's add-on reload, the keys keep typing`() {
        val app = kb.service.application as CountingApp
        kb.service.onCriticalPackageChanged(changed("androidx.work.impl.background.systemalarm.RescheduleReceiver"))
        kb.idle()
        assertEquals(0, app.packageChecks)
        kb.type("س")
        assertTrue(kb.field.value.endsWith("س"))
        // The whole app changed (enabled again, or an add-on in it): the engine still reloads.
        kb.service.onCriticalPackageChanged(changed(kb.service.packageName))
        assertEquals(1, app.packageChecks)
    }
}
