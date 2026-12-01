package app.getmirza.qalam

import kotlin.math.roundToInt

/**
 * Design tokens: the Mirza panel's palette (user-dashboard/src/theme) and the numbers of the app design
 * (docs/design/qalam-app.html, version 5, and the visual rules in REDESIGN_AUDIT §2).
 * Every screen takes its colours, sizes and text styles from here and nowhere else.
 * MirzaTokensTest compares the palette with the panel's theme-config.js when the panel sources are next to this repo.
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

    /** The five colours of the app icon, left to right; waves and progress bars use them. */
    val wave = listOf(c(0x075DF0), c(0x049AFD), c(0x14C5E4), c(0x09D0CB), c(0x13D8B8))

    /** The red of recording (the record button, the live dot). Red means "recording" or "error", nothing else. */
    val record = c(0xDC2626)

    /**
     * Dark or light surfaces. Set once per screen by [Appearance.apply] before the screen builds its views;
     * the keyboard and the bubble have their own theme and never read the surface colours below.
     */
    @Volatile var dark = false

    // Surfaces and text (the panel's palette.js): light values first, as light is what most phones show.
    val background get() = if (dark) grey900 else grey50
    val paper get() = if (dark) grey800 else white
    val neutral get() = if (dark) c(0x1A2332) else grey100
    val textPrimary get() = if (dark) white else grey800
    val textSecondary get() = if (dark) grey400 else grey600
    val textDisabled get() = if (dark) grey600 else grey400

    /**
     * The fill of a main button, a chosen chip and the play circle: the panel's navy ink. On dark surfaces navy
     * would vanish into the cards, so there it turns into a light fill with navy text.
     */
    val ink get() = if (dark) grey100 else grey800
    val inkPressed get() = if (dark) grey300 else grey900
    val onInk get() = if (dark) grey800 else white

    /**
     * The shade of a colour to use as text, icon or thin line on the current surface: the scale's light shade on dark,
     * its dark shade on light (its main shade for the brand blue, which is already strong enough).
     */
    object Accent {
        val primary get() = if (dark) MirzaTokens.primary.light else MirzaTokens.primary.main
        val success get() = if (dark) MirzaTokens.success.light else MirzaTokens.success.dark
        val warning get() = if (dark) MirzaTokens.warning.light else MirzaTokens.warning.dark
        val error get() = if (dark) MirzaTokens.error.light else MirzaTokens.error.main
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
    /** A field's outline. In dark a faint line vanished on the paper (owner, 1 Dec), so there it is solid. */
    val inputOutlined get() = if (dark) grey500 else alpha(grey500, 0.2f)
    /** An empty field's hint: light as before; in dark readable on the paper (owner, 1 Dec). */
    val inputHint get() = grey400
    val buttonOutlined get() = alpha(grey500, 0.32f)

    /** Soft label colours: the tone's text shade on a 16 % tint of its main shade. */
    class Soft(val text: Int, val background: Int)

    fun soft(tone: Tone) = when (tone) {
        Tone.ACTIVE -> Soft(if (dark) primary.light else primary.dark, alpha(primary.main, SOFT_BG))
        Tone.OK -> Soft(Accent.success, alpha(success.main, SOFT_BG))
        Tone.WARN -> Soft(Accent.warning, alpha(warning.main, SOFT_BG))
        Tone.ERROR -> Soft(Accent.error, alpha(error.main, SOFT_BG))
        Tone.MUTED -> Soft(textSecondary, neutral)
    }

    /** Radii in dp: controls 8, cards 16, labels 6. */
    object Radius {
        const val SHAPE = 8
        const val CARD = 16
        const val LABEL = 6
        const val CHIP = 8
    }

    /** Sizes in dp (REDESIGN_AUDIT §2.4). Everything is a multiple of 4, most of 8. */
    object Size {
        const val UNIT = 8
        const val SCREEN_PADDING = 16
        const val CARD_PADDING = 16
        const val CARD_GAP = 12
        const val HEADER = 56
        const val NAV_BAR = 64
        const val NAV_ICON = 24
        /** The red record button in the middle of the bottom menu, and how far it rises above the menu's top line. */
        const val RECORD_BUTTON = 56
        const val RECORD_BUTTON_RISE = 28
        const val LIST_ROW = 64
        const val CHIP = 24
        const val ICON_BUTTON = 40
        const val ICON = 24
        const val TILE = 40
        const val CONTROL = 56
        const val END_CONTROL = 72
        const val CONTROL_ROW = 120
        const val PLAYER = 72
        const val BUTTON_SMALL = 30
        const val BUTTON_MEDIUM = 36
        const val BUTTON_LARGE = 48
        const val BUTTON_XLARGE = 56
        const val LABEL_HEIGHT = 24
        const val INPUT_PAD_V = 12
        const val INPUT_PAD_H = 16
    }

    /** Elevation in dp standing in for the panel's soft card shadow. */
    const val CARD_ELEVATION_DP = 1

    /** Text style: size in sp, weight, line height as a multiple of the size. */
    class TextStyle(val sp: Float, val weight: Int, val lineHeight: Float)

    /** Type scale of the design (REDESIGN_AUDIT §2.5), set in Estedad (res/font). */
    object Type {
        val h4 = TextStyle(20f, 700, 30f / 20f)
        val h5 = TextStyle(18f, 700, 28f / 18f)
        val h6 = TextStyle(17f, 600, 26f / 17f)
        val subtitle1 = TextStyle(16f, 600, 24f / 16f)
        val subtitle2 = TextStyle(14f, 600, 22f / 14f)
        val body1 = TextStyle(16f, 400, 26f / 16f)
        val body2 = TextStyle(14f, 400, 22f / 14f)
        val caption = TextStyle(12f, 400, 18f / 12f)
        val navLabel = TextStyle(11f, 500, 16f / 11f)
        val button = TextStyle(14f, 700, 24f / 14f)
        val label = TextStyle(12f, 600, 18f / 12f)
        /** The words of a file: larger line height for long reading. */
        val reading = TextStyle(15f, 400, 30f / 15f)
        /** The recording timer. */
        val timer = TextStyle(32f, 600, 40f / 32f)
    }
}
