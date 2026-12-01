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
        assertEquals("#DC2626", hex(MirzaTokens.record))
        assertEquals(listOf("#075DF0", "#049AFD", "#14C5E4", "#09D0CB", "#13D8B8"), MirzaTokens.wave.map { hex(it) })
    }

    @Test
    fun `all palette colours are opaque`() {
        val all = listOf(
            MirzaTokens.primary.main, MirzaTokens.success.light, MirzaTokens.error.dark, MirzaTokens.grey400,
            MirzaTokens.background, MirzaTokens.paper, MirzaTokens.neutral, MirzaTokens.white,
        ) + MirzaTokens.wave
        assertTrue(all.all { (it ushr 24) == 0xFF })
    }

    // ——— Light and dark surfaces ———

    private fun <T> inLook(dark: Boolean, block: () -> T): T {
        val before = MirzaTokens.dark
        MirzaTokens.dark = dark
        try { return block() } finally { MirzaTokens.dark = before }
    }

    @Test
    fun `light surfaces are the panel's light palette`() = inLook(dark = false) {
        assertEquals(MirzaTokens.grey50, MirzaTokens.background)
        assertEquals(MirzaTokens.white, MirzaTokens.paper)
        assertEquals(MirzaTokens.grey800, MirzaTokens.textPrimary)
        // The main button is the panel's navy with white text.
        assertEquals("#1E293B", hex(MirzaTokens.ink))
        assertEquals(MirzaTokens.white, MirzaTokens.onInk)
    }

    @Test
    fun `dark surfaces turn the navy button into a light one`() = inLook(dark = true) {
        assertEquals(MirzaTokens.grey900, MirzaTokens.background)
        assertEquals(MirzaTokens.grey800, MirzaTokens.paper)
        assertEquals(MirzaTokens.white, MirzaTokens.textPrimary)
        // Navy would vanish into dark cards: light fill, navy text.
        assertEquals(MirzaTokens.grey100, MirzaTokens.ink)
        assertEquals(MirzaTokens.grey800, MirzaTokens.onInk)
    }

    @Test
    fun `alpha replaces only the alpha channel`() {
        val c = MirzaTokens.alpha(MirzaTokens.primary.main, 0.16f)
        assertEquals(0x29, c ushr 24)
        assertEquals("#3366FF", hex(c))
        assertEquals(0xFF, MirzaTokens.alpha(MirzaTokens.grey500, 1f) ushr 24)
        assertEquals(0, MirzaTokens.alpha(MirzaTokens.grey500, 0f) ushr 24)
    }

    private fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 255) + 0.7152 * ch((c shr 8) and 255) + 0.0722 * ch(c and 255)
    }

    private fun contrast(a: Int, b: Int): Double { val x = lum(a); val y = lum(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    @Test
    fun `text and button labels are readable in both looks`() {
        for (dark in listOf(false, true)) inLook(dark) {
            assertTrue("text on paper, dark=$dark", contrast(MirzaTokens.textPrimary, MirzaTokens.paper) >= 4.5)
            assertTrue("secondary on background, dark=$dark", contrast(MirzaTokens.textSecondary, MirzaTokens.background) >= 4.5)
            assertTrue("button label, dark=$dark", contrast(MirzaTokens.onInk, MirzaTokens.ink) >= 4.5)
            for (t in listOf(Tone.OK, Tone.WARN, Tone.ERROR, Tone.ACTIVE)) {
                assertTrue("$t on paper, dark=$dark", contrast(MirzaTokens.soft(t).text, MirzaTokens.paper) >= 3.0)
            }
        }
    }

    /**
     * Owner, 1 Dec: in dark, the empty field of «حالا امتحان کنید» was too faint to see. The hint is readable text
     * (4.5:1) and the outline is a visible edge (3:1, WCAG for parts of the screen one acts on).
     */
    @Test
    fun `an empty text field is easy to see in dark`() = inLook(dark = true) {
        assertTrue("hint on paper", contrast(MirzaTokens.inputHint, MirzaTokens.paper) >= 4.5)
        assertTrue("outline on paper", contrast(MirzaTokens.inputOutlined, MirzaTokens.paper) >= 3.0)
        assertEquals("the outline is solid", 0xFF, MirzaTokens.inputOutlined ushr 24)
    }

    // ——— Shape, size, type (REDESIGN_AUDIT §2) ———

    @Test
    fun `sizes follow the design`() {
        with(MirzaTokens.Size) {
            assertEquals(16, SCREEN_PADDING); assertEquals(16, CARD_PADDING); assertEquals(12, CARD_GAP)
            assertEquals(56, HEADER); assertEquals(64, NAV_BAR); assertEquals(64, LIST_ROW)
            assertEquals(56, RECORD_BUTTON); assertEquals(28, RECORD_BUTTON_RISE)
            assertEquals(56, CONTROL); assertEquals(72, END_CONTROL); assertEquals(120, CONTROL_ROW); assertEquals(72, PLAYER)
            assertEquals(24, CHIP); assertEquals(40, ICON_BUTTON)
        }
        assertEquals(8, MirzaTokens.Radius.SHAPE)
        assertEquals(16, MirzaTokens.Radius.CARD)
    }

    @Test
    fun `type scale follows the design`() {
        with(MirzaTokens.Type) {
            assertEquals(20f, h4.sp); assertEquals(700, h4.weight); assertEquals(30f, h4.sp * h4.lineHeight, 0.01f)
            assertEquals(17f, h6.sp); assertEquals(26f, h6.sp * h6.lineHeight, 0.01f)
            assertEquals(14f, subtitle2.sp); assertEquals(600, subtitle2.weight)
            assertEquals(14f, body2.sp); assertEquals(22f, body2.sp * body2.lineHeight, 0.01f)
            assertEquals(12f, caption.sp); assertEquals(18f, caption.sp * caption.lineHeight, 0.01f)
            assertEquals(15f, reading.sp); assertEquals(30f, reading.sp * reading.lineHeight, 0.01f)
            assertEquals(32f, timer.sp); assertEquals(600, timer.weight)
        }
    }

    @Test
    fun `every weight is drawn by the nearest bundled Estedad file`() {
        assertEquals(400, FontWeights.nearest(300))
        assertEquals(400, FontWeights.nearest(400))
        assertEquals(500, FontWeights.nearest(500))
        assertEquals(600, FontWeights.nearest(600))
        assertEquals(700, FontWeights.nearest(800))
        // A tie goes to the heavier file.
        assertEquals(600, FontWeights.nearest(550))
    }

    @Test
    fun `the four Estedad files are bundled`() {
        for (w in listOf("regular", "medium", "semibold", "bold")) {
            assertTrue(w, java.io.File("src/main/res/font/estedad_$w.ttf").length() > 50_000)
        }
    }
}
