package app.getmirza.qalam

/**
 * The keyboard's colours. The panel must stand apart from the app behind it (owner, 22 Nov, after a dark keyboard
 * that looked like one more card of the app): KeyboardThemeTest measures the contrast against the app's background
 * and its cards in both modes, and that the top line is clearly visible.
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
    LIGHT(
        MirzaTokens.grey300, MirzaTokens.white, MirzaTokens.grey400, MirzaTokens.grey800,
        MirzaTokens.grey700, MirzaTokens.error.dark, MirzaTokens.grey500,
        MirzaTokens.grey50, MirzaTokens.white,
    ),
    DARK(
        MirzaTokens.grey600, MirzaTokens.grey800, MirzaTokens.grey500, MirzaTokens.white,
        MirzaTokens.grey50, MirzaTokens.error.light, MirzaTokens.grey300,
        MirzaTokens.grey900, MirzaTokens.grey800,
    ),
    ;

    companion object {
        /** Thickness of the top line in dp: thin lines vanish on dense screens. */
        const val BORDER_DP = 2
    }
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
