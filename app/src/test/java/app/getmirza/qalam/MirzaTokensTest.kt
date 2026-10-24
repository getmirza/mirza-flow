package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class MirzaTokensTest {
    private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)

    // ——— Palette equals the web theme-config.js (when the dashboard is checked out next to this repo) ———

    private fun themeConfig(): String? =
        listOf("../../user-dashboard/src/theme/theme-config.js", "../user-dashboard/src/theme/theme-config.js")
            .map { File(it) }.firstOrNull { it.exists() }?.readText()

    private fun webColor(src: String, group: String, key: String): String {
        val block = Regex("""\b$group:\s*\{(.*?)\n    \}""", RegexOption.DOT_MATCHES_ALL).find(src)!!.groupValues[1]
        return Regex("""['"]?$key['"]?:\s*'(#[0-9A-Fa-f]{6})'""").find(block)!!.groupValues[1].uppercase()
    }

    @Test
    fun `palette matches the web theme config`() {
        val src = themeConfig()
        assumeTrue("dashboard sources not next to this repo", src != null)
        val scales = mapOf(
            "primary" to MirzaTokens.primary, "secondary" to MirzaTokens.secondary, "info" to MirzaTokens.info,
            "success" to MirzaTokens.success, "warning" to MirzaTokens.warning, "error" to MirzaTokens.error,
        )
        for ((name, s) in scales) {
            assertEquals("$name.lighter", webColor(src!!, name, "lighter"), hex(s.lighter))
            assertEquals("$name.light", webColor(src, name, "light"), hex(s.light))
            assertEquals("$name.main", webColor(src, name, "main"), hex(s.main))
            assertEquals("$name.dark", webColor(src, name, "dark"), hex(s.dark))
            assertEquals("$name.darker", webColor(src, name, "darker"), hex(s.darker))
        }
        val grey = listOf(
            50 to MirzaTokens.grey50, 100 to MirzaTokens.grey100, 200 to MirzaTokens.grey200, 300 to MirzaTokens.grey300,
            400 to MirzaTokens.grey400, 500 to MirzaTokens.grey500, 600 to MirzaTokens.grey600, 700 to MirzaTokens.grey700,
            800 to MirzaTokens.grey800, 900 to MirzaTokens.grey900,
        )
        for ((k, v) in grey) assertEquals("grey.$k", webColor(src!!, "grey", k.toString()), hex(v))
    }

    @Test
    fun `brief values hold`() {
        assertEquals("#3366FF", hex(MirzaTokens.primary.main))
        assertEquals("#059669", hex(MirzaTokens.success.main))
        assertEquals("#D97706", hex(MirzaTokens.warning.main))
        assertEquals("#DC2626", hex(MirzaTokens.error.main))
        assertEquals("#F8FAFC", hex(MirzaTokens.grey50))
        assertEquals("#0F172A", hex(MirzaTokens.grey900))
        assertEquals("Estedad Variable", MirzaTokens.Type.WEB_FONT)
    }

    @Test
    fun `all palette colours are opaque`() {
        val all = listOf(
            MirzaTokens.primary.main, MirzaTokens.success.light, MirzaTokens.error.dark, MirzaTokens.grey400,
            MirzaTokens.background, MirzaTokens.paper, MirzaTokens.neutral, MirzaTokens.white,
        )
        assertTrue(all.all { (it ushr 24) == 0xFF })
    }

    // ——— Surfaces, alpha, soft labels ———

    @Test
    fun `dark surfaces follow palette js`() {
        assertEquals(MirzaTokens.grey900, MirzaTokens.background)
        assertEquals(MirzaTokens.grey800, MirzaTokens.paper)
        assertEquals("#1A2332", hex(MirzaTokens.neutral))
        assertEquals(MirzaTokens.white, MirzaTokens.textPrimary)
    }

    @Test
    fun `alpha replaces only the alpha channel`() {
        val c = MirzaTokens.alpha(MirzaTokens.primary.main, 0.16f)
        assertEquals(0x29, c ushr 24)
        assertEquals("#3366FF", hex(c))
        assertEquals(0xFF, MirzaTokens.alpha(MirzaTokens.grey500, 1f) ushr 24)
        assertEquals(0, MirzaTokens.alpha(MirzaTokens.grey500, 0f) ushr 24)
    }

    @Test
    fun `outline tokens use grey500 channel alphas from the web`() {
        assertEquals(0x33, MirzaTokens.inputOutlined ushr 24)
        assertEquals(0x29, MirzaTokens.paperOutlined ushr 24)
        assertEquals(0x52, MirzaTokens.buttonOutlined ushr 24)
        assertEquals(0x33, MirzaTokens.divider ushr 24)
        assertEquals("#64748B", hex(MirzaTokens.inputOutlined))
    }

    @Test
    fun `soft labels use light text on a 16 percent main tint`() {
        val ok = MirzaTokens.soft(Tone.OK)
        assertEquals(MirzaTokens.success.light, ok.text)
        assertEquals(MirzaTokens.alpha(MirzaTokens.success.main, MirzaTokens.SOFT_BG), ok.background)
        assertEquals(MirzaTokens.warning.light, MirzaTokens.soft(Tone.WARN).text)
        assertEquals(MirzaTokens.error.light, MirzaTokens.soft(Tone.ERROR).text)
        assertEquals(MirzaTokens.primary.light, MirzaTokens.soft(Tone.ACTIVE).text)
        assertEquals(MirzaTokens.grey400, MirzaTokens.soft(Tone.MUTED).text)
    }

    @Test
    fun `soft label text is readable on the card surface`() {
        fun lum(c: Int): Double {
            fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
            return 0.2126 * ch((c shr 16) and 255) + 0.7152 * ch((c shr 8) and 255) + 0.0722 * ch(c and 255)
        }
        fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }
        for (t in Tone.entries) {
            assertTrue("$t contrast", contrast(MirzaTokens.soft(t).text, MirzaTokens.paper) >= 4.5)
        }
        // Why text.secondary is grey400 and not the web's grey500.
        assertTrue(contrast(MirzaTokens.grey400, MirzaTokens.background) >= 4.5)
        assertFalse(contrast(MirzaTokens.grey500, MirzaTokens.background) >= 4.5)
    }

    // ——— Shape, size, type ———

    @Test
    fun `radii and sizes follow the web components`() {
        assertEquals(8, MirzaTokens.Radius.SHAPE)
        assertEquals(MirzaTokens.Radius.SHAPE * 2, MirzaTokens.Radius.CARD)
        assertEquals(6, MirzaTokens.Radius.LABEL)
        assertEquals(10, MirzaTokens.Radius.CHIP)
        assertEquals(48, MirzaTokens.Size.BUTTON_LARGE)
        assertEquals(56, MirzaTokens.Size.NAV_ITEM)
        assertEquals(24, MirzaTokens.Size.LABEL_HEIGHT)
        assertEquals(0, MirzaTokens.Size.SCREEN_PADDING % MirzaTokens.Size.UNIT)
        assertEquals(0, MirzaTokens.Size.CARD_PADDING % MirzaTokens.Size.UNIT)
    }

    @Test
    fun `typography follows typography js`() {
        with(MirzaTokens.Type) {
            assertEquals(14f, button.sp); assertEquals(700, button.weight)
            assertEquals(14f, body2.sp); assertEquals(22f / 14f, body2.lineHeight, 0.001f)
            assertEquals(17f, h6.sp); assertEquals(600, h6.weight)
            assertEquals(16f, body1.sp)
            assertEquals(12f, caption.sp)
            assertEquals(20f, h4.sp)
        }
    }

    @Test
    fun `weights map to the platform`() {
        assertTrue(MirzaTokens.Type.supportsNumericWeight(28))
        assertFalse(MirzaTokens.Type.supportsNumericWeight(27))
        assertTrue(MirzaTokens.Type.fallbackBold(600))
        assertTrue(MirzaTokens.Type.fallbackBold(700))
        assertFalse(MirzaTokens.Type.fallbackBold(500))
        assertFalse(MirzaTokens.Type.fallbackBold(400))
    }
}
