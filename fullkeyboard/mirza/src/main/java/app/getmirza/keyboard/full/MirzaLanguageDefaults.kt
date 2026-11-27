package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.menny.android.anysoftkeyboard.AnyApplication

/**
 * The keyboard languages an install starts with (owner, 27 Nov): Persian and English on; Arabic offered in the
 * settings, off. Runs at every app start; each step is done once.
 */
object MirzaLanguageDefaults {
    /** Set once the first start has chosen and ordered the languages. */
    const val PREF_FIRST_SETUP = "mirza_full_keyboard_defaults_v2"
    /** Set once Arabic was switched off on an install made by a version that started with Arabic on. */
    const val PREF_ARABIC_OFF = "mirza_full_keyboard_arabic_off_v1"
    /** Set when the person uses a language switch in the settings: from then on the languages are theirs. */
    const val PREF_TOUCHED = "mirza_keyboard_languages_touched"

    private val ALL = listOf(MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID)

    fun apply(context: Context) {
        val sp = DirectBootAwareSharedPreferences.create(context)
        val first = !sp.getBoolean(PREF_FIRST_SETUP, false)
        if (!first && sp.getBoolean(PREF_ARABIC_OFF, false)) return
        val factory = AnyApplication.getKeyboardFactory(context)
        // Populate the add-on registry before ordering; setAddOnIdsOrder ignores unloaded IDs.
        factory.allAddOns
        if (first) {
            for (id in ALL) factory.setAddOnEnabled(id, id != MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID)
            // The engine loads its built-in English before the other packs: without an order English would be first.
            factory.setAddOnIdsOrder(ALL)
        } else if (!sp.getBoolean(PREF_TOUCHED, false) && factory.enabledIds.containsAll(ALL)) {
            // An earlier version's first start switched all three on, and they are still exactly so: nobody chose
            // Arabic. An install where the person switched a language off and on again before this version looks the
            // same and loses Arabic once too; they switch it on again in the settings and it stays.
            factory.setAddOnEnabled(MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID, false)
        }
        sp.edit().putBoolean(PREF_FIRST_SETUP, true).putBoolean(PREF_ARABIC_OFF, true).apply()
    }

    /** The person used a language switch in the settings. */
    fun touched(context: Context) {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF_TOUCHED, true).apply()
    }
}
