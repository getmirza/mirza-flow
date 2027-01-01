package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import java.util.Locale
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.dp
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.SettingsSection
import app.getmirza.qalam.card
import app.getmirza.qalam.segmented
import app.getmirza.qalam.pressable
import app.getmirza.qalam.IconView
import app.getmirza.qalam.Icon
import app.getmirza.qalam.text
import app.getmirza.qalam.textButton
import app.getmirza.qalam.tr
import app.getmirza.qalam.styleMirza
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR
import com.anysoftkeyboard.nextword.R as NextWordR

/** Persian alphabet order for sorting names; a space or other character sorts before the letters. */
object PersianOrder : Comparator<String> {
    private const val LETTERS = "آابپتثجچحخدذرزژسشصضطظعغفقکگلمنوهی"
    override fun compare(a: String, b: String): Int {
        for (i in 0 until minOf(a.length, b.length)) {
            val d = LETTERS.indexOf(a[i]) - LETTERS.indexOf(b[i])
            if (d != 0) return d
        }
        return a.length - b.length
    }
}

/** Keyboard languages the person can switch on and off in Mirza's settings (owner, 24 Nov). */
object MirzaLanguages {
    data class Language(val id: String, val name: String, val englishName: String)

    /** Persian, English and Arabic stay on top; the others follow, sorted by their Persian name (owner, 14 Dec 2026). */
    private val FIRST = listOf(
        Language(MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, "فارسی", "Persian"),
        Language(MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, "انگلیسی", "English"),
        Language(MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID, "عربی", "Arabic"),
    )

    private val OTHERS = listOf(
        Language(MirzaFullKeyboardApp.TURKISH_KEYBOARD_ID, "ترکی استانبولی", "Turkish"),
        Language(MirzaFullKeyboardApp.GERMAN_KEYBOARD_ID, "آلمانی", "German"),
        Language(MirzaFullKeyboardApp.FRENCH_KEYBOARD_ID, "فرانسوی", "French"),
        Language(MirzaFullKeyboardApp.RUSSIAN_KEYBOARD_ID, "روسی", "Russian"),
        Language(MirzaFullKeyboardApp.AZERBAIJANI_KEYBOARD_ID, "ترکی آذربایجانی", "Azerbaijani"),
        Language(MirzaFullKeyboardApp.URDU_KEYBOARD_ID, "اردو", "Urdu"),
        Language(MirzaFullKeyboardApp.PASHTO_KEYBOARD_ID, "پشتو", "Pashto"),
        Language(MirzaFullKeyboardApp.SORANI_KEYBOARD_ID, "کردی سورانی", "Kurdish (Sorani)"),
        Language(MirzaFullKeyboardApp.SPANISH_KEYBOARD_ID, "اسپانیایی", "Spanish"),
        Language(MirzaFullKeyboardApp.ITALIAN_KEYBOARD_ID, "ایتالیایی", "Italian"),
        Language(MirzaFullKeyboardApp.PORTUGUESE_KEYBOARD_ID, "پرتغالی", "Portuguese"),
        Language(MirzaFullKeyboardApp.DUTCH_KEYBOARD_ID, "هلندی", "Dutch"),
        Language(MirzaFullKeyboardApp.POLISH_KEYBOARD_ID, "لهستانی", "Polish"),
        Language(MirzaFullKeyboardApp.UKRAINIAN_KEYBOARD_ID, "اوکراینی", "Ukrainian"),
        Language(MirzaFullKeyboardApp.HINDI_KEYBOARD_ID, "هندی", "Hindi"),
        Language(MirzaFullKeyboardApp.INDONESIAN_KEYBOARD_ID, "اندونزیایی", "Indonesian"),
        Language(MirzaFullKeyboardApp.SWEDISH_KEYBOARD_ID, "سوئدی", "Swedish"),
        Language(MirzaFullKeyboardApp.ROMANIAN_KEYBOARD_ID, "رومانیایی", "Romanian"),
        Language(MirzaFullKeyboardApp.CZECH_KEYBOARD_ID, "چکی", "Czech"),
        Language(MirzaFullKeyboardApp.GREEK_KEYBOARD_ID, "یونانی", "Greek"),
        Language(MirzaFullKeyboardApp.HEBREW_KEYBOARD_ID, "عبری", "Hebrew"),
        // new-language: add above this line (addons/scripts/new_language.py)
    )

    val ALL: List<Language> = FIRST + OTHERS.sortedWith(compareBy(PersianOrder) { it.name })

    /** The «زبان‌ها» row's caption: the languages that are on, in the settings' order (owner, 26 Nov). */
    fun summary(enabled: Collection<String>): String {
        val on = ALL.filter { it.id in enabled }
        return tr(on.joinToString("، ") { it.name }, on.joinToString(", ") { it.englishName })
    }

    /** The language code of a keyboard ("tr"). */
    fun code(id: String): String? = when (id) {
        MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID -> "fa"
        MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID -> "en"
        MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID -> "ar"
        else -> MirzaLanguageDicts.forKeyboard(id)?.locale
    }

    /** The codes of the languages that are on, in the settings' order. */
    fun enabledCodes(context: Context): List<String> =
        AnyApplication.getKeyboardFactory(context).enabledIds.toSet().let { on -> ALL.filter { it.id in on }.mapNotNull { code(it.id) } }

    fun ofCode(code: String): Language? = ALL.firstOrNull { code(it.id) == code }

    /** The last language that is on cannot be switched off: the keys would have nothing to show. */
    fun canTurnOff(id: String, enabled: Collection<String>) = id !in enabled || ALL.count { it.id in enabled } > 1
}

/** The short line under a language's switch while its word list is on the way (owner, 13 Dec 2026). */
object MirzaLanguageDictStatus {
    /** The line for [state]; null when nothing is to be said (the language is off, or no download was asked yet). */
    fun text(state: MirzaLanguageDicts.State, on: Boolean): String? = when {
        !on -> null
        state == MirzaLanguageDicts.State.DOWNLOADING -> tr("در حال دریافت واژه‌نامه… (تایپ از همین حالا کار می‌کند)", "Downloading the dictionary… (typing already works)")
        state == MirzaLanguageDicts.State.READY -> tr("واژه‌نامه آماده است", "Dictionary ready")
        state == MirzaLanguageDicts.State.FAILED -> tr("واژه‌نامه دریافت نشد؛ تایپ بدون پیشنهاد کار می‌کند. تلاش دوباره", "Dictionary not downloaded; typing works without suggestions. Try again")
        else -> null
    }

    fun show(context: Context, row: ToggleRow, entry: MirzaLanguageDicts.Entry, on: () -> Boolean) {
        val state = MirzaLanguageDicts.state(context, entry)
        row.setCaption(text(state, on()), if (on() && state == MirzaLanguageDicts.State.FAILED) ({ MirzaLanguageDicts.request(context, entry) }) else null)
    }
}

/** The line about the offline speech model under a language that is on (owner, 31 Dec 2026); a tap downloads it. */
class MirzaLanguageVoiceRow(private val activity: Activity, private val language: String, private val on: () -> Boolean) {
    private val voice = MirzaVoices.of(language)
    val view = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply {
        setPadding(0, 0, 0, activity.dp(12))
        minimumHeight = activity.dp(40)
    }

    fun refresh() {
        view.visibility = if (on()) View.VISIBLE else View.GONE
        if (!on()) return
        val supported = voice.supported()
        val ready = supported && voice.ready(activity)
        val running = if (supported && !ready) voice.running(activity) else null
        view.text = text(supported, ready, running != null, running?.fraction?.let { (it * 100f).toInt().coerceIn(0, 100) },
            if (supported) voice.error(activity) else null, voice.wanted(activity), if (supported && !ready) voice.mb(activity) else 0,
            waitsForWifi = voice.waitsForWifi(activity) && MirzaEnglishOffer.metered(activity))
        val tap = supported && !ready && running == null
        view.setTextColor(if (tap) MirzaTokens.Accent.primary else MirzaTokens.textSecondary)
        view.setOnClickListener(if (tap) View.OnClickListener { voice.download(activity, wifiOnly = false, surface = "languages"); refresh() } else null)
        view.isClickable = tap
    }

    companion object {
        fun text(supported: Boolean, ready: Boolean, downloading: Boolean, percent: Int?, error: String?, wanted: Boolean, mb: Int, waitsForWifi: Boolean = false): String = app.getmirza.qalam.Dates.persianDigits(when {
            !supported -> tr("مدل صوتی این زبان برای این گوشی نیست.", "There is no voice model of this language for this phone.")
            ready -> tr("مدل صوتی آماده است؛ بدون اینترنت دیکته کنید.", "Voice model ready; dictate without internet.")
            downloading -> if (percent == null) tr("در حال دانلود مدل صوتی…", "Downloading the voice model…") else tr("دانلود مدل صوتی: $percent٪", "Voice model: $percent%")
            error != null -> tr("مدل صوتی دانلود نشد: $error تلاش دوباره", "Voice model not downloaded: $error Try again")
            waitsForWifi -> tr("مدل صوتی ($mb مگابایت) با وای‌فای دانلود می‌شود؛ برای دانلود الان بزنید", "The voice model ($mb MB) downloads on Wi-Fi; tap to download now")
            wanted -> tr("مدل صوتی در صف دانلود است…", "The voice model is queued…")
            else -> tr("دانلود مدل صوتی برای دیکته‌ی بدون اینترنت ($mb مگابایت)", "Download the voice model to dictate without internet ($mb MB)")
        })
    }
}

/**
 * Languages shown as «به‌زودی» to measure demand before building them (owner, 24 Nov: Persian first; add the other
 * choices but watch whether anyone taps them). A tap only sends [EVENT] with the language code; nothing is installed.
 * Compare the taps with the settings page views (screen "keyboard_app_settings") in Rybbit.
 */
object MirzaRequestedLanguages {
    const val EVENT = "keyboard_language_request"

    /** Empty since 14 Dec 2026 (Urdu, Pashto, Kurdish Sorani became real packs); settings hides the section while it is empty. */
    val ALL: List<Pair<String, String>> = emptyList()

    /** The event's properties: only the language code. */
    fun props(code: String): Map<String, Any?> = mapOf("language" to code)
}

/**
 * Smart first-install defaults (owner, 6 Dec 2026):
 * - If Gboard was the active default IME at install time -> GOOGLE preset (even on a Samsung phone).
 * - Else if the phone is a Samsung device -> SAMSUNG preset.
 * - Else (Xiaomi, Pixel, etc.) -> GOOGLE preset.
 *
 * Resolved and persisted ONCE on first run so switching the default IME to Mirza never flips the preset later.
 */
object MirzaKeyboardProfile {
    enum class Preset { SAMSUNG, GOOGLE }

    private const val PREF = "mirza_detected_preset"

    fun detect(defaultIme: String?, manufacturer: String?, brand: String?, ownPackage: String? = null): Preset {
        val ime = defaultIme.orEmpty().lowercase(Locale.ROOT)
        // Upgrade from an older Mirza version where Mirza is already active: preserve previous Samsung-style behavior.
        if (!ownPackage.isNullOrBlank() && ime.startsWith(ownPackage.lowercase(Locale.ROOT) + "/")) {
            return Preset.SAMSUNG
        }
        if ("com.google.android.inputmethod" in ime) return Preset.GOOGLE
        val isSamsung = manufacturer.equals("samsung", ignoreCase = true) ||
            brand.equals("samsung", ignoreCase = true)
        return if (isSamsung) Preset.SAMSUNG else Preset.GOOGLE
    }

    fun resolve(context: Context): Preset {
        val sp = DirectBootAwareSharedPreferences.create(context)
        val saved = sp.getString(PREF, null)
        Preset.entries.firstOrNull { it.name == saved }?.let { return it }
        val isUpgrade = runCatching {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            info.firstInstallTime > 0 && info.lastUpdateTime > info.firstInstallTime
        }.getOrDefault(false)
        val detected = if (isUpgrade) {
            Preset.SAMSUNG
        } else {
            val defaultIme = runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
            }.getOrNull()
            detect(defaultIme, Build.MANUFACTURER, Build.BRAND, context.packageName)
        }
        sp.edit().putString(PREF, detected.name).apply()
        return detected
    }

    /**
     * Layout templates (owner, 13 Dec 2026, card «چیدمان از روی کیبورد قبلی»): one tap sets the three layout settings
     * below like a known keyboard. Apple: all letters, the language key and boxed keys, as on the iPhone's Persian keys.
     * Owner, 21 Dec 2026: while the three settings are the Apple template the letters are also in the iPhone's order
     * ([MirzaPersianLayout.resource]); the Google template and «سفارشی» with all letters keep Gboard's order.
     * Changing any one of the three afterwards makes the picker show «سفارشی»; each setting keeps its own saved value.
     */
    enum class Template(val spaceSlide: Boolean, val fullPersian: Boolean, val borders: Boolean) {
        SAMSUNG(spaceSlide = true, fullPersian = false, borders = true),
        GOOGLE(spaceSlide = false, fullPersian = true, borders = false),
        APPLE(spaceSlide = false, fullPersian = true, borders = true),
    }

    /** The template the three settings match now, or null for «سفارشی». */
    fun currentTemplate(context: Context): Template? = Template.entries.firstOrNull {
        it.spaceSlide == MirzaSpaceLanguage.isOn(context) &&
            it.fullPersian == MirzaPersianLayout.isFull(context) &&
            it.borders == MirzaKeyBorders.isOn(context)
    }

    fun applyTemplate(context: Context, template: Template) {
        MirzaSpaceLanguage.set(context, template.spaceSlide)
        MirzaPersianLayout.set(context, template.fullPersian)
        MirzaKeyBorders.set(context, template.borders)
    }

    /**
     * Soft, Samsung-like shift and half-space icons (owner, 19 Dec 2026): on while the three layout settings match the
     * Samsung template, off for any other template and for «سفارشی».
     * The touched-letter box follows the template too (owner, 21 Dec 2026): [MirzaKeyPreviewStyles].
     */
    fun refreshSoftIcons(context: Context) {
        val samsung = currentTemplate(context) == Template.SAMSUNG
        com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaSoftIcons = samsung
        com.anysoftkeyboard.keyboards.AnyKeyboard.sMirzaDropApostrophe = samsung
        MirzaKeyPreviewStyles.refresh(context)
    }

    internal fun setForTests(context: Context, preset: Preset?) {
        val ed = DirectBootAwareSharedPreferences.create(context).edit()
        if (preset == null) ed.remove(PREF) else ed.putString(PREF, preset.name)
        ed.apply()
    }
}

/**
 * Language switching mode (owner, 6 Dec 2026):
 * - Samsung preset (on = true): slide space bar to switch language, hide the globe key (wider space bar).
 * - Google preset (on = false): show the globe key to switch language, slide space bar to move the cursor.
 * [MirzaSpaceLanguageSlide] reads [on].
 */
object MirzaSpaceLanguage {
    private const val PREF = "mirza_space_language"

    /** The setting as last read or set: read on the touch path, so kept in memory. */
    @Volatile
    var on = true
        private set

    fun isOn(context: Context): Boolean {
        val sp = DirectBootAwareSharedPreferences.create(context)
        if (sp.contains(PREF)) return sp.getBoolean(PREF, true)
        return MirzaKeyboardProfile.resolve(context) == MirzaKeyboardProfile.Preset.SAMSUNG
    }

    private fun syncHideLanguageKey(context: Context, hide: Boolean) {
        val pref = AnyApplication.prefs(context).getBoolean(
            AskR.string.settings_key_always_hide_language_key,
            AskR.bool.settings_default_always_hide_language_key,
        )
        if (pref.get() != hide) pref.set(hide)
    }

    /** Reads the saved value (or detected preset default) at start-up. */
    fun load(context: Context) {
        val value = isOn(context)
        on = value
        AnyKeyboardViewBase.sMirzaShowSpaceLanguageArrows = value
        syncHideLanguageKey(context, value)
        com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId = MirzaPersianLayout.resource()
    }

    fun set(context: Context, on: Boolean) {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF, on).apply()
        this.on = on
        AnyKeyboardViewBase.sMirzaShowSpaceLanguageArrows = on
        syncHideLanguageKey(context, on)
        MirzaPersianLayout.refreshResource(context)
        MirzaKeyboardProfile.refreshSoftIcons(context)
    }
}

/**
 * Persian letter layout (owner, 6 Dec 2026):
 * - Samsung preset (full = false): 5 rarer letters (غ ذ ژ ظ ض) on Shift / long-press (10 wide keys per row).
 * - Google preset (full = true): all 32 Persian letters visible on the main screen with no Shift key.
 * - Apple template: all 32 letters in the iPhone's order ([resource]).
 */
object MirzaPersianLayout {
    private const val PREF = "mirza_persian_full_layout"

    @Volatile
    var full = false
        private set

    fun isFull(context: Context): Boolean {
        val sp = DirectBootAwareSharedPreferences.create(context)
        if (sp.contains(PREF)) return sp.getBoolean(PREF, false)
        return MirzaKeyboardProfile.resolve(context) == MirzaKeyboardProfile.Preset.GOOGLE
    }

    /**
     * The layout file the engine loads in place of the Shift layout, or 0 for the Shift layout (owner, 21 Dec 2026):
     * the iPhone's rows while the three layout settings are the Apple template, Gboard's rows for any other choice
     * with all letters. Reads the three settings as last loaded or set.
     */
    fun resource(): Int = when {
        !full -> 0
        MirzaSpaceLanguage.on == MirzaKeyboardProfile.Template.APPLE.spaceSlide &&
            MirzaKeyBorders.on == MirzaKeyboardProfile.Template.APPLE.borders -> app.getmirza.keyboard.R.xml.persian_qwerty_apple
        else -> app.getmirza.keyboard.R.xml.persian_qwerty_full
    }

    fun load(context: Context) {
        full = isFull(context)
        com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId = resource()
    }

    /**
     * Points the engine at [resource] after one of the three layout settings changed; when the file is another one,
     * the made keyboards are dropped so the letters change at once.
     */
    fun refreshResource(context: Context) {
        val resource = resource()
        if (resource == com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId) return
        com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId = resource
        // Trigger keyboard cache rebuild so the Persian layout updates immediately.
        AnyApplication.getTopRowFactory(context).setAddOnEnabled(
            MirzaNumberRow.topRowFor(MirzaNumberRow.isOn(context)),
            true,
        )
    }

    fun set(context: Context, full: Boolean) {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF, full).apply()
        this.full = full
        refreshResource(context)
        MirzaKeyboardProfile.refreshSoftIcons(context)
    }
}

/**
 * Key borders around letter keys (owner, 6 Dec 2026):
 * - Samsung preset (on = true): show button boxes around letters.
 * - Google preset (on = false): borderless letters (Space, Enter and pressed state keep their pill/highlight).
 */
object MirzaKeyBorders {
    private const val PREF = "mirza_key_borders"

    @Volatile
    var on = true
        private set

    fun isOn(context: Context): Boolean {
        val sp = DirectBootAwareSharedPreferences.create(context)
        if (sp.contains(PREF)) return sp.getBoolean(PREF, true)
        return MirzaKeyboardProfile.resolve(context) == MirzaKeyboardProfile.Preset.SAMSUNG
    }

    fun load(context: Context) {
        val value = isOn(context)
        on = value
        com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaShowKeyBorders = value
        com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId = MirzaPersianLayout.resource()
    }

    fun set(context: Context, on: Boolean) {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF, on).apply()
        this.on = on
        com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase.sMirzaShowKeyBorders = on
        MirzaPersianLayout.refreshResource(context)
        MirzaKeyboardProfile.refreshSoftIcons(context)
    }
}

/**
 * «چیدمان نمادها» (owner, 21 Dec 2026, card «چیدمان صفحه‌ی نمادها»): where the symbols sit on the two symbols pages.
 * «میرزا» is the pages as they were before this setting, and the default, so nothing changes for a person who never
 * opens it. The rows of the other choices are in the engine's table ([com.anysoftkeyboard.keyboards.MirzaSymbolsPresets]),
 * read from pictures of Samsung Keyboard and Gboard. It is a setting of its own: no template sets it and it sets nothing else.
 */
object MirzaSymbolsLayout {
    enum class Choice(val engine: Int, val fa: String, val en: String) {
        MIRZA(com.anysoftkeyboard.keyboards.MirzaSymbolsPresets.MIRZA, "میرزا", "Mirza"),
        SAMSUNG(com.anysoftkeyboard.keyboards.MirzaSymbolsPresets.SAMSUNG, "سامسونگ", "Samsung"),
        GOOGLE(com.anysoftkeyboard.keyboards.MirzaSymbolsPresets.GOOGLE, "گوگل", "Google"),
        CUSTOM(com.anysoftkeyboard.keyboards.MirzaSymbolsPresets.CUSTOM, "دلخواه", "Custom"),
    }

    private const val PREF = "mirza_symbols_layout"
    private const val CUSTOM_PREF = "mirza_symbols_custom_"
    const val EVENT = "keyboard_symbols_layout"

    fun get(context: Context): Choice {
        val saved = DirectBootAwareSharedPreferences.create(context).getString(PREF, null)
        return Choice.entries.firstOrNull { it.name == saved } ?: Choice.MIRZA
    }

    fun load(context: Context) {
        com.anysoftkeyboard.keyboards.MirzaSymbolsPresets.sCustom = custom(context).toTypedArray()
        com.anysoftkeyboard.keyboards.KeyboardSwitcher.sMirzaSymbolsPreset = get(context).engine
    }

    /** The person's own pages (Persian 1 and 2, English 1 and 2); an empty one is Mirza's page. */
    fun custom(context: Context): List<String> {
        val prefs = DirectBootAwareSharedPreferences.create(context)
        return List(4) { prefs.getString(CUSTOM_PREF + it, null)?.takeIf(::isPage) ?: "" }
    }

    fun setCustom(context: Context, pages: List<String>) {
        val prefs = DirectBootAwareSharedPreferences.create(context).edit()
        val kept = List(4) { pages.getOrNull(it)?.takeIf(::isPage) ?: "" }
        kept.forEachIndexed { i, page -> prefs.putString(CUSTOM_PREF + i, page) }
        prefs.apply()
        com.anysoftkeyboard.keyboards.MirzaSymbolsPresets.sCustom = kept.toTypedArray()
    }

    /** One key writes one character: no space, no control character, no half of an emoji. */
    fun isSymbol(c: Char) = !c.isWhitespace() && !c.isISOControl() && !c.isSurrogate() && Character.getType(c) != Character.FORMAT.toInt()

    private fun isPage(page: String) = page.length == com.anysoftkeyboard.keyboards.MirzaSymbolsPresets.PAGE_SLOTS && page.all(::isSymbol)

    /** The symbols pages are built again with [choice] the next time one is shown. */
    fun set(context: Context, choice: Choice) {
        DirectBootAwareSharedPreferences.create(context).edit().putString(PREF, choice.name).apply()
        com.anysoftkeyboard.keyboards.KeyboardSwitcher.sMirzaSymbolsPreset = choice.engine
    }

    /** A fixed word only: which of the three choices. */
    fun props(choice: Choice): Map<String, Any?> = mapOf("layout" to choice.name.lowercase(Locale.ROOT))
}

/**
 * «ماندن حرف بالای کلید» (owner, 22 Dec 2026): how long the touched-letter box stays after the finger lifts, on a
 * slider with no numbers, from no time at all to 300 ms (the owner asked for a slider: four fixed steps up to 80 ms
 * could not be told apart). 10 ms (one more frame) is what the keyboard did before, and the default. The engine reads
 * the time on each release (`MirzaKeyPreviewOverlay.sMirzaHideDelayMs`).
 */
object MirzaPreviewHold {
    const val STEP_MS = 10
    const val MAX_MS = 300
    val DEFAULT_MS = com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewOverlay.HIDE_DELAY_MS.toInt()

    private const val PREF = "mirza_preview_hold_ms"
    private const val OLD_PREF = "mirza_preview_hold" // the four named choices of alpha17 and alpha18
    private val OLD = mapOf("INSTANT" to 0, "SHORT" to 10, "MEDIUM" to 40, "LONG" to 80)
    const val EVENT = "keyboard_preview_hold"

    fun get(context: Context): Int {
        val prefs = DirectBootAwareSharedPreferences.create(context)
        return allowed(if (prefs.contains(PREF)) prefs.getInt(PREF, DEFAULT_MS) else OLD[prefs.getString(OLD_PREF, null)] ?: DEFAULT_MS)
    }

    fun allowed(ms: Int) = (ms.coerceIn(0, MAX_MS) / STEP_MS) * STEP_MS

    fun load(context: Context) {
        com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewOverlay.sMirzaHideDelayMs = get(context).toLong()
    }

    fun set(context: Context, ms: Int) {
        DirectBootAwareSharedPreferences.create(context).edit().putInt(PREF, allowed(ms)).apply()
        load(context)
    }

    /** The chosen time only. */
    fun props(ms: Int): Map<String, Any?> = mapOf("ms" to ms)
}

/**
 * «سرعت پاک کردن» (owner, 15 Dec 2026): how fast a held delete key deletes, on a slider with no numbers. The middle is
 * the pace measured on the owner's phone that day (242 characters in an 8-second hold); each stop is the same step
 * faster or slower, from half that pace to twice it.
 */
object MirzaDeleteSpeed {
    private const val PREF = "mirza_delete_speed"
    const val STOPS = 9
    const val MIDDLE = STOPS / 2
    const val SLOWEST = 0.5f
    const val FASTEST = 2f

    @Volatile
    var stop = MIDDLE
        private set

    /** The pace of [stop] against the middle: 0.5 at the left end, 1 in the middle, 2 at the right end. */
    fun speedOf(stop: Int): Float = Math.pow(2.0, (stop.coerceIn(0, STOPS - 1) - MIDDLE) / MIDDLE.toDouble()).toFloat()

    fun speed(): Float = speedOf(stop)

    fun load(context: Context) {
        stop = DirectBootAwareSharedPreferences.create(context).getInt(PREF, MIDDLE).coerceIn(0, STOPS - 1)
    }

    fun set(context: Context, stop: Int) {
        this.stop = stop.coerceIn(0, STOPS - 1)
        DirectBootAwareSharedPreferences.create(context).edit().putInt(PREF, this.stop).apply()
    }
}

/**
 * «صفحه‌ی عددی» (owner, 28 Dec 2026, from a person who types PINs all day): a page of big digits on any field, opened
 * by holding «۱۲۳». Off by default: the hold of that key then opens the language list, as before.
 */
object MirzaNumberPage {
    private const val PREF = "mirza_number_page"
    const val EVENT = "keyboard_number_page"
    const val OPENED = "keyboard_number_page_open"

    fun isOn(context: Context) = DirectBootAwareSharedPreferences.create(context).getBoolean(PREF, false)

    fun load(context: Context) {
        com.anysoftkeyboard.keyboards.KeyboardSwitcher.sMirzaNumberPageOnHold = isOn(context)
    }

    fun set(context: Context, on: Boolean) {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF, on).apply()
        com.anysoftkeyboard.keyboards.KeyboardSwitcher.sMirzaNumberPageOnHold = on
    }
}

/** The «ردیف عدد» setting: the Persian layout's own number row, and the number row added above English and Arabic. */
object MirzaNumberRow {
    private const val PREF = "mirza_number_row"
    const val TOP_ROW_NUMBERS = "1fae0220-ded6-11e0-9572-0800200c9a66"
    const val TOP_ROW_NONE = "82910c70-ded1-11e0-9572-0800200c9a66"

    fun isOn(context: Context) = DirectBootAwareSharedPreferences.create(context).getBoolean(PREF, true)

    /** Reads the saved value into the engine at start-up. */
    fun load(context: Context) {
        Keyboard.sMirzaNumberRowShown = isOn(context)
    }

    fun set(context: Context, on: Boolean) {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF, on).apply()
        Keyboard.sMirzaNumberRowShown = on
        // Changing the top row also makes the engine rebuild its keyboards, so the Persian row follows at once.
        AnyApplication.getTopRowFactory(context).setAddOnEnabled(topRowFor(on), true)
    }

    fun topRowFor(on: Boolean) = if (on) TOP_ROW_NUMBERS else TOP_ROW_NONE
}

/**
 * «عددها» (owner, 29 Nov, spec ع۶; one setting with the number row since 17 Dec 2026): where the digits of the
 * Persian keys are and which shape each place has. The letters' number row and the first symbols page each show
 * Persian («own») or English digits; with no number row the symbols page shows Persian ones. «خودکار» lets the field
 * and the text decide the row (ع۱, ع۲). Fields that need Latin digits (phone, code, card, URL) keep them whatever the
 * choice. The names of the first three choices are kept from before, so a saved choice reads back the same.
 */
object MirzaLetterDigits {
    enum class Choice(
        /** The letters' row; null: the field decides (AUTO) or there is no row (NO_ROW). */
        val letters: DigitShape?,
        /** The first symbols page's digits. */
        val symbols: DigitShape,
        val fa: String,
        val en: String,
    ) {
        PERSIAN(DigitShape.PERSIAN, DigitShape.LATIN, "بالای حروف فارسی، در علائم انگلیسی", "Persian above the letters, English in symbols"),
        LATIN(DigitShape.LATIN, DigitShape.PERSIAN, "بالای حروف انگلیسی، در علائم فارسی", "English above the letters, Persian in symbols"),
        AUTO(null, DigitShape.LATIN, "خودکار: هر برنامه و متن تعیین می‌کند", "Auto: each app and text decides"),
        NO_ROW(null, DigitShape.PERSIAN, "بدون ردیف عدد؛ در علائم فارسی", "No number row; Persian in symbols"),
        BOTH_LATIN(DigitShape.LATIN, DigitShape.LATIN, "هر دو جا انگلیسی", "English in both places"),
        BOTH_PERSIAN(DigitShape.PERSIAN, DigitShape.PERSIAN, "هر دو جا فارسی", "Persian in both places");

        val numberRow get() = this != NO_ROW
    }

    /** The order of the owner's list (17 Dec 2026). */
    val ORDER = listOf(Choice.NO_ROW, Choice.BOTH_LATIN, Choice.BOTH_PERSIAN, Choice.PERSIAN, Choice.LATIN, Choice.AUTO)

    private const val PREF = "mirza_letter_digits"
    @Volatile var choice = Choice.PERSIAN

    /** The Persian letters' digit shape, or null when the field decides. */
    fun shape(): DigitShape? = choice.letters

    fun load(context: Context) {
        val saved = DirectBootAwareSharedPreferences.create(context).getString(PREF, null)
        choice = Choice.entries.firstOrNull { it.name == saved }
            // Before 17 Dec 2026 the number row was a switch of its own.
            ?: if (!MirzaNumberRow.isOn(context)) Choice.NO_ROW else Choice.PERSIAN
        apply()
    }

    fun set(context: Context, choice: Choice) {
        DirectBootAwareSharedPreferences.create(context).edit().putString(PREF, choice.name).apply()
        this.choice = choice
        apply()
        if (MirzaNumberRow.isOn(context) != choice.numberRow) MirzaNumberRow.set(context, choice.numberRow)
    }

    private fun apply() {
        com.anysoftkeyboard.keyboards.KeyboardSwitcher.sMirzaSymbolsLatinDigits = choice.symbols == DigitShape.LATIN
    }
}

/** Keyboard height choices: the engine's key-size percentage in portrait. */
object MirzaKeyboardHeight {
    val PERCENTS = listOf(85, 100, 115)

    /** The choice closest to a saved percentage (the engine's own settings allow any value). */
    fun indexOf(percent: Int) = PERCENTS.indices.minBy { kotlin.math.abs(PERCENTS[it] - percent) }
}

/**
 * The full keyboard's settings pages (owner, 24 Nov: two levels like Samsung's and SwiftKey's): languages, typing,
 * layout and keys, sound and vibration. The settings screen lists them before «دیکته» and «پشتیبانی».
 */
object MirzaKeysSettings {
    /** Key-press vibration when switched on, in milliseconds (light, like Gboard). */
    const val VIBRATION_MS = 20

    /** «گزارش توسعه‌دهنده», only for an account the server marks as a developer's (DevReport). */
    private fun developer(activity: Activity): SettingsSection? {
        val prefs = app.getmirza.qalam.Prefs(activity)
        val api = app.getmirza.qalam.MirzaApi(prefs)
        // The list is built once per screen: a switch that turns out to have changed draws the screen again.
        val was = prefs.developer
        if (api.auth.isSignedIn) kotlin.concurrent.thread {
            app.getmirza.qalam.DeviceReport.sendIfChanged(activity.applicationContext, prefs, api::reportDevice)
            app.getmirza.qalam.DevReport.refresh(api, prefs)
            if (prefs.developer != was) activity.runOnUiThread { activity.recreate() }
        }
        if (!prefs.developer) return null
        return SettingsSection(MirzaDevReportActivity.TITLE, tr("مسیر اتصال به سرورها و گزارش دیکته‌های آخر", "The path to the servers and the last dictations"), null,
            open = { activity.startActivity(android.content.Intent(activity, MirzaDevReportActivity::class.java)) },
            icon = Icon.BUG, group = SettingsSection.Group.HELP)
    }

    fun sections(activity: Activity): List<SettingsSection> = listOfNotNull(
        SettingsSection(tr("زبان‌ها", "Languages"), "", languages(activity), liveCaption = {
            MirzaLanguages.summary(AnyApplication.getKeyboardFactory(activity).enabledIds)
        }, icon = Icon.GLOBE),
        SettingsSection(tr("تایپ", "Typing"), tr("پیشنهاد واژه، اصلاح خودکار و تایپ کشیدنی", "Word suggestions, auto-correct and swipe typing"), typing(activity), icon = Icon.TEXT),
        SettingsSection(tr("چیدمان و کلیدها", "Layout and keys"), tr("ردیف عدد، بلندی کیبورد و اندازه‌ی حروف", "Number row, keyboard height and letter size"), keys(activity), icon = Icon.KEYBOARD),
        SettingsSection(tr("صدا و لرزش", "Sound and vibration"), tr("صدا و لرزش هنگام زدن کلید", "Sound and vibration on key press"), sound(activity), icon = Icon.WAVE),
        // Owner, 15 Dec 2026: one place that says plainly which models are on the phone.
        SettingsSection(tr("مدل‌های میرزا", "Mirza's models"), tr("مدل زبانی، مدل صوتی و صدای من", "Language model, voice model and my voice"), null,
            open = { MirzaModelsActivity.open(activity) }, icon = Icon.DOWNLOAD),
        MirzaPrivacyPage.section(activity),
        accountSettings(activity),
        SettingsSection(MirzaRatingPolicy.rowTitle(), MirzaRatingPolicy.rowCaption(), null,
            open = { MirzaRatingStore.rateFromSettings(activity) }, icon = Icon.STAR, group = SettingsSection.Group.HELP),
        SettingsSection(MirzaDiagReportActivity.TITLE, tr("وقتی ضربه حرف دیگری نوشت، پنجره‌ای باز ماند یا دکمه‌ی پنهان کردن کار نکرد", "When a tap typed another key, a popup stayed open or the hide button failed"), null,
            open = { activity.startActivity(android.content.Intent(activity, MirzaDiagReportActivity::class.java)) },
            icon = Icon.BUG, group = SettingsSection.Group.HELP),
        SettingsSection(MirzaWhatsNew.TITLE, tr("چه چیزی در هر نسخه عوض شد", "What each version changed"), null,
            open = { activity.startActivity(android.content.Intent(activity, MirzaWhatsNewActivity::class.java)) },
            icon = Icon.STAR, group = SettingsSection.Group.HELP),
        developer(activity),
        MirzaLicences.section(activity),
    )

    /**
     * «استفاده از تنظیمات حسابم» (owner, 22 Dec 2026): the keyboard's settings are kept on the account as they change
     * ([MirzaSettingsSync]); this row brings the account's copy to a phone that already has its own, and only when
     * asked, after a question. Signed out there is no row.
     */
    private fun accountSettings(activity: Activity): SettingsSection? {
        val signedIn = app.getmirza.qalam.Prefs(activity).let { it.refreshToken.isNotEmpty() || it.accessToken.isNotEmpty() }
        if (!signedIn || !app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.SETTINGS_SYNC)) return null
        val title = tr("استفاده از تنظیمات حسابم", "Use my account's settings")
        return SettingsSection(title, tr("تنظیمات کیبورد روی حساب شما ذخیره می‌شود؛ آن‌ها را روی این گوشی بگذارید", "Your keyboard settings are saved on your account; put them on this phone"), null, open = {
            app.getmirza.qalam.MirzaDialog.show(
                activity, title,
                tr("تنظیمات کیبوردی که روی حساب شما ذخیره است جای تنظیمات کیبورد این گوشی را می‌گیرد.", "The keyboard settings saved on your account replace this phone's keyboard settings."),
                listOf(
                    app.getmirza.qalam.DialogButton(tr("لغو", "Cancel")),
                    app.getmirza.qalam.DialogButton(tr("استفاده", "Use them"), app.getmirza.qalam.DialogButton.Style.PRIMARY) {
                        MirzaSettingsSync.get(activity).use("settings") { result ->
                            if (activity.isDestroyed) return@use
                            Toast.makeText(activity, when (result) {
                                MirzaSettingsSync.Result.APPLIED -> tr("تنظیمات حساب روی این گوشی گذاشته شد", "Your account's settings are on this phone now")
                                MirzaSettingsSync.Result.NONE -> tr("روی حساب شما هنوز تنظیماتی ذخیره نشده است", "No settings are saved on your account yet")
                                MirzaSettingsSync.Result.FAILED -> tr("انجام نشد؛ اینترنت را بررسی کنید و دوباره امتحان کنید", "Not done; check the internet and try again")
                            }, Toast.LENGTH_LONG).show()
                            // The pages were drawn with the settings as they were.
                            if (result == MirzaSettingsSync.Result.APPLIED) activity.recreate()
                        }
                    },
                ),
            )
        }, icon = Icon.ACCOUNT, group = SettingsSection.Group.ACCOUNT)
    }

    private fun languages(activity: Activity): View = activity.card {
        val factory = AnyApplication.getKeyboardFactory(activity)
        val present = factory.allAddOns.map { it.id }.toSet() // load the add-on list before reading which ones are on

        // The app's own words (menus and settings), apart from the languages one types in. Each name in its own language.
        addView(header(activity, tr("زبان برنامه", "App language")))
        val appChoices = listOf(app.getmirza.qalam.LanguageMode.FA, app.getmirza.qalam.LanguageMode.EN)
        addView(segmented(activity, listOf(tr("فارسی"), tr("English")), if (app.getmirza.qalam.AppLanguage.isFa) 0 else 1) { i ->
            app.getmirza.qalam.AppLanguage.choose(activity, appChoices[i])
            activity.recreate()
        })

        addView(header(activity, tr("زبان‌های کیبورد", "Keyboard languages")))
        val dictRows = ArrayList<() -> Unit>()
        // A language whose pack is not in this build has no row.
        for (language in MirzaLanguages.ALL.filter { it.id in present }) {
            val row = ToggleRow(activity, language.name)
            row.isChecked = factory.isAddOnEnabled(language.id)
            val dict = MirzaLanguageDicts.forKeyboard(language.id)
            row.onChange = { on ->
                if (!on && !MirzaLanguages.canTurnOff(language.id, factory.enabledIds)) {
                    row.post { row.performClick() } // flip back with the switch's own animation
                    Toast.makeText(activity, tr("دست‌کم یک زبان باید روشن بماند.", "Keep at least one language on."), Toast.LENGTH_SHORT).show()
                } else {
                    factory.setAddOnEnabled(language.id, on)
                    // The layout is in the app; the word list is downloaded now (typing never waits for it).
                    if (dict != null) if (on) MirzaLanguageDicts.request(activity, dict) else MirzaLanguageDicts.release(activity, dict)
                    val code = MirzaLanguages.code(language.id)
                    if (on && code != null) MirzaVoices.of(code).switchedOn(activity, "language_on")
                    if (!on && code != null) Thread({ runCatching { MirzaVoices.release(activity, code) } }, "mirza-voice-release").start()
                    dictRows.forEach { it() }
                }
            }
            if (dict != null) dictRows += { MirzaLanguageDictStatus.show(activity, row, dict) { row.isChecked } }
            addView(row)
            MirzaLanguages.code(language.id)?.let { code ->
                val voiceRow = MirzaLanguageVoiceRow(activity, code) { row.isChecked }
                dictRows += voiceRow::refresh
                addView(voiceRow.view)
            }
        }
        if (dictRows.isNotEmpty()) {
            val refresh = { dictRows.forEach { it() } }
            refresh()
            MirzaLanguageDicts.listen(refresh)
            // A finished download makes room for the next language the person asked for.
            val voices = app.getmirza.qalam.ModelDownloads.Listener { done -> if (done != null) MirzaVoices.resume(activity); refresh() }
            app.getmirza.qalam.ModelDownloads.listen(voices)
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) { MirzaLanguageDicts.unlisten(refresh); app.getmirza.qalam.ModelDownloads.unlisten(voices) }
            })
        }

        // The coming-soon section is only there while the list has languages in it.
        if (MirzaRequestedLanguages.ALL.isNotEmpty()) addView(header(activity, tr("زبان‌های دیگر (به‌زودی)", "More languages (coming soon)")))
        for ((code, name) in MirzaRequestedLanguages.ALL) {
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = activity.dp(48)
                isClickable = true
                background = pressable(activity)
                setOnClickListener {
                    Monitoring.event(MirzaRequestedLanguages.EVENT, MirzaRequestedLanguages.props(code))
                    Toast.makeText(activity, tr("«$name» هنوز آماده نیست. درخواستت ثبت شد.", "Not ready yet. Your request was recorded."), Toast.LENGTH_SHORT).show()
                }
                addView(activity.text(name, MirzaTokens.Type.body1, MirzaTokens.textSecondary), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(activity.text(tr("به‌زودی", "Soon"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            })
        }

    }

    private fun keys(activity: Activity): View = activity.card {
        val prefs = AnyApplication.prefs(activity)
        // Owner, 6 Dec: 3 Samsung-vs-Google layout settings at the top of «چیدمان و کلیدها»; 13 Dec: a template picker above them.
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutRows(activity, this)
        })
        // Owner, 21 Dec 2026: the symbols pages' layout is a choice of its own, not part of a template.
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, activity.dp(8), 0, activity.dp(8))
            addView(activity.text(tr("چیدمان نمادها", "Symbols layout"), MirzaTokens.Type.body1))
            addView(activity.text(tr("جای نمادها در صفحه‌ی علائم، مثل کیبوردی که به آن عادت داری", "Where the symbols sit on the symbols pages, like the keyboard you are used to"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            val choices = MirzaSymbolsLayout.Choice.entries
            val edit = activity.textButton(tr("چیدن نمادها", "Arrange the symbols")) {
                activity.startActivity(android.content.Intent(activity, MirzaSymbolsEditorActivity::class.java))
            }
            addView(segmented(activity, choices.map { tr(it.fa, it.en) }, choices.indexOf(MirzaSymbolsLayout.get(activity))) { i ->
                if (choices[i] != MirzaSymbolsLayout.get(activity)) {
                    MirzaSymbolsLayout.set(activity, choices[i])
                    Monitoring.event(MirzaSymbolsLayout.EVENT, MirzaSymbolsLayout.props(choices[i]))
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(8) })
            // Always there, so a person finds the editor without first choosing «دلخواه».
            addView(edit)
        })
        addView(toggle(activity, tr("صفحه‌ی عددی", "Number page"), tr("کلید ۱۲۳ را نگه دارید تا عددها با کلیدهای بزرگ بیایند؛ مناسب رمز و شماره", "Hold the 123 key for big number keys; good for PINs and numbers"), MirzaNumberPage.isOn(activity)) {
            MirzaNumberPage.set(activity, it)
            Monitoring.event(MirzaNumberPage.EVENT, mapOf("on" to it))
        })
        val preview = prefs.getBoolean(AskR.string.settings_key_key_press_shows_preview_popup, AskR.bool.settings_default_key_press_shows_preview_popup)
        addView(toggle(activity, tr("نمایش حرف بالای کلید", "Show letter above key"), tr("هنگام زدن هر کلید، حرفش بزرگ بالای آن دیده می‌شود", "A pressed key shows its letter above it"), preview.get()) { preview.set(it) })
        // Owner, 22 Dec 2026: how long that letter stays after the finger lifts.
        addView(previewHold(activity))
        // Owner, 17 Dec 2026: one choice for the number row and the digits of each place.
        addView(activity.text(tr("عددها", "Digits"), MirzaTokens.Type.body1).apply { setPadding(0, activity.dp(12), 0, 0) })
        addView(activity.text(tr("عددهای بالای حروف و صفحه‌ی علائم", "The digits above the letters and on the symbols page"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        addView(android.widget.RadioGroup(activity).apply {
            orientation = LinearLayout.VERTICAL
            for (c in MirzaLetterDigits.ORDER) {
                addView(android.widget.RadioButton(activity).apply {
                    id = View.generateViewId()
                    text = tr(c.fa, c.en)
                    contentDescription = text
                    setTextColor(MirzaTokens.textPrimary)
                    textSize = 15f
                    minHeight = activity.dp(48)
                    buttonTintList = android.content.res.ColorStateList.valueOf(MirzaTokens.Accent.primary)
                    isChecked = c == MirzaLetterDigits.choice
                    setOnClickListener { MirzaLetterDigits.set(activity, c) }
                })
            }
        })
        // Spec ع۲: the digit shape learned per app (on this phone only) can be forgotten here.
        val forget = tr("فراموش کردن عدد برنامه‌ها", "Forget digits per app")
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            isClickable = true
            background = pressable(activity)
            contentDescription = forget
            setOnClickListener {
                MirzaDigitMemoryStore.get(activity).clear()
                Toast.makeText(activity, tr("پاک شد", "Cleared"), Toast.LENGTH_SHORT).show()
            }
            addView(activity.text(forget, MirzaTokens.Type.body1))
            addView(activity.text(tr("کیبورد یاد می‌گیرد در هر برنامه عدد فارسی می‌زنید یا لاتین", "The keyboard learns whether you type Persian or Latin digits in each app"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        })
        val vaultPage = tr("رمزها و پشتیبان", "Passwords and backup")
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            isClickable = true
            background = pressable(activity)
            contentDescription = vaultPage
            setOnClickListener { activity.startActivity(android.content.Intent(activity, MirzaVaultActivity::class.java)) }
            addView(activity.text(vaultPage, MirzaTokens.Type.body1))
            addView(activity.text(tr("پشتیبان رمزشده، خودکار؛ عبارت بازیابی و گوشی تازه", "Encrypted backup, automatic; recovery phrase and new phone"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        })
        // What the person agreed to keep for next time (MirzaVault) can be erased here.
        val forgetKept = tr("فراموش کردن رمزها و مشخصات", "Forget passwords and details")
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            isClickable = true
            background = pressable(activity)
            contentDescription = forgetKept
            setOnClickListener {
                val app = activity.applicationContext
                MirzaVaultBackup.io.execute {
                    // The account copy goes first: clearing the phone alone would leave it behind unseen.
                    // The account copy first; the phone is cleared either way.
                    val gone = MirzaVault.backup(app) == null || MirzaVaultBackup.stop(app) is MirzaVaultBackup.Result.Done
                    MirzaVault.clear(app)
                    MirzaVaultBackup.forget(app)
                    activity.runOnUiThread {
                        val words = if (gone) tr("پاک شد", "Cleared") else tr("از این گوشی پاک شد؛ نسخه‌ی روی حساب ماند", "Cleared on this phone; the account copy remains")
                        Toast.makeText(activity, words, Toast.LENGTH_LONG).show()
                    }
                }
            }
            addView(activity.text(forgetKept, MirzaTokens.Type.body1))
            addView(activity.text(tr("آنچه خودتان خواستید نگه داریم؛ از این گوشی و از حساب", "What you asked to keep, from this phone and from your account"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        })
        // Card 133dcxZR: the words the keyboard learned from this person's writing (the personal layer) can be erased here.
        val clearLearning = tr("پاک کردن یادگیری", "Clear learning")
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            isClickable = true
            background = pressable(activity)
            contentDescription = clearLearning
            setOnClickListener {
                MirzaNextWordLm.clearPersonal(activity)
                Toast.makeText(activity, tr("پاک شد", "Cleared"), Toast.LENGTH_SHORT).show()
            }
            addView(activity.text(clearLearning, MirzaTokens.Type.body1))
            addView(activity.text(tr("کیبورد از نوشته‌های شما روی همین گوشی یاد می‌گیرد کدام کلمه را بعد از کدام می‌نویسید", "The keyboard learns on this phone which words you write after which"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        })
        val height = prefs.getInteger(AskR.string.settings_key_zoom_percent_in_portrait, AskR.integer.settings_default_zoom_percent_in_portrait)
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            addView(activity.text(tr("ارتفاع کیبورد", "Keyboard height"), MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = activity.dp(8) })
            addView(segmented(activity, listOf(tr("کوتاه", "Short"), tr("معمولی", "Normal"), tr("بلند", "Tall")), MirzaKeyboardHeight.indexOf(height.get())) { i ->
                height.set(MirzaKeyboardHeight.PERCENTS[i])
            })
        })
        // Spec م۸, ا۵: the size of the writing on the keys (the key height stays the height above), and high contrast.
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            addView(activity.text(tr("اندازه‌ی حروف کلید", "Key letter size"), MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = activity.dp(8) })
            addView(segmented(activity, listOf(tr("ریز", "Small"), tr("متوسط", "Medium"), tr("درشت", "Large")), MirzaKeyFont.PERCENTS.indexOf(MirzaKeyFont.percent(activity)).coerceAtLeast(0)) { i ->
                MirzaKeyFont.set(activity, MirzaKeyFont.PERCENTS[i])
            })
        })
        addView(toggle(activity, tr("کنتراست بالا", "High contrast"), tr("کلیدهای سیاه و سفید با لبه‌ی روشن، برای دیدن آسان‌تر", "Black and white keys with a clear edge, easier to see"), MirzaHighContrast.isOn(activity)) {
            MirzaHighContrast.set(activity, it)
        })

    }

    private fun sound(activity: Activity): View = activity.card {
        val prefs = AnyApplication.prefs(activity)
        val vibration = prefs.getInteger(AskR.string.settings_key_vibrate_on_key_press_duration_int, AskR.integer.settings_default_vibrate_on_key_press_duration_int)
        addView(toggle(activity, tr("لرزش هنگام زدن کلید", "Vibrate on key press"), null, vibration.get() > 0) { vibration.set(if (it) VIBRATION_MS else 0) })
        val sound = prefs.getBoolean(AskR.string.settings_key_sound_on, AskR.bool.settings_default_sound_on)
        addView(toggle(activity, tr("صدای کلید", "Key sound"), null, sound.get()) { sound.set(it) })
    }

    private fun typing(activity: Activity): View = activity.card {
        val prefs = AnyApplication.prefs(activity)
        val gesture = prefs.getBoolean(AskR.string.settings_key_gesture_typing, AskR.bool.settings_default_gesture_typing)
        addView(toggle(activity, tr("تایپ کشیدنی", "Swipe typing"), tr("نوشتن با کشیدن انگشت روی حرف‌ها", "Write by sliding over the letters"), gesture.get()) { gesture.set(it) })
        val suggestions = prefs.getBoolean(AskR.string.settings_key_show_suggestions, AskR.bool.settings_default_show_suggestions)
        addView(toggle(activity, tr("پیشنهاد کلمه", "Word suggestions"), tr("سه پیشنهاد بالای کیبورد هنگام تایپ", "Three suggestions above the keys"), suggestions.get()) { suggestions.set(it) })
        val autoPick = prefs.getString(NextWordR.string.settings_key_auto_pick_suggestion_aggressiveness, NextWordR.string.settings_default_auto_pick_suggestion_aggressiveness)
        addView(toggle(activity, tr("اصلاح خودکار", "Auto-correct"), tr("با زدن فاصله، کلمه‌ی غلط با بهترین پیشنهاد عوض می‌شود", "Space replaces a misspelled word with the best suggestion"), MirzaAutoCorrect.isOn(autoPick.get())) {
            autoPick.set(MirzaAutoCorrect.valueFor(it))
        })
        addView(toggle(activity, tr("یادآوری غلط‌های نگارشی", "Writing reminders"), tr("نیم‌فاصله و فاصله‌ی کنار نشانه‌ها؛ بالای کیبورد پیشنهاد می‌شود و خودش چیزی را عوض نمی‌کند", "Half-space and spacing by marks; offered above the keys, nothing changes by itself"), MirzaWritingHint.isOn(activity)) {
            MirzaWritingHint.setOn(activity, it)
        })
        // Spec ک۸: the clipboard history stays on this phone; switching it off deletes it.
        addView(toggle(activity, tr("سابقه‌ی کلیپ‌بورد", "Clipboard history"), tr("سابقه فقط روی همین گوشی می‌ماند و با خاموش کردن پاک می‌شود؛ متن سنجاق‌شده فقط اگر همگام‌سازی سنجاق‌های کلیپ‌بورد روشن باشد به حساب شما می‌رود.", "History stays on this phone and is deleted when you turn this off; pinned text goes to your account only if clipboard pin sync is on."), MirzaClipStore.isHistoryOn(activity)) {
            MirzaClipStore.setHistoryOn(activity, it)
        })
        // Owner, 16 Dec 2026: pins come back after a reinstall or on a new phone; only for a signed-in account. Pinned
        // text can be private, so the clipboard switch is off until the person turns it on (review, 16 Dec 2026).
        val clipSync = toggle(activity, tr("همگام‌سازی سنجاق‌های کلیپ‌بورد با حساب", "Sync clipboard pins with your account"), tr("متن سنجاق‌شده روی حساب شما نگه داشته می‌شود تا روی گوشی تازه برگردد.", "Pinned text is kept on your account so it comes back on a new phone."), MirzaPinSync.isClipOn(activity)) {
            MirzaPinSync.setClipOn(activity, it)
        }
        val emojiSync = toggle(activity, tr("همگام‌سازی سنجاق‌های ایموجی با حساب", "Sync emoji pins with your account"), tr("ایموجی‌های سنجاق‌شده روی حساب شما نگه داشته می‌شود تا روی گوشی تازه برگردد.", "Pinned emoji are kept on your account so they come back on a new phone."), MirzaPinSync.isEmojiOn(activity)) {
            MirzaPinSync.setEmojiOn(activity, it)
        }
        addView(toggle(activity, tr("بازکننده‌ی امن لینک (آزمایشی)", "Safe link opener (test)"), tr("میرزا را مرورگر پیش‌فرض کنید؛ لینک مشکوک پیش از باز شدن هشدار می‌گیرد و بقیه مثل قبل در مرورگر خودتان باز می‌شود.", "Make Mirza the default browser; a suspicious link is warned about first, the rest open in your browser as before."), MirzaLinkGuard.isOn(activity)) { on ->
            MirzaLinkGuard.setOn(activity, on)
            // Off: Android leaves no default browser behind, so its page for choosing one is opened.
            if (on) askToBeBrowser(activity) else defaultApps(activity)
        })
        addView(clipSync)
        addView(emojiSync)
        val forgetPins = tr("پاک کردن از حساب", "Remove from account")
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            isClickable = true
            background = pressable(activity)
            contentDescription = forgetPins
            setOnClickListener {
                clipSync.isChecked = false
                emojiSync.isChecked = false
                MirzaPinSync.get(activity).forgetAccount { removed ->
                    activity.runOnUiThread {
                        val text = when (removed) {
                            true -> tr("از حساب پاک شد", "Removed from your account")
                            false -> tr("پاک نشد؛ دوباره امتحان کنید", "Not removed; try again")
                            null -> tr("برای پاک کردن، اول وارد حساب شوید", "Sign in first to remove them")
                        }
                        Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            addView(activity.text(forgetPins, MirzaTokens.Type.body1))
            addView(activity.text(tr("سنجاق‌های نگه‌داشته‌شده روی حساب پاک می‌شود و همگام‌سازی خاموش می‌شود", "The pins kept on your account are removed and syncing turns off"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        })
        // Spec ه۳: the occasion's chip (Nowruz, Yalda…) on its own day only; the person can switch it off.
        addView(toggle(activity, tr("مناسبت‌ها", "Occasions"), tr("پیام آماده‌ی نوروز، یلدا و… فقط در روز خودش، بالای کیبورد", "Ready messages for Nowruz, Yalda… on their own day, above the keys"), MirzaOccasions.isOn(activity)) {
            MirzaOccasions.set(activity, it)
        })
        addView(deleteSpeed(activity))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            isClickable = true
            background = pressable(activity)
            setOnClickListener { activity.startActivity(Intent(activity, MirzaUserWordsActivity::class.java)) }
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(tr("فرهنگ واژه‌ی شخصی", "Personal dictionary"), MirzaTokens.Type.body1))
                addView(activity.text(tr("واژه‌هایی که کیبورد باید بشناسد", "Words the keyboard should know"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(IconView(activity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
        })
        // Spec پ۱۲: texts typed often (an address, an IBAN) behind a short word; kept on this phone only.
        val saved = tr("متن‌های آماده", "Saved texts")
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            isClickable = true
            background = pressable(activity)
            contentDescription = saved
            setOnClickListener { activity.startActivity(Intent(activity, MirzaSavedTextsActivity::class.java)) }
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(saved, MirzaTokens.Type.body1))
                addView(activity.text(tr("نشانی، شبا و… با یک واژه‌ی کوتاه؛ «امروز» تاریخ امروز را می‌دهد", "Address, IBAN… behind a short word; «امروز» gives today's date"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(IconView(activity, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)))
        })
        addView(stats(activity))
    }

    /** Spec م۹ «آمار من»: counted on this phone only, never in private mode; the reset sets it to zero. */
    private fun stats(activity: Activity): View = LinearLayout(activity).apply {
        val title = tr("آمار من", "My stats")
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = activity.dp(56)
        val caption = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            addView(activity.text(title, MirzaTokens.Type.body1))
            addView(caption)
        }
        fun show() {
            caption.text = MirzaStats.summary(MirzaStats.read(activity))
            texts.contentDescription = "$title، ${caption.text}"
        }
        show()
        addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(activity.textButton(tr("صفر کردن", "Reset")) {
            MirzaStats.reset(activity)
            show()
        }.apply { contentDescription = tr("صفر کردن آمار", "Reset my stats") })
    }

    /** The template picker and the three settings it sets; filled again after each change so both sides agree. */
    private fun layoutRows(activity: Activity, box: LinearLayout) {
        box.removeAllViews()
        val refill = { box.post { layoutRows(activity, box) } }
        val templates = MirzaKeyboardProfile.Template.entries
        val current = MirzaKeyboardProfile.currentTemplate(activity)
        box.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, activity.dp(8), 0, activity.dp(8))
            addView(activity.text(tr("قالب چیدمان", "Layout template"), MirzaTokens.Type.body1))
            addView(activity.text(tr("مثل کیبوردی که به آن عادت داری؛ بعد هر تنظیم را می‌شود عوض کرد", "Like the keyboard you are used to; each setting below can still be changed"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            val names = listOf(tr("سامسونگ", "Samsung"), tr("گوگل", "Google"), tr("اپل", "Apple"), tr("سفارشی", "Custom"))
            addView(segmented(activity, names, current?.let { templates.indexOf(it) } ?: templates.size) { i ->
                if (i < templates.size) {
                    MirzaKeyboardProfile.applyTemplate(activity, templates[i])
                    refill()
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(8) })
        })
        box.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, activity.dp(8), 0, activity.dp(8))
            addView(activity.text(tr("روش تغییر زبان", "Language switching"), MirzaTokens.Type.body1))
            addView(activity.text(tr("کشیدن روی کلید فاصله یا نمایش دکمه‌ی تغییر زبان", "Slide space bar or show the language key"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            addView(segmented(activity, listOf(tr("کشیدن فاصله", "Space slide"), tr("دکمه‌ی زبان", "Language key")), if (MirzaSpaceLanguage.isOn(activity)) 0 else 1) { i ->
                MirzaSpaceLanguage.set(activity, i == 0)
                refill()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(8) })
        })
        box.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, activity.dp(8), 0, activity.dp(8))
            addView(activity.text(tr("چیدمان حروف فارسی", "Persian letter layout"), MirzaTokens.Type.body1))
            addView(activity.text(tr("با کلید شیفت برای ۵ حرف نادر، یا همه‌ی ۳۲ حرف بدون شیفت", "Shift for 5 rare letters, or all 32 letters without Shift"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            addView(segmented(activity, listOf(tr("با شیفت", "With Shift"), tr("همه‌ی حروف", "All letters")), if (MirzaPersianLayout.isFull(activity)) 1 else 0) { i ->
                MirzaPersianLayout.set(activity, i == 1)
                refill()
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = activity.dp(8) })
        })
        box.addView(toggle(activity, tr("کادر دور حروف", "Key borders"), tr("نمایش کادر دور هر حرف", "Show borders around letter keys"), MirzaKeyBorders.isOn(activity)) {
            MirzaKeyBorders.set(activity, it)
            refill()
        })
    }

    private fun header(activity: Activity, title: String) = activity.text(title, MirzaTokens.Type.subtitle2).apply {
        setPadding(0, activity.dp(12), 0, activity.dp(4))
    }

    /** «سرعت پاک کردن»: a slider from slow to fast, no numbers (owner, 15 Dec 2026: numbers would confuse). */
    private fun deleteSpeed(activity: Activity): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, activity.dp(8), 0, activity.dp(8))
        addView(activity.text(tr("سرعت پاک کردن", "Delete speed"), MirzaTokens.Type.body1))
        addView(activity.text(tr("وقتی دکمه‌ی پاک کردن را نگه می‌دارید", "When you hold the delete key"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(48)
            addView(activity.text(tr("آهسته", "Slow"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            addView(android.widget.SeekBar(activity).apply {
                max = MirzaDeleteSpeed.STOPS - 1
                progress = MirzaDeleteSpeed.stop
                contentDescription = tr("سرعت پاک کردن", "Delete speed")
                styleMirza()
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                        if (fromUser) MirzaDeleteSpeed.set(activity, p)
                    }
                    override fun onStartTrackingTouch(s: android.widget.SeekBar) = Unit
                    override fun onStopTrackingTouch(s: android.widget.SeekBar) = Unit
                })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(activity.text(tr("تند", "Fast"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        })
    }

    /** «ماندن حرف بالای کلید»: a slider from short to long, like «سرعت پاک کردن». Reported once, when let go. */
    private fun previewHold(activity: Activity): View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, activity.dp(8), 0, activity.dp(8))
        addView(activity.text(tr("ماندن حرف بالای کلید", "Letter stays above key"), MirzaTokens.Type.body1))
        addView(activity.text(tr("بعد از برداشتن انگشت", "After the finger lifts"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(48)
            addView(activity.text(tr("فوری", "Instant"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            addView(android.widget.SeekBar(activity).apply {
                max = MirzaPreviewHold.MAX_MS / MirzaPreviewHold.STEP_MS
                progress = MirzaPreviewHold.get(activity) / MirzaPreviewHold.STEP_MS
                contentDescription = tr("ماندن حرف بالای کلید", "Letter stays above key")
                styleMirza()
                setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: android.widget.SeekBar, p: Int, fromUser: Boolean) {
                        if (fromUser) MirzaPreviewHold.set(activity, p * MirzaPreviewHold.STEP_MS)
                    }
                    override fun onStartTrackingTouch(s: android.widget.SeekBar) = Unit
                    override fun onStopTrackingTouch(s: android.widget.SeekBar) =
                        Monitoring.event(MirzaPreviewHold.EVENT, MirzaPreviewHold.props(MirzaPreviewHold.get(activity)))
                })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(activity.text(tr("طولانی", "Long"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        })
    }

    /** Android's own question «make Mirza the default browser?», or its default-apps page where it has none. */
    private fun askToBeBrowser(activity: Activity) {
        runCatching {
            val roles = if (android.os.Build.VERSION.SDK_INT >= 29) activity.getSystemService(android.app.role.RoleManager::class.java) else null
            if (roles != null && android.os.Build.VERSION.SDK_INT >= 29) {
                activity.startActivityForResult(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_BROWSER), 0)
            } else {
                defaultApps(activity)
            }
        }
    }

    private fun defaultApps(activity: Activity) {
        runCatching { activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)) }
    }

    private fun toggle(activity: Activity, title: String, caption: String?, checked: Boolean, onChange: (Boolean) -> Unit) =
        ToggleRow(activity, title, caption).apply {
            isChecked = checked
            this.onChange = onChange
        }
}

/** Auto-correct on = the engine picks the best suggestion with medium confidence; off = never. */
object MirzaAutoCorrect {
    const val OFF = "none"
    const val ON = "medium_aggressiveness"

    fun isOn(value: String) = value != OFF
    fun valueFor(on: Boolean) = if (on) ON else OFF
}
