package app.getmirza.keyboard.full

import android.content.Intent
import android.os.UserManager
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Seen on the emulator (30 Nov, 1.0.35): the keyboard opened as an empty panel the height of the screen, only the top
 * bar on it, until its process started again. The keys are put on the key view when a field starts; a key view made
 * again after that has no keys, and a key view without keys takes all the height it is given. It happened on the first
 * open after the phone restarted (the voice part was made before the first unlock and made the whole view again at that
 * open) and after the phone's dark mode changed.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-xxhdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaRemadeViewTest {
    private val kb = KeyboardHarness()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    @After
    fun tearDown() {
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(true)
        kb.stop()
    }

    private fun assertKeysShown(where: String) {
        val view = kb.service.inputView as AnyKeyboardViewBase
        assertNotNull("$where: the key view has its keys", view.keyboard)
        assertTrue("$where: keys on the key view", view.keyboard.keys.isNotEmpty())
    }

    @Test
    fun `the first open after the phone restarted shows the keys`() {
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.setUserUnlocked(false)
        kb.start()
        users.setUserUnlocked(true)
        context.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
        kb.settle()
        kb.closeAndOpen()
        assertKeysShown("first open after the unlock")
        kb.type("سلام")
        assertKeysShown("after typing")
    }

    /** On a busy phone the unlock can reach the keyboard after it opened (the emulator right after its restart). */
    @Test
    fun `the keys stay when the unlock reaches the open keyboard`() {
        val users = shadowOf(context.getSystemService(UserManager::class.java))
        users.setUserUnlocked(false)
        kb.start()
        kb.attachWindow()
        users.setUserUnlocked(true)
        kb.closeAndOpen()
        assertKeysShown("opened, the unlock not here yet")
        context.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
        kb.settle()
        assertKeysShown("the unlock reached the open keyboard")
    }

    @Test
    fun `the keys stay after the phone's dark mode changes with the keyboard open`() {
        kb.start()
        kb.attachWindow()
        assertKeysShown("before")
        RuntimeEnvironment.setQualifiers("+night")
        kb.service.onConfigurationChanged(context.resources.configuration)
        kb.settle()
        assertKeysShown("dark, still open")
        kb.closeAndOpen()
        assertKeysShown("dark, opened again")
        RuntimeEnvironment.setQualifiers("+notnight")
        kb.service.onConfigurationChanged(context.resources.configuration)
        kb.settle()
        kb.closeAndOpen()
        assertKeysShown("light again")
    }
}
