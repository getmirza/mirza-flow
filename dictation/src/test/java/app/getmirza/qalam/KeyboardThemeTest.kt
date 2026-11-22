package app.getmirza.qalam

import org.junit.Assert.assertTrue
import org.junit.Test

/** The keyboard must not look like part of the app behind it (owner, 22 Nov), in light and dark mode. */
class KeyboardThemeTest {
    private fun check(name: String, ratio: Double, min: Double) =
        assertTrue("$name: contrast %.2f, needs at least %.2f".format(ratio, min), ratio >= min)

    @Test fun `the panel stands apart from the app's page and its cards`() {
        for (t in KeyboardTheme.entries) {
            check("$t panel vs app page", contrast(t.background, t.appBackground), 1.4)
            check("$t panel vs app card", contrast(t.background, t.appCard), 1.4)
        }
    }

    @Test fun `the top line is clearly visible against the panel and the app`() {
        for (t in KeyboardTheme.entries) {
            check("$t line vs panel", contrast(t.border, t.background), 3.0)
            check("$t line vs app page", contrast(t.border, t.appBackground), 3.0)
        }
        assertTrue(KeyboardTheme.BORDER_DP >= 2)
    }

    @Test fun `keys and text stay readable on the panel`() {
        for (t in KeyboardTheme.entries) {
            check("$t key text", contrast(t.keyText, t.key), 4.5)
            check("$t status text", contrast(t.statusText, t.background), 4.5)
        }
    }

    @Test fun `the app's own colours are the ones the test compares with`() {
        assertTrue(KeyboardTheme.DARK.appBackground == MirzaTokens.grey900 && KeyboardTheme.DARK.appCard == MirzaTokens.grey800)
        assertTrue(KeyboardTheme.LIGHT.appBackground == MirzaTokens.grey50 && KeyboardTheme.LIGHT.appCard == MirzaTokens.white)
    }
}
