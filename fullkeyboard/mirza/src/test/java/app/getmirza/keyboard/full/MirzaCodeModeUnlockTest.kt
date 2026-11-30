package app.getmirza.keyboard.full

import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * KS-4: the terminal code-mode choice made before the first unlock is kept, and nothing is offered while the saved
 * choice cannot be read.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaCodeModeUnlockTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @After
    fun tearDown() {
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(true)
        kb.stop()
    }

    @Test
    fun `KS-4 a terminal code-mode choice made while locked is written after the first unlock, and not offered again`() {
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(false)
        kb.start() // the keyboard starts before the first unlock: the code-mode store is not open yet
        kb.open(EditorInfo().apply { packageName = "com.termux"; inputType = EditorInfo.TYPE_CLASS_TEXT })
        assertFalse("nothing is offered while the choice cannot be read", flag("codeOffered"))
        invokeChooseCodeMode(true)
        shadowOf(context.getSystemService(UserManager::class.java)).setUserUnlocked(true)
        context.sendBroadcast(Intent(Intent.ACTION_USER_UNLOCKED))
        shadowOf(android.os.Looper.getMainLooper()).idle()
        kb.idle(300)
        MirzaCodeModeStore.awaitIdle()
        assertEquals("the choice is kept", true, MirzaCodeModeStore.peek()?.choice("com.termux"))
    }

    private fun invokeChooseCodeMode(on: Boolean) {
        MirzaFullKeyboardService::class.java.getDeclaredMethod("chooseCodeMode", Boolean::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(kb.service, on)
    }

    private fun flag(name: String): Boolean = MirzaFullKeyboardService::class.java.getDeclaredField(name)
        .apply { isAccessible = true }.getBoolean(kb.service)
}
