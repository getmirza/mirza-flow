package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The keyboard must not look like part of the app behind it (owner, 22 Nov), and must not be too light (owner, same
 * day, on 0.3.28): in both modes a clear top line sets it apart, its keys stand out, and it is no lighter than needed.
 */
class KeyboardThemeTest {
    private fun check(name: String, ratio: Double, min: Double) =
        assertTrue("$name: contrast %.2f, needs at least %.2f".format(ratio, min), ratio >= min)

    private fun lum(c: Int) = contrast(c, 0xFF000000.toInt()) // grows with lightness

    @Test fun `the top line is clearly visible against the keyboard and the app`() {
        for (t in KeyboardTheme.entries) {
            check("$t line vs panel", contrast(t.border, t.background), 3.0)
            check("$t line vs app page", contrast(t.border, t.appBackground), 3.0)
            check("$t line vs app card", contrast(t.border, t.appCard), 3.0)
        }
        assertTrue(KeyboardTheme.BORDER_DP >= 2)
    }

    @Test fun `keys stand out from the panel and their text is readable`() {
        for (t in KeyboardTheme.entries) {
            check("$t key vs panel", contrast(t.key, t.background), 1.15)
            check("$t key text", contrast(t.keyText, t.key), 4.5)
            check("$t status text", contrast(t.statusText, t.background), 4.5)
        }
    }

    @Test fun `the dark keyboard is not lighter than the app's cards`() {
        val t = KeyboardTheme.DARK
        assertTrue("dark panel is lighter than the app's cards", lum(t.background) <= lum(t.appCard))
    }

    @Test fun `the light keyboard is a light grey, not a mid grey`() {
        check("light panel vs black", lum(KeyboardTheme.LIGHT.background), 15.0)
    }

    @Test fun `the look setting picks the theme`() {
        assertEquals(KeyboardTheme.DARK, keyboardTheme(KeyboardLook.PHONE, phoneDark = true))
        assertEquals(KeyboardTheme.LIGHT, keyboardTheme(KeyboardLook.PHONE, phoneDark = false))
        assertEquals(KeyboardTheme.LIGHT, keyboardTheme(KeyboardLook.LIGHT, phoneDark = true))
        assertEquals(KeyboardTheme.DARK, keyboardTheme(KeyboardLook.DARK, phoneDark = false))
    }

    @Test fun `the app's own colours are the ones the test compares with`() {
        assertTrue(KeyboardTheme.DARK.appBackground == MirzaTokens.grey900 && KeyboardTheme.DARK.appCard == MirzaTokens.grey800)
        assertTrue(KeyboardTheme.LIGHT.appBackground == MirzaTokens.grey50 && KeyboardTheme.LIGHT.appCard == MirzaTokens.white)
    }
}
