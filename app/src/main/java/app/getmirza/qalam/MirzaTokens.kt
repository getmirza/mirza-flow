package app.getmirza.qalam

import kotlin.math.roundToInt

/**
 * Design tokens of the Mirza web dashboard, dark mode.
 * Source: user-dashboard/src/theme/theme-config.js (palette), core/palette.js (surfaces, text),
 * core/opacity.js, core/typography.js, core/components/{button,card,chip,tabs,text-field,switch}.jsx and
 * components/nav-section/styles/css-vars.js (mini nav). MirzaTokensTest compares the palette with
 * theme-config.js whenever the dashboard sources are next to this repository.
 *
 * Deliberate deviations (accessibility/mobile), each listed in the v0.9.27 report:
 * - text.secondary is grey400, not grey500 (grey500 on #0F172A is below 4.5:1);
 * - screen/card padding is 16 dp, not the web's 24 px card padding;
 * - the Estedad font is not bundled (see [Type]).
 */
object MirzaTokens {
    class Scale(val lighter: Int, val light: Int, val main: Int, val dark: Int, val darker: Int)

    private fun c(hex: Long) = (0xFF000000L or hex).toInt()

    val primary = Scale(c(0xD6E4FF), c(0x84A9FF), c(0x3366FF), c(0x1939B7), c(0x091A7A))
    val secondary = Scale(c(0xF1F5F9), c(0x94A3B8), c(0x475569), c(0x334155), c(0x1E293B))
    val info = Scale(c(0xCAFDF5), c(0x61F3F3), c(0x00B8D9), c(0x006C9C), c(0x003768))
    val success = Scale(c(0xD1FAE5), c(0x6EE7B7), c(0x059669), c(0x047857), c(0x065F46))
    val warning = Scale(c(0xFEF3C7), c(0xFCD34D), c(0xD97706), c(0xB45309), c(0x92400E))
    val error = Scale(c(0xFEE2E2), c(0xFCA5A5), c(0xDC2626), c(0xB91C1C), c(0x7F1D1D))

    val grey50 = c(0xF8FAFC)
    val grey100 = c(0xF1F5F9)
    val grey200 = c(0xE2E8F0)
    val grey300 = c(0xCBD5E1)
    val grey400 = c(0x94A3B8)
    val grey500 = c(0x64748B)
    val grey600 = c(0x475569)
    val grey700 = c(0x334155)
    val grey800 = c(0x1E293B)
    val grey900 = c(0x0F172A)
    val white = c(0xFFFFFF)

    /**
     * Dark or light surfaces. Set once per screen by [Appearance.apply] before the screen builds its views;
     * the keyboard and the bubble have their own theme and never read the surface colours below.
     */
    @Volatile var dark = true

    // Surfaces and text (palette.js): the dark values above are the defaults, light ones are the site's light palette.
    val background get() = if (dark) grey900 else grey50
    val paper get() = if (dark) grey800 else white
    val neutral get() = if (dark) c(0x1A2332) else grey100
    val textPrimary get() = if (dark) white else grey800
    val textSecondary get() = if (dark) grey400 else grey600
    val textDisabled get() = if (dark) grey600 else grey400

    /**
     * The shade of a colour to use as text, icon or thin line on the current surface: the scale's light shade on dark,
     * its dark shade on light (its main shade for the brand blue, which is already strong enough).
     */
    object Accent {
        val primary get() = if (dark) MirzaTokens.primary.light else MirzaTokens.primary.main
        val success get() = if (dark) MirzaTokens.success.light else MirzaTokens.success.dark
        val warning get() = if (dark) MirzaTokens.warning.light else MirzaTokens.warning.dark
        val error get() = if (dark) MirzaTokens.error.light else MirzaTokens.error.dark
        val info get() = if (dark) MirzaTokens.info.light else MirzaTokens.info.dark
    }

    /** Colour with its alpha replaced (web `varAlpha(channel, a)`). */
    fun alpha(color: Int, a: Float): Int = (color and 0x00FFFFFF) or ((a * 255f).roundToInt() shl 24)

    // Opacities (opacity.js, palette.js).
    const val SOFT_BG = 0.16f
    const val SOFT_HOVER_BG = 0.32f
    const val ACTION_HOVER = 0.08f
    const val DISABLED_BG = 0.24f
    const val DISABLED_TEXT = 0.8f
    const val SWITCH_TRACK_DISABLED = 0.48f

    val divider get() = alpha(grey500, 0.2f)
    val paperOutlined get() = alpha(grey500, 0.16f)
    val inputOutlined get() = alpha(grey500, 0.2f)
    val buttonOutlined get() = alpha(grey500, 0.32f)

    /** Dark-mode soft label colours: text is the scale's light shade on a 16% tint of its main shade. */
    class Soft(val text: Int, val background: Int)

    fun soft(tone: Tone) = when (tone) {
        Tone.ACTIVE -> Soft(Accent.primary, alpha(primary.main, SOFT_BG))
        Tone.OK -> Soft(Accent.success, alpha(success.main, SOFT_BG))
        Tone.WARN -> Soft(Accent.warning, alpha(warning.main, SOFT_BG))
        Tone.ERROR -> Soft(Accent.error, alpha(error.main, SOFT_BG))
        Tone.MUTED -> Soft(textSecondary, alpha(grey500, SOFT_BG))
    }

    /** Radii in dp: theme `shape.borderRadius` = 8; Card = 2x; Label = 0.75x; Chip medium = 10. */
    object Radius {
        const val SHAPE = 8
        const val CARD = 16
        const val LABEL = 6
        const val CHIP = 10
    }

    /** Sizes in dp: MUI spacing unit 8; Button DIMENSIONS; mini nav item. */
    object Size {
        const val UNIT = 8
        const val SCREEN_PADDING = 16
        const val CARD_PADDING = 16
        const val BUTTON_SMALL = 30
        const val BUTTON_MEDIUM = 36
        const val BUTTON_LARGE = 48
        const val BUTTON_XLARGE = 56
        const val NAV_ITEM = 56
        const val NAV_ICON = 22
        const val LABEL_HEIGHT = 24
        const val INPUT_PAD_V = 16
        const val INPUT_PAD_H = 14
    }

    /** Elevation in dp standing in for customShadows.card (a soft shadow that is hard to see on dark surfaces). */
    const val CARD_ELEVATION_DP = 2

    /** Typography (typography.js): size in sp, weight, line height as a multiple of the font size. */
    class TextStyle(val sp: Float, val weight: Int, val lineHeight: Float)

    object Type {
        val h4 = TextStyle(20f, 700, 1.5f)
        val h5 = TextStyle(18f, 700, 1.5f)
        val h6 = TextStyle(17f, 600, 28f / 18f)
        val subtitle1 = TextStyle(16f, 600, 1.5f)
        val subtitle2 = TextStyle(14f, 600, 22f / 14f)
        val body1 = TextStyle(16f, 400, 1.5f)
        val body2 = TextStyle(14f, 400, 22f / 14f)
        val caption = TextStyle(12f, 400, 1.5f)
        val button = TextStyle(14f, 700, 24f / 14f)
        val label = TextStyle(12f, 700, 18f / 12f)

        /**
         * Web font is Estedad Variable. It ships only as WOFF2 (an ignored npm dependency), which Android cannot
         * load, so the app uses the system sans (Persian-capable) and maps the web weights onto it.
         */
        const val WEB_FONT = "Estedad Variable"

        /** True when [weight] can be applied exactly (variable weights need API 28). */
        fun supportsNumericWeight(sdk: Int) = sdk >= 28

        /** Below API 28 only normal/bold exist: semi-bold and heavier become bold. */
        fun fallbackBold(weight: Int) = weight >= 600
    }
}
