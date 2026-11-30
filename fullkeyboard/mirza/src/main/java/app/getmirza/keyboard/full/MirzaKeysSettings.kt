package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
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
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.menny.android.anysoftkeyboard.AnyApplication
import com.menny.android.anysoftkeyboard.R as AskR
import com.anysoftkeyboard.nextword.R as NextWordR

/** Keyboard languages the person can switch on and off in Mirza's settings (owner, 24 Nov). */
object MirzaLanguages {
    data class Language(val id: String, val name: String, val englishName: String)

    val ALL = listOf(
        Language(MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, "فارسی", "Persian"),
        Language(MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, "انگلیسی", "English"),
        Language(MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID, "عربی", "Arabic"),
    )

    /** The «زبان‌ها» row's caption: the languages that are on, in the settings' order (owner, 26 Nov). */
    fun summary(enabled: Collection<String>): String {
        val on = ALL.filter { it.id in enabled }
        return tr(on.joinToString("، ") { it.name }, on.joinToString(", ") { it.englishName })
    }

    /** The last language that is on cannot be switched off: the keys would have nothing to show. */
    fun canTurnOff(id: String, enabled: Collection<String>) = id !in enabled || ALL.count { it.id in enabled } > 1
}

/**
 * Languages shown as «به‌زودی» to measure demand before building them (owner, 24 Nov: Persian first; add the other
 * choices but watch whether anyone taps them). A tap only sends [EVENT] with the language code; nothing is installed.
 * Compare the taps with the settings page views (screen "keyboard_app_settings") in Rybbit.
 */
object MirzaRequestedLanguages {
    const val EVENT = "keyboard_language_request"

    val ALL = listOf(
        "tr" to "ترکی استانبولی",
        "az" to "ترکی آذربایجانی",
        "ku" to "کردی",
        "ur" to "اردو",
        "ps" to "پشتو",
        "fr" to "فرانسوی",
        "de" to "آلمانی",
        "ru" to "روسی",
    )

    /** The event's properties: only the language code. */
    fun props(code: String): Map<String, Any?> = mapOf("language" to code)
}

/**
 * A sideways slide on the space bar switches the language, as on Samsung: right to the next one, left to the previous
 * one (owner, 27 Nov: "we hold the space bar and move left and right"). On by default; off, the slide moves the cursor
 * (پ۸). [MirzaSpaceLanguageSlide] reads [on].
 */
object MirzaSpaceLanguage {
    private const val PREF = "mirza_space_language"

    /** The setting as last read or set: read on the touch path, so kept in memory. */
    @Volatile
    var on = true
        private set

    fun isOn(context: Context): Boolean = DirectBootAwareSharedPreferences.create(context).getBoolean(PREF, true)

    /** Reads the saved value at start-up. */
    fun load(context: Context) {
        on = isOn(context)
    }

    fun set(context: Context, on: Boolean) {
        DirectBootAwareSharedPreferences.create(context).edit().putBoolean(PREF, on).apply()
        this.on = on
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
 * «عدد روی حروف» (owner, 29 Nov, spec ع۶): the digits of the Persian letters. Persian (the default) puts English digits
 * first on the symbols page; English keeps Persian there; «خودکار» lets the field and the text decide (ع۱, ع۲).
 * Fields that need Latin digits (phone, code, card, URL) keep them whatever the choice.
 */
object MirzaLetterDigits {
    enum class Choice { PERSIAN, LATIN, AUTO }

    private const val PREF = "mirza_letter_digits"
    @Volatile var choice = Choice.PERSIAN

    /** The Persian letters' digit shape, or null when the field decides. */
    fun shape(): DigitShape? = when (choice) {
        Choice.PERSIAN -> DigitShape.PERSIAN
        Choice.LATIN -> DigitShape.LATIN
        Choice.AUTO -> null
    }

    fun load(context: Context) {
        val saved = DirectBootAwareSharedPreferences.create(context).getString(PREF, null)
        choice = Choice.entries.firstOrNull { it.name == saved } ?: Choice.PERSIAN
        com.anysoftkeyboard.keyboards.KeyboardSwitcher.sMirzaSymbolsLatinDigits = choice == Choice.PERSIAN
    }

    fun set(context: Context, choice: Choice) {
        DirectBootAwareSharedPreferences.create(context).edit().putString(PREF, choice.name).apply()
        this.choice = choice
        com.anysoftkeyboard.keyboards.KeyboardSwitcher.sMirzaSymbolsLatinDigits = choice == Choice.PERSIAN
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

    fun sections(activity: Activity): List<SettingsSection> = listOf(
        SettingsSection(tr("زبان‌ها", "Languages"), "", languages(activity), liveCaption = {
            MirzaLanguages.summary(AnyApplication.getKeyboardFactory(activity).enabledIds)
        }),
        SettingsSection(tr("تایپ", "Typing"), tr("پیشنهاد، اصلاح خودکار، تایپ کشیدنی، فرهنگ واژه", "Suggestions, auto-correct, swipe, dictionary"), typing(activity)),
        SettingsSection(tr("چیدمان و کلیدها", "Layout and keys"), tr("ردیف عدد، ارتفاع، اندازهٔ حروف، کنتراست", "Number row, height, letter size, contrast"), keys(activity)),
        SettingsSection(tr("صدا و لرزش", "Sound and vibration"), tr("صدا و لرزش هنگام زدن کلید", "Sound and vibration on key press"), sound(activity)),
        MirzaPrivacyPage.section(activity),
        MirzaLicences.section(activity),
    )

    private fun languages(activity: Activity): View = activity.card {
        val factory = AnyApplication.getKeyboardFactory(activity)
        val present = factory.allAddOns.map { it.id }.toSet() // load the add-on list before reading which ones are on

        addView(header(activity, tr("زبان‌های کیبرد", "Keyboard languages")))
        // A language whose pack is not in this build (Arabic in the release install) has no row until its download exists.
        for (language in MirzaLanguages.ALL.filter { it.id in present }) {
            val row = ToggleRow(activity, language.name)
            row.isChecked = factory.isAddOnEnabled(language.id)
            row.onChange = { on ->
                if (!on && !MirzaLanguages.canTurnOff(language.id, factory.enabledIds)) {
                    row.post { row.performClick() } // flip back with the switch's own animation
                    Toast.makeText(activity, tr("دست‌کم یک زبان باید روشن بماند.", "Keep at least one language on."), Toast.LENGTH_SHORT).show()
                } else {
                    factory.setAddOnEnabled(language.id, on)
                }
            }
            addView(row)
        }

        addView(toggle(activity, tr("عوض کردن زبان با فاصله", "Switch language with space"), tr("کشیدن فاصله به چپ و راست، زبان را عوض می‌کند", "Sliding the space bar left or right switches the language"), MirzaSpaceLanguage.isOn(activity)) {
            MirzaSpaceLanguage.set(activity, it)
        })

        addView(header(activity, tr("زبان‌های دیگر (به‌زودی)", "More languages (coming soon)")))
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
        val preview = prefs.getBoolean(AskR.string.settings_key_key_press_shows_preview_popup, AskR.bool.settings_default_key_press_shows_preview_popup)
        addView(toggle(activity, tr("نمایش حرف بالای کلید", "Show letter above key"), tr("هنگام زدن هر کلید، حرفش بزرگ بالای آن دیده می‌شود", "A pressed key shows its letter above it"), preview.get()) { preview.set(it) })
        addView(toggle(activity, tr("ردیف عدد", "Number row"), tr("ردیف عددها بالای حرف‌ها", "Digits above the letters"), MirzaNumberRow.isOn(activity)) { MirzaNumberRow.set(activity, it) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(tr("عدد روی حروف", "Digits on the letters"), MirzaTokens.Type.body1))
                addView(activity.text(tr("صفحهٔ علائم عدد دیگر را دارد", "The symbols page has the other digits"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = activity.dp(8) })
            val choices = MirzaLetterDigits.Choice.entries
            addView(segmented(activity, listOf(tr("فارسی", "Persian"), tr("انگلیسی", "English"), tr("خودکار", "Auto")), choices.indexOf(MirzaLetterDigits.choice)) { i ->
                MirzaLetterDigits.set(activity, choices[i])
            })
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
            addView(activity.text(tr("کیبرد یاد می‌گیرد در هر برنامه عدد فارسی می‌زنید یا لاتین", "The keyboard learns whether you type Persian or Latin digits in each app"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        })
        val height = prefs.getInteger(AskR.string.settings_key_zoom_percent_in_portrait, AskR.integer.settings_default_zoom_percent_in_portrait)
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            addView(activity.text(tr("ارتفاع کیبرد", "Keyboard height"), MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = activity.dp(8) })
            addView(segmented(activity, listOf(tr("کوتاه", "Short"), tr("معمولی", "Normal"), tr("بلند", "Tall")), MirzaKeyboardHeight.indexOf(height.get())) { i ->
                height.set(MirzaKeyboardHeight.PERCENTS[i])
            })
        })
        // Spec م۸, ا۵: the size of the writing on the keys (the key height stays the height above), and high contrast.
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            addView(activity.text(tr("اندازهٔ حروف کلید", "Key letter size"), MirzaTokens.Type.body1), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = activity.dp(8) })
            addView(segmented(activity, listOf(tr("ریز", "Small"), tr("متوسط", "Medium"), tr("درشت", "Large")), MirzaKeyFont.PERCENTS.indexOf(MirzaKeyFont.percent(activity)).coerceAtLeast(0)) { i ->
                MirzaKeyFont.set(activity, MirzaKeyFont.PERCENTS[i])
            })
        })
        addView(toggle(activity, tr("کنتراست بالا", "High contrast"), tr("کلیدهای سیاه و سفید با لبهٔ روشن، برای دیدن آسان‌تر", "Black and white keys with a clear edge, easier to see"), MirzaHighContrast.isOn(activity)) {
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
        addView(toggle(activity, tr("پیشنهاد کلمه", "Word suggestions"), tr("سه پیشنهاد بالای کیبرد هنگام تایپ", "Three suggestions above the keys"), suggestions.get()) { suggestions.set(it) })
        val autoPick = prefs.getString(NextWordR.string.settings_key_auto_pick_suggestion_aggressiveness, NextWordR.string.settings_default_auto_pick_suggestion_aggressiveness)
        addView(toggle(activity, tr("اصلاح خودکار", "Auto-correct"), tr("با زدن فاصله، کلمهٔ غلط با بهترین پیشنهاد عوض می‌شود", "Space replaces a misspelled word with the best suggestion"), MirzaAutoCorrect.isOn(autoPick.get())) {
            autoPick.set(MirzaAutoCorrect.valueFor(it))
        })
        // Spec ک۸: the clipboard history stays on this phone; switching it off deletes it.
        addView(toggle(activity, tr("سابقهٔ کلیپ‌بورد", "Clipboard history"), tr("فقط روی همین گوشی؛ با خاموش کردن، همه پاک می‌شود", "On this phone only; turning it off deletes it all"), MirzaClipStore.isHistoryOn(activity)) {
            MirzaClipStore.setHistoryOn(activity, it)
        })
        // Spec ه۳: the occasion's chip (Nowruz, Yalda…) on its own day only; the person can switch it off.
        addView(toggle(activity, tr("مناسبت‌ها", "Occasions"), tr("پیام آمادهٔ نوروز، یلدا و… فقط در روز خودش، بالای کیبرد", "Ready messages for Nowruz, Yalda… on their own day, above the keys"), MirzaOccasions.isOn(activity)) {
            MirzaOccasions.set(activity, it)
        })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = activity.dp(56)
            isClickable = true
            background = pressable(activity)
            setOnClickListener { activity.startActivity(Intent(activity, MirzaUserWordsActivity::class.java)) }
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(activity.text(tr("فرهنگ واژهٔ شخصی", "Personal dictionary"), MirzaTokens.Type.body1))
                addView(activity.text(tr("واژه‌هایی که کیبرد باید بشناسد", "Words the keyboard should know"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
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
                addView(activity.text(tr("نشانی، شبا و… با یک واژهٔ کوتاه؛ «امروز» تاریخ امروز را می‌دهد", "Address, IBAN… behind a short word; «امروز» gives today's date"), MirzaTokens.Type.caption, MirzaTokens.textSecondary))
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

    private fun header(activity: Activity, title: String) = activity.text(title, MirzaTokens.Type.subtitle2).apply {
        setPadding(0, activity.dp(12), 0, activity.dp(4))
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
