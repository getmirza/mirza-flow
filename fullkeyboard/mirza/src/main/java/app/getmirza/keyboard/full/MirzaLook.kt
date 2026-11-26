package app.getmirza.keyboard.full

import android.content.Context

// C3 stubs (tests first): replaced by the real code in the next commit.
object MirzaKeyFont {
    const val NORMAL = 100
    const val LARGE = 120
    fun set(context: Context, percent: Int) {}
}

object MirzaHighContrast {
    fun set(context: Context, on: Boolean) {}
}

object MirzaLook {
    val THEMES = listOf(MirzaFullKeyboardApp.THEME_MIRZA_LIGHT, MirzaFullKeyboardApp.THEME_MIRZA_DARK)
    fun isHighContrastTheme(id: String) = false
}
