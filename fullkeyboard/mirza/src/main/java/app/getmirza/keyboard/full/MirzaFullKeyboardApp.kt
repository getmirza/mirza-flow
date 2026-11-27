package app.getmirza.keyboard.full

import android.content.SharedPreferences
import android.content.res.Configuration
import app.getmirza.keyboard.startMirzaKeyboard
import app.getmirza.qalam.AppIdentity
import app.getmirza.qalam.AppName
import app.getmirza.qalam.DirectBoot
import app.getmirza.qalam.KeyboardSettingsExtras
import app.getmirza.qalam.Monitoring
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import com.anysoftkeyboard.saywhat.PublicNotice
import com.menny.android.anysoftkeyboard.AnyApplication

/**
 * Application class for «کیبرد کامل میرزا» (app.getmirza.keyboard.full).
 * Extends [AnyApplication] so AnySoftKeyboard's keyboard, dictionary, theme and gesture factories work,
 * and boots Mirza's shared dictation, sign-in, subscription and offline-model stack via [startMirzaKeyboard].
 */
class MirzaFullKeyboardApp : AnyApplication() {
    override fun onCreate() {
        super.onCreate()
        MirzaOneSystemEntry.start(this) // one keyboard in the phone's list, cleared before the keyboard ever opens
        applyInitialKeyboardDefaults()
        syncSystemTheme()
        KeyboardSettingsExtras.sections = MirzaKeysSettings::sections
        // Trust (spec ا۱, ا۳, ا۶): the usage switch and private mode gate every usage event; word reports ask once.
        MirzaPrivacy.loadUsage(this)
        MirzaPrivacy.installUsageGate()
        MirzaWordReports.start(this)
        MirzaToneStore.load(this) // «لحن‌یاد» (spec ص۹): off until the person turns it on
        KeyboardSettingsExtras.onShown = MirzaWordReports::askOnce
        // The keyboard's own inner settings never show (owner, 24 Nov): every way into them opens Mirza's settings.
        com.anysoftkeyboard.ui.settings.MainSettingsActivity.sMirzaSettings =
            android.content.Intent(app.getmirza.qalam.VoicePanel.ACTION_SETTINGS).setPackage(packageName)
        // An older version's «contacts permission» notification opened the engine's "Welcome" page (owner, 26 Nov).
        notifier(this).cancel(com.anysoftkeyboard.notification.NotificationIds.RequestContactsPermission)
        MirzaNumberRow.load(this)
        MirzaSpaceLanguage.load(this)
        // Content packs (U2). The half-space, typo and next-word tables are read when the keyboard service starts
        // (MirzaPacks.installTables), not here: a start for background work reads no pack (keyboard/UPDATES.md).
        MirzaPacks.init(this)
        // Speed on people's phones (owner, 24 Nov: "a bit slow"): every 200 letters, the median and worst 5%.
        com.anysoftkeyboard.mirza.MirzaSpeed.sink = com.anysoftkeyboard.mirza.MirzaSpeed.Sink { _, stats ->
            Monitoring.event("keyboard_speed", MirzaSpeedReport.props(stats, com.anysoftkeyboard.mirza.MirzaSpeed.frameCounts()))
        }
        DirectBoot.whenUnlocked(this) {
            startMirzaKeyboard(this, betaUpdateUrl = MirzaUpdateConfig.BETA_LIST)
            AppIdentity.displayName = AppName("کیبرد فارسی میرزا", "Mirza Persian Keyboard")
            MirzaUpdates.start(this)
            MirzaPacks.start(this)
        }
    }

    /** Keep ASK's holiday banners and easter-egg strip actions out of Mirza's 5-button top bar. */
    override fun createPublicNotices(): List<PublicNotice> = emptyList()

    /** Mirza reports crashes through Sentry ([startMirzaKeyboard]), not ASK's Chewbacca or Dragons alerts. */
    override fun onSharedPreferencesReady(sp: SharedPreferences) {
        // Intentionally skip ASK's Chewbacca crash handler and TesterNotification ("Here be dragons").
    }

    /**
     * On first launch, enable and order Persian first, then English, then Arabic.
     * ASK loads its built-in English pack before external receivers, so without explicit ordering
     * English would appear first instead of Persian.
     */
    private fun applyInitialKeyboardDefaults() {
        val sp = DirectBootAwareSharedPreferences.create(this)
        if (sp.getBoolean(PREF_DEFAULTS_APPLIED, false)) return
        val factory = getKeyboardFactory(this)
        // Populate the add-on registry before ordering; setAddOnIdsOrder ignores unloaded IDs.
        factory.allAddOns
        val defaultOrder = listOf(PERSIAN_KEYBOARD_ID, ENGLISH_KEYBOARD_ID, ARABIC_KEYBOARD_ID)
        for (id in defaultOrder) {
            factory.setAddOnEnabled(id, true)
        }
        factory.setAddOnIdsOrder(defaultOrder)
        sp.edit().putBoolean(PREF_DEFAULTS_APPLIED, true).apply()
    }

    /** Match ASK's Mirza keyboard theme to the phone's light/dark appearance and the high-contrast setting. */
    fun syncSystemTheme() = MirzaLook.apply(this)

    companion object {
        /** The voice panel's «ظاهر کیبرد» setting (phone / light / dark), so keys, bar and voice panel always match. */
        fun isDarkLook(context: android.content.Context): Boolean {
            val phoneDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            val look = runCatching { app.getmirza.qalam.Prefs(context).keyboardLook }.getOrDefault(app.getmirza.qalam.KeyboardLook.PHONE)
            return when (look) {
                app.getmirza.qalam.KeyboardLook.DARK -> true
                app.getmirza.qalam.KeyboardLook.LIGHT -> false
                app.getmirza.qalam.KeyboardLook.PHONE -> phoneDark
            }
        }

        private const val PREF_DEFAULTS_APPLIED = "mirza_full_keyboard_defaults_v2"
        const val PERSIAN_KEYBOARD_ID = "57fe6e29-f514-4ae8-a268-88fe2c1d8332"
        const val ENGLISH_KEYBOARD_ID = "c7535083-4fe6-49dc-81aa-c5438a1a343a"
        const val ARABIC_KEYBOARD_ID = "141e77eb-bbe9-4e04-b1cc-8b6fd99a5f09"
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
