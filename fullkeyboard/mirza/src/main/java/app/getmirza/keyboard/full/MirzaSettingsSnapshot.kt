package app.getmirza.keyboard.full

import android.content.Context
import android.content.SharedPreferences
import app.getmirza.qalam.KeyboardLook
import app.getmirza.qalam.Prefs
import com.anysoftkeyboard.nextword.R as NextWordR
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR
import java.util.Locale

/**
 * The keyboard settings that live on the account ([MirzaSettingsSync]; owner, 22 Dec 2026): how the keys are laid
 * out, their sizes and look, the typing switches and the languages. Each is read and set through the same code the
 * settings pages use, so the keys follow at once.
 *
 * Left on this phone, on purpose:
 * - anything the person wrote or the keyboard learned: typed text, the personal dictionary, learned words and next
 *   words, «لحن‌یاد», saved texts, the clipboard and its history, the digits learned per app, «آمار من»;
 * - contacts, and the switch that reads their names (Android's permission is given per phone);
 * - the sign-in itself (tokens, keys);
 * - choices that are a consent on this phone: sending usage and quality counts, word reports, private mode;
 * - the clipboard-history switch and the two pin-sync switches: they decide whether copied text is kept on this
 *   phone and sent to the account, so another phone's choice must not turn them on here;
 * - what depends on files on this phone: the offline dictation engine and the downloaded models.
 */
object MirzaSettingsSnapshot {
    const val SPACE_SLIDE = "space_slide"
    const val PERSIAN_FULL = "persian_full"
    const val KEY_BORDERS = "key_borders"
    const val SYMBOLS_LAYOUT = "symbols_layout"
    const val SYMBOLS_CUSTOM = "symbols_custom"
    const val DIGITS = "digits"
    const val NUMBER_PAGE = "number_page"
    const val DELETE_SPEED = "delete_speed"
    const val PREVIEW_HOLD = "preview_hold"
    const val KEY_PREVIEW = "key_preview"
    const val HEIGHT = "height"
    const val KEY_FONT = "key_font"
    const val HIGH_CONTRAST = "high_contrast"
    const val LOOK = "look"
    const val VIBRATION = "vibration"
    const val SOUND = "sound"
    const val SWIPE = "swipe"
    const val SUGGESTIONS = "suggestions"
    const val AUTO_CORRECT = "auto_correct"
    const val OCCASIONS = "occasions"
    const val DICTATION_TIDY = "dictation_tidy"
    const val LANGUAGES = "languages"
    /** The answer to the first run's layout question; [NOT_ASKED] until it is answered. */
    const val FROM_KEYBOARD = "from_keyboard"
    const val NOT_ASKED = "none"

    /** What is watched in the app's own store, by its key there: the two dictation settings, and whose account it is (a sign-in). */
    private val FLOW_KEYS = setOf("keyboard_look", "cleanup", "user_id")

    private fun name(value: Enum<*>) = value.name.lowercase(Locale.ROOT)
    private inline fun <reified E : Enum<E>> named(value: Any): E? = (value as? String)?.let { s -> enumValues<E>().firstOrNull { name(it) == s } }

    private fun languages(context: Context): List<String> {
        val factory = AnyApplication.getKeyboardFactory(context)
        val present = factory.allAddOns.map { it.id }.toSet() // load the add-on list before reading which ones are on
        return MirzaLanguages.ALL.map { it.id }.filter { it in present }
    }

    fun read(context: Context): Map<String, Any> {
        val prefs = AnyApplication.prefs(context)
        val flow = Prefs(context)
        val factory = AnyApplication.getKeyboardFactory(context)
        return mapOf(
            SPACE_SLIDE to MirzaSpaceLanguage.isOn(context),
            PERSIAN_FULL to MirzaPersianLayout.isFull(context),
            KEY_BORDERS to MirzaKeyBorders.isOn(context),
            SYMBOLS_LAYOUT to name(MirzaSymbolsLayout.get(context)),
            SYMBOLS_CUSTOM to MirzaSymbolsLayout.custom(context),
            DIGITS to name(MirzaLetterDigits.choice),
            NUMBER_PAGE to MirzaNumberPage.isOn(context),
            DELETE_SPEED to MirzaDeleteSpeed.stop,
            PREVIEW_HOLD to MirzaPreviewHold.get(context),
            KEY_PREVIEW to prefs.getBoolean(AskR.string.settings_key_key_press_shows_preview_popup, AskR.bool.settings_default_key_press_shows_preview_popup).get(),
            HEIGHT to MirzaKeyboardHeight.PERCENTS[MirzaKeyboardHeight.indexOf(prefs.getInteger(AskR.string.settings_key_zoom_percent_in_portrait, AskR.integer.settings_default_zoom_percent_in_portrait).get())],
            KEY_FONT to MirzaKeyFont.percent(context),
            HIGH_CONTRAST to MirzaHighContrast.isOn(context),
            LOOK to name(flow.keyboardLook),
            VIBRATION to (prefs.getInteger(AskR.string.settings_key_vibrate_on_key_press_duration_int, AskR.integer.settings_default_vibrate_on_key_press_duration_int).get() > 0),
            SOUND to prefs.getBoolean(AskR.string.settings_key_sound_on, AskR.bool.settings_default_sound_on).get(),
            SWIPE to prefs.getBoolean(AskR.string.settings_key_gesture_typing, AskR.bool.settings_default_gesture_typing).get(),
            SUGGESTIONS to prefs.getBoolean(AskR.string.settings_key_show_suggestions, AskR.bool.settings_default_show_suggestions).get(),
            AUTO_CORRECT to MirzaAutoCorrect.isOn(prefs.getString(NextWordR.string.settings_key_auto_pick_suggestion_aggressiveness, NextWordR.string.settings_default_auto_pick_suggestion_aggressiveness).get()),
            OCCASIONS to MirzaOccasions.isOn(context),
            DICTATION_TIDY to flow.cleanupEnabled,
            LANGUAGES to languages(context).filter { factory.isAddOnEnabled(it) },
            FROM_KEYBOARD to (MirzaPreviousKeyboard.choice(context)?.let(::name) ?: NOT_ASKED),
        )
    }

    /**
     * Sets what [settings] holds, where it is a setting this version keeps, has a value this version allows, and
     * differs from what is set now; anything else in it is passed over. How many settings changed.
     */
    fun apply(context: Context, settings: Map<String, Any>): Int {
        val prefs = AnyApplication.prefs(context)
        val flow = Prefs(context)
        val now = read(context)
        var changed = 0
        fun <T : Any> set(key: String, parse: (Any) -> T?, put: (T) -> Unit) {
            val value = settings[key]?.let(parse) ?: return
            if (value == now[key]) return
            put(value)
            changed++
        }
        val switch = { value: Any -> value as? Boolean }
        fun oneOf(allowed: List<Int>) = { value: Any -> (value as? Int)?.takeIf { it in allowed } }

        set(SPACE_SLIDE, switch) { MirzaSpaceLanguage.set(context, it) }
        set(PERSIAN_FULL, switch) { MirzaPersianLayout.set(context, it) }
        set(KEY_BORDERS, switch) { MirzaKeyBorders.set(context, it) }
        set(SYMBOLS_LAYOUT, { v -> named<MirzaSymbolsLayout.Choice>(v)?.let(::name) }) { MirzaSymbolsLayout.set(context, named<MirzaSymbolsLayout.Choice>(it)!!) }
        set(SYMBOLS_CUSTOM, { v -> (v as? List<*>)?.filterIsInstance<String>()?.takeIf { it.size == 4 } }) { MirzaSymbolsLayout.setCustom(context, it) }
        set(DIGITS, { v -> named<MirzaLetterDigits.Choice>(v)?.let(::name) }) { MirzaLetterDigits.set(context, named<MirzaLetterDigits.Choice>(it)!!) }
        set(NUMBER_PAGE, switch) { MirzaNumberPage.set(context, it) }
        set(DELETE_SPEED, oneOf((0 until MirzaDeleteSpeed.STOPS).toList())) { MirzaDeleteSpeed.set(context, it) }
        set(PREVIEW_HOLD, { v -> (v as? Int)?.takeIf { it == MirzaPreviewHold.allowed(it) } }) { MirzaPreviewHold.set(context, it) }
        set(KEY_PREVIEW, switch) { prefs.getBoolean(AskR.string.settings_key_key_press_shows_preview_popup, AskR.bool.settings_default_key_press_shows_preview_popup).set(it) }
        set(HEIGHT, oneOf(MirzaKeyboardHeight.PERCENTS)) { prefs.getInteger(AskR.string.settings_key_zoom_percent_in_portrait, AskR.integer.settings_default_zoom_percent_in_portrait).set(it) }
        set(KEY_FONT, oneOf(MirzaKeyFont.PERCENTS)) { MirzaKeyFont.set(context, it); MirzaKeyFont.load(context) }
        set(HIGH_CONTRAST, switch) { MirzaHighContrast.set(context, it) }
        set(LOOK, { v -> named<KeyboardLook>(v)?.let(::name) }) { flow.keyboardLook = named<KeyboardLook>(it)!!; MirzaLook.apply(context) }
        set(VIBRATION, switch) { prefs.getInteger(AskR.string.settings_key_vibrate_on_key_press_duration_int, AskR.integer.settings_default_vibrate_on_key_press_duration_int).set(if (it) MirzaKeysSettings.VIBRATION_MS else 0) }
        set(SOUND, switch) { prefs.getBoolean(AskR.string.settings_key_sound_on, AskR.bool.settings_default_sound_on).set(it) }
        set(SWIPE, switch) { prefs.getBoolean(AskR.string.settings_key_gesture_typing, AskR.bool.settings_default_gesture_typing).set(it) }
        set(SUGGESTIONS, switch) { prefs.getBoolean(AskR.string.settings_key_show_suggestions, AskR.bool.settings_default_show_suggestions).set(it) }
        set(AUTO_CORRECT, switch) { prefs.getString(NextWordR.string.settings_key_auto_pick_suggestion_aggressiveness, NextWordR.string.settings_default_auto_pick_suggestion_aggressiveness).set(MirzaAutoCorrect.valueFor(it)) }
        set(OCCASIONS, switch) { MirzaOccasions.set(context, it) }
        set(DICTATION_TIDY, switch) { flow.cleanupEnabled = it }
        // Only languages this build has; never none (the keys would have nothing to show).
        val here = languages(context)
        set(LANGUAGES, { v -> (v as? List<*>)?.let { wanted -> here.filter { it in wanted } }?.takeIf { it.isNotEmpty() } }) { wanted ->
            val factory = AnyApplication.getKeyboardFactory(context)
            // On before off: at no moment is no language on.
            for (id in here.sortedBy { it !in wanted }) {
                val on = id in wanted
                if (factory.isAddOnEnabled(id) == on) continue
                factory.setAddOnEnabled(id, on)
                MirzaLanguages.code(id)?.let { code ->
                    if (on) MirzaVoices.of(code).switchedOn(context, "account_settings")
                    else Thread({ runCatching { MirzaVoices.release(context, code) } }, "mirza-voice-release").start()
                }
                MirzaLanguageDicts.forKeyboard(id)?.let { if (on) MirzaLanguageDicts.request(context, it) else MirzaLanguageDicts.release(context, it) }
            }
        }
        set(FROM_KEYBOARD, { v -> named<MirzaPreviousKeyboard.Origin>(v)?.let(::name) }) { MirzaPreviousKeyboard.answer(context, named<MirzaPreviousKeyboard.Origin>(it)!!) }
        return changed
    }

    /**
     * Tells [onChange] when a setting may have been written, by any page. The answer must be kept by the caller:
     * Android holds these listeners weakly.
     */
    fun listen(context: Context, onChange: () -> Unit): List<SharedPreferences.OnSharedPreferenceChangeListener> {
        val keys = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> onChange() }
        // The app's own store also holds the session, written often: only these count.
        val flow = SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key in FLOW_KEYS) onChange() }
        DirectBootAwareSharedPreferences.create(context).registerOnSharedPreferenceChangeListener(keys)
        context.getSharedPreferences("mirza_flow", Context.MODE_PRIVATE).registerOnSharedPreferenceChangeListener(flow)
        return listOf(keys, flow)
    }
}
