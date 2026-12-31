package app.getmirza.keyboard.full

import android.content.SharedPreferences
import android.content.res.Configuration
import app.getmirza.keyboard.startMirzaKeyboard
import app.getmirza.qalam.AppIdentity
import app.getmirza.qalam.AppName
import app.getmirza.qalam.DirectBoot
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.QualityHub
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.anysoftkeyboard.saywhat.PublicNotice
import com.menny.android.anysoftkeyboard.AnyApplication

/**
 * Application class for «کیبورد کامل میرزا» (app.getmirza.keyboard.full).
 * Extends [AnyApplication] so AnySoftKeyboard's keyboard, dictionary, theme and gesture factories work,
 * and boots Mirza's shared dictation, sign-in, subscription and offline-model stack via [startMirzaKeyboard].
 */
class MirzaFullKeyboardApp : AnyApplication(), androidx.work.Configuration.Provider {
    // A process started before the first unlock after a reboot has no WorkManager (its startup provider is not
    // direct-boot aware) and crashed at the unlock (GlitchTip, 23 Dec 2026): it now starts on first use.
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder().build()

    override fun onCreate() {
        super.onCreate()
        MirzaOneSystemEntry.start(this) // one keyboard in the phone's list, cleared before the keyboard ever opens
        MirzaLanguageDefaults.apply(this)
        syncSystemTheme()
        KeyboardSettingsExtras.sections = MirzaKeysSettings::sections
        // Trust (spec ا۱, ا۳, ا۶): the usage switch and private mode gate every usage event; word reports ask once.
        MirzaPrivacy.loadUsage(this)
        MirzaPrivacy.installUsageGate()
        // Keyboard quality counters (keyboard/QUALITY_TELEMETRY.md): off unless the build flag and the person's switch are on.
        QualityHub.install(this, "full", app.getmirza.keyboard.BuildConfig.QUALITY_TELEMETRY, app.getmirza.keyboard.BuildConfig.VERSION_NAME)
        MirzaWordReports.start(this)
        app.getmirza.keyboard.KeyboardActivity.afterHome = { a -> if (!app.getmirza.qalam.QualityNotice.showOnce(a) { MirzaContactsAccess.offerOnce(a) }) MirzaContactsAccess.offerOnce(a) } // contact names: asked once, after the first run (owner, 19 Dec 2026)
        MirzaToneStore.load(this) // «لحن‌یاد» (spec ص۹): off until the person turns it on
        KeyboardSettingsExtras.topCard = MirzaWordReports::consentCard
        // The keyboard's own inner settings never show (owner, 24 Nov): every way into them opens Mirza's settings.
        com.anysoftkeyboard.ui.settings.MainSettingsActivity.sMirzaSettings =
            android.content.Intent(app.getmirza.qalam.VoicePanel.ACTION_SETTINGS).setPackage(packageName)
        // An older version's «contacts permission» notification opened the engine's "Welcome" page (owner, 26 Nov).
        notifier(this).cancel(com.anysoftkeyboard.notification.NotificationIds.RequestContactsPermission)
        MirzaPreviousKeyboard.rememberPrevious(this) // before the person makes Mirza the phone's keyboard
        MirzaKeyboardProfile.resolve(this)
        KeyboardSettingsExtras.previousKeyboard = MirzaPreviousKeyboard
        KeyboardSettingsExtras.models = MirzaModelsPage
        MirzaNumberRow.load(this)
        MirzaLetterDigits.load(this)
        MirzaSpaceLanguage.load(this)
        MirzaPersianLayout.load(this)
        MirzaKeyBorders.load(this)
        MirzaKeyboardProfile.refreshSoftIcons(this)
        MirzaSymbolsLayout.load(this)
        MirzaPreviewHold.load(this)
        MirzaNumberPage.load(this)
        MirzaDeleteSpeed.load(this)
        // Content packs (U2). The half-space, typo and next-word tables are read when the keyboard service starts
        // (MirzaPacks.installTables), not here: a start for background work reads no pack (keyboard/UPDATES.md).
        MirzaPacks.init(this)
        // The languages to speak in are the ones that are on (owner, 31 Dec 2026).
        app.getmirza.qalam.OfflineModels.enabledLanguages = MirzaLanguages::enabledCodes
        MirzaLanguageDicts.install(this) // the added languages' word lists come from the site, not the APK
        // The language model's next words (a test build's model, MIRZA_FORK.md): the keyboard service loads it.
        MirzaNextWordLm.allowed = true
        // A «صدای من» recording that waited for its model when the app was closed (owner, 15 Dec 2026).
        app.getmirza.qalam.OwnVoiceRow.resume(this)
        // Speed on people's phones (owner, 24 Nov: "a bit slow"): every 200 letters, the median and worst 5%.
        com.anysoftkeyboard.mirza.MirzaSpeed.sink = com.anysoftkeyboard.mirza.MirzaSpeed.Sink { _, stats ->
            Monitoring.event("keyboard_speed", MirzaSpeedReport.props(stats, com.anysoftkeyboard.mirza.MirzaSpeed.frameCounts()))
        }
        DirectBoot.whenUnlocked(this) {
            AppIdentity.findsWay = true // before the start: it may open the first link
            startMirzaKeyboard(this, betaUpdateUrl = MirzaUpdateConfig.BETA_LIST)
            AppIdentity.displayName = AppName("کیبورد صوتی فارسی میرزا", "کیبورد صوتی فارسی میرزا")
            MirzaUpdates.start(this)
            MirzaPacks.start(this)
            // The keyboard's settings live on the account (owner, 22 Dec 2026): a change is saved, the first run offers them.
            KeyboardSettingsExtras.accountSettings = MirzaAccountSettingsOffer
            MirzaSettingsSync.get(this).maybeSync()
        }
    }

    /** Keep ASK's holiday banners and easter-egg strip actions out of Mirza's 5-button top bar. */
    override fun createPublicNotices(): List<PublicNotice> = emptyList()

    /** Mirza reports crashes through Sentry ([startMirzaKeyboard]), not ASK's Chewbacca or Dragons alerts. */
    override fun onSharedPreferencesReady(sp: SharedPreferences) {
        // Intentionally skip ASK's Chewbacca crash handler and TesterNotification ("Here be dragons").
    }

    /** Match ASK's Mirza keyboard theme to the phone's light/dark appearance and the high-contrast setting. */
    fun syncSystemTheme() = MirzaLook.apply(this)

    companion object {
        /** The voice panel's «ظاهر کیبورد» setting (phone / light / dark), so keys, bar and voice panel always match. */
        fun isDarkLook(context: android.content.Context): Boolean {
            val phoneDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val look = runCatching { app.getmirza.qalam.Prefs(context).keyboardLook }.getOrDefault(app.getmirza.qalam.KeyboardLook.PHONE)
            return when (look) {
                app.getmirza.qalam.KeyboardLook.DARK -> true
                app.getmirza.qalam.KeyboardLook.LIGHT -> false
                app.getmirza.qalam.KeyboardLook.PHONE -> phoneDark
            }
        }

        const val PERSIAN_KEYBOARD_ID = "57fe6e29-f514-4ae8-a268-88fe2c1d8332"
        const val ENGLISH_KEYBOARD_ID = "c7535083-4fe6-49dc-81aa-c5438a1a343a"
        const val ARABIC_KEYBOARD_ID = "141e77eb-bbe9-4e04-b1cc-8b6fd99a5f09"
        const val TURKISH_KEYBOARD_ID = "9416caed-c83a-4d8f-baa4-5aa024a23d8f"
        const val GERMAN_KEYBOARD_ID = "3c4f9386-5a8d-4cce-be69-1e73e5907ba6"
        const val FRENCH_KEYBOARD_ID = "699d8ac7-25ff-4c58-8d1a-4420783cbd81"
        const val RUSSIAN_KEYBOARD_ID = "06724cef-91f7-4f34-b709-d77f214a0346"
        const val AZERBAIJANI_KEYBOARD_ID = "df4da69a-9e3c-4043-816d-f703df30ca47"
        const val SORANI_KEYBOARD_ID = "a680671c-4e9e-4e88-b5c9-da7d7bf8ce74"
        const val PASHTO_KEYBOARD_ID = "1a2ec7bf-a8fe-4c36-8b58-469692a997d1"
        const val URDU_KEYBOARD_ID = "853cedd1-26e8-4685-8c7b-de22c3b1815e"
        const val SPANISH_KEYBOARD_ID = "1143bf1e-f5fd-4a32-9c0d-10014d512371"
        const val ITALIAN_KEYBOARD_ID = "e1b99b9b-e4e4-479d-b3e1-545e7da5b961"
        const val PORTUGUESE_KEYBOARD_ID = "1f22ab59-c341-4c59-8af8-94d10608bbf7"
        const val DUTCH_KEYBOARD_ID = "7e95f07f-2b36-4166-9183-f5c8d3163de0"
        const val POLISH_KEYBOARD_ID = "70e58fc1-ea67-4bb5-b9aa-e756d8eda594"
        const val UKRAINIAN_KEYBOARD_ID = "de3bbdcf-8089-4451-a0cc-38216360e9ee"
        const val HINDI_KEYBOARD_ID = "7ad2f5fe-8cf1-400c-9100-e6fa7cc4b7b0"
        const val INDONESIAN_KEYBOARD_ID = "91ac794b-f987-40c5-9e97-c6207c49af2c"
        const val SWEDISH_KEYBOARD_ID = "3865de83-a68a-490b-a272-fbfb742f60a4"
        const val ROMANIAN_KEYBOARD_ID = "c8619204-52ef-4d0d-b27d-4a82a2ed7320"
        const val CZECH_KEYBOARD_ID = "99596c3c-bbdb-4ba9-a784-2657d79bc7d8"
        const val GREEK_KEYBOARD_ID = "ccf25512-1729-4706-a0eb-b558bb1ca678"
        const val HEBREW_KEYBOARD_ID = "448f35e2-8043-4a14-ba88-a1bb6b5c340a"
        // new-language: ids above this line (addons/scripts/new_language.py)
        const val THEME_MIRZA_DARK = "f4b8c1d0-6a9e-4b3a-9d21-100000000001"
        const val THEME_MIRZA_LIGHT = "f4b8c1d0-6a9e-4b3a-9d21-100000000002"
    }
}

/** The usage event of the speed meter: p50/p95 per measurement, and the share of slow frames. */
object MirzaSpeedReport {
    fun props(stats: Array<LongArray>, frames: LongArray): Map<String, Any?> {
        val out = linkedMapOf<String, Any?>()
        com.anysoftkeyboard.mirza.MirzaSpeed.NAMES.forEachIndexed { i, name ->
            if (stats[i][0] > 0) {
                out["${name}_p50"] = stats[i][1]
                out["${name}_p95"] = stats[i][2]
            }
        }
        if (frames[0] > 0) out["slow_frames_pct"] = Math.round(frames[1] * 1000.0 / frames[0]) / 10.0
        return out
    }
}
