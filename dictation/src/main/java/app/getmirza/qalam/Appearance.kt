package app.getmirza.qalam

import android.app.Activity
import android.content.res.Configuration
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsetsController

/** What the user chose in the settings: follow the phone, or always light, or always dark. */
enum class AppearanceMode { SYSTEM, LIGHT, DARK }

/**
 * Light and dark look of the screens (the two palettes of the Mirza site). Every screen calls [apply] at the
 * start of onCreate, before it builds any view, and [changed] in onResume to rebuild itself when the choice
 * (or the phone's own setting) changed while it was in the background.
 */
object Appearance {
    /** Pure rule: which look a [mode] gives when the phone is (or is not) in night mode. */
    fun isDark(mode: AppearanceMode, systemNight: Boolean): Boolean = when (mode) {
        AppearanceMode.SYSTEM -> systemNight
        AppearanceMode.LIGHT -> false
        AppearanceMode.DARK -> true
    }

    fun resolve(activity: Activity): Boolean {
        val night = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        return isDark(Prefs(activity).appearance, night)
    }

    /** Sets the colours and the window theme (dialogs follow it). Call before super.onCreate. */
    fun apply(activity: Activity): Boolean {
        // The app's language and direction for this screen, before it builds anything.
        AppLanguage.applyTo(activity)
        val dark = resolve(activity)
        MirzaTokens.dark = dark
        activity.setTheme(if (dark) android.R.style.Theme_Material_NoActionBar else android.R.style.Theme_Material_Light_NoActionBar)
        return dark
    }

    /** True when the look chosen now differs from [appliedDark], the one the screen was built with. */
    fun changed(activity: Activity, appliedDark: Boolean) = resolve(activity) != appliedDark

    /** Dark icons on the status and navigation bars when the surface is light. */
    @Suppress("DEPRECATION")
    fun styleBars(window: Window, dark: Boolean) {
        // Cosmetic only: it must never be able to stop a screen from opening. The decor view is created first,
        // because the window has none yet when this is called at the start of onCreate.
        runCatching { styleBarsNow(window, dark) }
    }

    @Suppress("DEPRECATION")
    private fun styleBarsNow(window: Window, dark: Boolean) {
        window.decorView
        if (Build.VERSION.SDK_INT >= 30) {
            val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (dark) 0 else light, light)
        } else {
            var flags = window.decorView.systemUiVisibility
            val light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            flags = if (dark) flags and light.inv() else flags or light
            window.decorView.systemUiVisibility = flags
        }
    }
}
