package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.menny.android.anysoftkeyboard.AnyApplication

/** The keyboard languages a new install starts with. Runs at every app start; each step is done once. */
object MirzaLanguageDefaults {
    /** Set once the first start has chosen and ordered the languages. */
    const val PREF_FIRST_SETUP = "mirza_full_keyboard_defaults_v2"

    fun apply(context: Context) {
        val sp = DirectBootAwareSharedPreferences.create(context)
        if (sp.getBoolean(PREF_FIRST_SETUP, false)) return
        val factory = AnyApplication.getKeyboardFactory(context)
        // Populate the add-on registry before ordering; setAddOnIdsOrder ignores unloaded IDs.
        factory.allAddOns
        val defaultOrder = listOf(MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID)
        for (id in defaultOrder) factory.setAddOnEnabled(id, true)
        factory.setAddOnIdsOrder(defaultOrder)
        sp.edit().putBoolean(PREF_FIRST_SETUP, true).apply()
    }
}
