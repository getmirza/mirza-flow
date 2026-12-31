package app.getmirza.qalam

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import java.util.Locale

/** What the user chose in «تنظیمات ‹ زبان برنامه». */
enum class LanguageMode { SYSTEM, FA, EN }

/** The language the app speaks. Only these two; any other phone language gets English. */
enum class Lang(val tag: String) { FA("fa"), EN("en") }

/**
 * The app's language (plan step 10ب, owner 4 Nov): Persian or English, from the phone at first and changeable in
 * «تنظیمات». The language of a recording's text, summary and outputs never follows this: they keep the language that
 * was spoken (docs: "output keeps source language").
 *
 * Texts are written as pairs where they are used, [tr]("فارسی", "English"), so both languages are read side by side
 * and can never drift apart. The few texts Android shows by itself (the app's name, the keyboard's name) are in
 * res/values (Persian) and res/values-en (English).
 */
object AppLanguage {
    /**
     * The language in use. Persian until the app has started and read the choice ([init]); unit tests, which never
     * start the app, stay in Persian.
     */
    @Volatile var current: Lang = Lang.FA

    val isFa: Boolean get() = current == Lang.FA

    /** Off in an app that is Persian only (the Persian keyboard, owner 22 Nov): no English screens. English offline dictation models stay (owner, 22 Nov). */
    @Volatile var englishEnabled: Boolean = true

    /**
     * Off in the keyboard (31 Dec 2026): it stays Persian until the person picks English, whatever the phone speaks, so
     * no one's keyboard turns English under them.
     */
    @Volatile var followsPhone: Boolean = true

    /** The language for a choice: SYSTEM is Persian on a Persian phone, English on any other. */
    fun resolve(mode: LanguageMode, phone: Locale): Lang = when {
        !englishEnabled -> Lang.FA
        else -> when (mode) {
        LanguageMode.FA -> Lang.FA
        LanguageMode.EN -> Lang.EN
        LanguageMode.SYSTEM -> if (!followsPhone || phone.language == "fa") Lang.FA else Lang.EN
        }
    }

    /** At app start, before any screen: reads the choice and sets [current]. */
    fun init(context: Context) {
        val prefs = Prefs(context)
        if (!prefs.languageChosen) prefs.language = firstLanguage(prefs.firstOpenAtMs > 0 || prefs.onboardingCompleted)
        current = resolve(prefs.language, phoneLocale(context))
    }

    /**
     * The choice on the first start of a version that has languages (owner, 5 Nov): someone who already used the app
     * stays in Persian, even on a phone set to English, so nothing changes under them; a new install follows the phone.
     */
    fun firstLanguage(usedBefore: Boolean): LanguageMode = if (usedBefore) LanguageMode.FA else LanguageMode.SYSTEM

    /**
     * Makes [context]'s screen use the app's language: texts from res/values, the direction (right to left for
     * Persian), and the default locale for formatting. Called by every screen before it builds its views.
     */
    fun applyTo(context: Context) {
        val locale = Locale.forLanguageTag(current.tag)
        Locale.setDefault(locale)
        val res = context.resources
        val config = Configuration(res.configuration)
        config.setLocale(locale)
        config.setLayoutDirection(locale)
        @Suppress("DEPRECATION")
        res.updateConfiguration(config, res.displayMetrics)
    }

    /** The user picked another language: remember it, tell Android (13+ keeps it per app), and take it from now. */
    fun choose(context: Context, mode: LanguageMode) {
        Prefs(context).language = mode
        current = resolve(mode, phoneLocale(context))
        if (Build.VERSION.SDK_INT >= 33) {
            val tags = if (mode == LanguageMode.SYSTEM) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(current.tag)
            runCatching { context.getSystemService(LocaleManager::class.java).applicationLocales = tags }
        }
        Monitoring.event("language_chosen", mapOf("mode" to mode.name.lowercase(), "lang" to current.tag))
    }

    /** The phone's own language, not the one this app may have set for itself. */
    private fun phoneLocale(context: Context): Locale =
        if (Build.VERSION.SDK_INT >= 33) {
            context.getSystemService(LocaleManager::class.java).systemLocales.get(0) ?: Locale.getDefault()
        } else {
            android.content.res.Resources.getSystem().configuration.locales.get(0) ?: Locale.getDefault()
        }
}

/** Right to left for Persian, left to right for English: every screen's direction. */
val appLayoutDirection: Int get() = if (AppLanguage.isFa) android.view.View.LAYOUT_DIRECTION_RTL else android.view.View.LAYOUT_DIRECTION_LTR

/** A text in the app's language: [fa] when the app speaks Persian, [en] when it speaks English; the server may reword it ([RemoteWords]). */
fun tr(fa: String, en: String): String = RemoteWords.of(if (AppLanguage.isFa) fa else en)

/** A text that is the same in both languages. Every text a person reads goes through one of the two (RemoteWordsCoverageTest). */
fun tr(text: String): String = RemoteWords.of(text)
