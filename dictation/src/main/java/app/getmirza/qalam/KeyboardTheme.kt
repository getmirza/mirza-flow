package app.getmirza.qalam

/**
 * The keyboard's colours. The panel must stand apart from the app behind it (owner, 22 Nov, after a dark keyboard
 * that looked like one more card of the app): KeyboardThemeTest checks the top line is clearly visible against the
 * keyboard and the app, the keys stand out from the panel, and the panel is not lighter than the app (owner: too light).
 */
internal enum class KeyboardTheme(
    val background: Int,
    val key: Int,
    val keyBorder: Int,
    val keyText: Int,
    val statusText: Int,
    val error: Int,
    /** The line on top of the panel. */
    val border: Int,
    /** What the app shows behind the keyboard: its page and its cards (MirzaTokens.background / paper). */
    val appBackground: Int,
    val appCard: Int,
) {
    // Gboard-like (owner, 22 Nov: 0.3.28's greys were too light in both modes). The keyboard is set apart by its
    // clear top line and keys that stand out from the panel, not by a bright panel.
    LIGHT(
        c(0xE8EAED), MirzaTokens.white, c(0xDADCE0), c(0x202124),
        MirzaTokens.grey700, MirzaTokens.error.dark, c(0x757B80),
        MirzaTokens.grey50, MirzaTokens.white,
    ),
    DARK(
        c(0x1A1C1E), c(0x3C4043), c(0x4A4E52), MirzaTokens.white,
        MirzaTokens.grey50, MirzaTokens.error.light, c(0x70757A),
        MirzaTokens.grey900, MirzaTokens.grey800,
    ),
    ;

    companion object {
        /** Thickness of the top line in dp: thin lines vanish on dense screens. */
        const val BORDER_DP = 2
    }
}

private fun c(hex: Long) = (0xFF000000L or hex).toInt()

/** The user's choice in the keyboard settings (owner, 22 Nov): follow the phone, or always light or dark. */
enum class KeyboardLook { PHONE, LIGHT, DARK }

internal fun keyboardTheme(look: KeyboardLook, phoneDark: Boolean): KeyboardTheme = when (look) {
    KeyboardLook.LIGHT -> KeyboardTheme.LIGHT
    KeyboardLook.DARK -> KeyboardTheme.DARK
    KeyboardLook.PHONE -> if (phoneDark) KeyboardTheme.DARK else KeyboardTheme.LIGHT
}

/** WCAG contrast ratio of two opaque colours (1 = same, 21 = black on white). */
internal fun contrast(a: Int, b: Int): Double {
    fun lum(c: Int): Double {
        fun ch(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else Math.pow((s + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 0xFF) + 0.7152 * ch((c shr 8) and 0xFF) + 0.0722 * ch(c and 0xFF)
    }
    val (hi, lo) = listOf(lum(a), lum(b)).sortedDescending()
    return (hi + 0.05) / (lo + 0.05)
}
