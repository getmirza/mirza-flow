package app.getmirza.keyboard.full

import android.content.Context
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR

/**
 * The settings snapshot of the detailed trace (docs/KEYBOARD_TRACE_V2_2026-12.md, section h): fixed words, numbers and
 * switches only, each key on the allow-list [app.getmirza.qalam.TraceEnvRules.SETTINGS]. No text, no account, no secret.
 * A setting that cannot be read is left out.
 */
object MirzaTraceSettings {
    fun snapshot(context: Context): Map<String, Any> {
        val out = LinkedHashMap<String, Any>()
        runCatching { out["layout"] = if (MirzaPersianLayout.isFull(context)) "persian_full" else "persian_split" }
        runCatching { out["theme"] = app.getmirza.qalam.Prefs(context).keyboardLook.name.lowercase() }
        runCatching { out["dark"] = MirzaFullKeyboardApp.isDarkLook(context) }
        runCatching { out["digits"] = MirzaLetterDigits.choice.name.lowercase() }
        runCatching { out["key_font"] = MirzaKeyFont.percent(context) }
        runCatching { out["number_row"] = MirzaNumberRow.isOn(context) }
        runCatching { out["borders"] = MirzaKeyBorders.isOn(context) }
        runCatching { out["preview_shape"] = MirzaPreviewShape.get(context).name }
        runCatching { out["offline_model"] = app.getmirza.qalam.Prefs(context).useOfflineModel }
        runCatching {
            val prefs = AnyApplication.prefs(context)
            out["height"] = prefs.getInteger(AskR.string.settings_key_zoom_percent_in_portrait, AskR.integer.settings_default_zoom_percent_in_portrait).get()
            out["vibrate_ms"] = prefs.getInteger(AskR.string.settings_key_vibrate_on_key_press_duration_int, AskR.integer.settings_default_vibrate_on_key_press_duration_int).get()
            out["sound"] = prefs.getBoolean(AskR.string.settings_key_sound_on, AskR.bool.settings_default_sound_on).get()
            out["swipe"] = prefs.getBoolean(AskR.string.settings_key_gesture_typing, AskR.bool.settings_default_gesture_typing).get()
            out["suggestions"] = prefs.getBoolean(AskR.string.settings_key_show_suggestions, AskR.bool.settings_default_show_suggestions).get()
        }
        runCatching {
            val ids = AnyApplication.getKeyboardFactory(context).enabledIds
            val codes = listOf(
                MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID to "ar", MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID to "en",
                MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID to "fa",
            ).filter { it.first in ids }.map { it.second }
            if (codes.isNotEmpty()) out["langs"] = codes.joinToString("-")
        }
        return out
    }
}
