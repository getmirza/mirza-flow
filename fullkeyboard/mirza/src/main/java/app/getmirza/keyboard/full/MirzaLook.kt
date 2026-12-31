package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.menny.android.anysoftkeyboard.AnyApplication

/**
 * Key font size (spec م۸, ا۵ «کلید بزرگ»): a share of the theme's letter and label size, in per cent. It changes only
 * the size of the writing on the keys; the key height stays the height setting's (MirzaKeyboardHeight).
 */
object MirzaKeyFont {
    private const val PREF = "mirza_key_font_percent"
    const val SMALL = 85
    const val NORMAL = 100
    const val LARGE = 115 // reviewer, 26 Nov: at 125 % letters touched the corner hints
    val PERCENTS = listOf(SMALL, NORMAL, LARGE)

    fun percent(context: Context): Int = DirectBootAwareSharedPreferences.create(context).getInt(PREF, NORMAL)

    fun set(context: Context, percent: Int) {
        DirectBootAwareSharedPreferences.create(context).edit().putInt(PREF, percent).apply()
    }

    /** Reads the saved size into the engine; a key view made after this draws its letters at that size. */
    fun load(context: Context) {
        AnyKeyboardViewBase.sMirzaKeyTextScale = percent(context) / 100f
    }
}

/** High contrast (spec م۸, ا۵): black on white or white on black keys with a clear edge, and a matching top bar. */
object MirzaHighContrast {
    private const val PREF = "mirza_high_contrast"

    fun isOn(context: Context): Boolean = DirectBootAwareSharedPreferences.create(context).getBoolean(PREF, false)

    fun set(context: Context, on: Boolean) {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF, on).apply()
        MirzaLook.apply(context)
        MirzaKeyPreviewStyles.refresh(context)
    }
}

/** The keys' look: light or dark (the voice panel's «ظاهر کیبورد»), and high contrast or not. */
object MirzaLook {
    const val THEME_HIGH_CONTRAST_DARK = "f4b8c1d0-6a9e-4b3a-9d21-100000000003"
    const val THEME_HIGH_CONTRAST_LIGHT = "f4b8c1d0-6a9e-4b3a-9d21-100000000004"
    val THEMES = listOf(MirzaFullKeyboardApp.THEME_MIRZA_LIGHT, MirzaFullKeyboardApp.THEME_MIRZA_DARK, THEME_HIGH_CONTRAST_LIGHT, THEME_HIGH_CONTRAST_DARK)

    fun isHighContrastTheme(id: String) = id == THEME_HIGH_CONTRAST_LIGHT || id == THEME_HIGH_CONTRAST_DARK

    fun themeFor(dark: Boolean, highContrast: Boolean): String = when {
        highContrast && dark -> THEME_HIGH_CONTRAST_DARK
        highContrast -> THEME_HIGH_CONTRAST_LIGHT
        dark -> MirzaFullKeyboardApp.THEME_MIRZA_DARK
        else -> MirzaFullKeyboardApp.THEME_MIRZA_LIGHT
    }

    fun palette(context: Context): TopBarPalette {
        val dark = MirzaFullKeyboardApp.isDarkLook(context)
        return when {
            MirzaHighContrast.isOn(context) -> if (dark) TopBarPalette.HIGH_CONTRAST_DARK else TopBarPalette.HIGH_CONTRAST_LIGHT
            dark -> TopBarPalette.DARK
            else -> TopBarPalette.LIGHT
        }
    }

    /** Turns on the keys' theme for the phone's look and the high-contrast setting. */
    fun apply(context: Context) {
        AnyApplication.getKeyboardThemeFactory(context)
            .setAddOnEnabled(themeFor(MirzaFullKeyboardApp.isDarkLook(context), MirzaHighContrast.isOn(context)), true)
    }

    /** What a key view was made with; the service makes the view again at the next open when this changes. */
    fun key(context: Context): String = "${palette(context)}|${MirzaKeyFont.percent(context)}|${app.getmirza.qalam.AppLanguage.current}"
}
