package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * F1 (plan §3): the engine (AnySoftKeyboard, a library here) had its own hardcoded version "1.0.0-alpha1" (1), so its
 * log lines, About screen and "last installed version" check never matched the installed app.
 */
class MirzaEngineVersionTest {
    @Test
    fun `engine reports the app's real version`() {
        assertEquals(app.getmirza.keyboard.BuildConfig.VERSION_NAME, com.menny.android.anysoftkeyboard.BuildConfig.VERSION_NAME)
        assertEquals(app.getmirza.keyboard.BuildConfig.VERSION_CODE, com.menny.android.anysoftkeyboard.BuildConfig.VERSION_CODE)
    }
}
