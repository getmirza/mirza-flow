package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @After fun back() { MirzaTokens.dark = true }

    @Test fun `the phone setting decides only in the follow-the-phone mode`() {
        assertTrue(Appearance.isDark(AppearanceMode.SYSTEM, systemNight = true))
        assertFalse(Appearance.isDark(AppearanceMode.SYSTEM, systemNight = false))
        assertFalse(Appearance.isDark(AppearanceMode.LIGHT, systemNight = true))
        assertTrue(Appearance.isDark(AppearanceMode.DARK, systemNight = false))
    }

    @Test fun `light surfaces are the site's light palette`() {
        MirzaTokens.dark = false
        assertEquals(MirzaTokens.grey50, MirzaTokens.background)
        assertEquals(MirzaTokens.white, MirzaTokens.paper)
        assertEquals(MirzaTokens.grey800, MirzaTokens.textPrimary)
        assertEquals(MirzaTokens.grey600, MirzaTokens.textSecondary)
    }

    @Test fun `dark surfaces stay as they were`() {
        MirzaTokens.dark = true
        assertEquals(MirzaTokens.grey900, MirzaTokens.background)
        assertEquals(MirzaTokens.grey800, MirzaTokens.paper)
        assertEquals(MirzaTokens.white, MirzaTokens.textPrimary)
        assertEquals(MirzaTokens.grey400, MirzaTokens.textSecondary)
    }

    @Test fun `accent shades are lighter on dark and stronger on light`() {
        MirzaTokens.dark = true
        assertEquals(MirzaTokens.warning.light, MirzaTokens.Accent.warning)
        assertEquals(MirzaTokens.primary.light, MirzaTokens.Accent.primary)
        MirzaTokens.dark = false
        assertEquals(MirzaTokens.warning.dark, MirzaTokens.Accent.warning)
        assertEquals(MirzaTokens.primary.main, MirzaTokens.Accent.primary)
    }
}
