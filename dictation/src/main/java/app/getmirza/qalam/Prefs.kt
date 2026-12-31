package app.getmirza.qalam

import android.content.Context

/** App-private settings. Never backed up (allowBackup=false). */
class Prefs(private val context: Context) {
    private val prefs = context.getSharedPreferences("mirza_flow", Context.MODE_PRIVATE)

    var accessToken: String
        get() = prefs.getString(KEY_ACCESS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ACCESS, value).apply()

    var refreshToken: String
        get() = prefs.getString(KEY_REFRESH, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_REFRESH, value).apply()

    /**
     * Keeps a renewed sign-in as one synchronous write. The sign-in server accepts each refresh token once, so the
     * new pair must be on disk before anything else runs: a lost pair means the next renewal sends a spent token and
     * the user is signed out. [refresh] empty keeps the saved one, and so does [clientId] (a renewal passes none).
     */
    fun saveSession(access: String, refresh: String, clientId: String = "") {
        prefs.edit().putString(KEY_ACCESS, access).apply {
            if (refresh.isNotEmpty()) putString(KEY_REFRESH, refresh)
            if (clientId.isNotEmpty()) putString(KEY_CLIENT_ID, clientId)
        }.commit()
    }

    /** A sign-out, written at once: the app may be closed right after it (owner, 16 Dec 2026). */
    fun clearSession() {
        prefs.edit().putString(KEY_ACCESS, "").putString(KEY_REFRESH, "").putString(KEY_CLIENT_ID, "").commit()
    }

    /**
     * The name the session was signed in under at the sign-in server ([AppIdentity.clientId]); a renewal must use the
     * same one. Empty for a session saved before the keyboard app had its own name: that one is "mirza-flow".
     */
    var sessionClientId: String
        get() = prefs.getString(KEY_CLIENT_ID, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_CLIENT_ID, value).apply()

    /** The sign-in server's last DPoP nonce ([Dpop]); empty until it gives one. */
    var dpopNonce: String
        get() = prefs.getString("dpop_nonce", "").orEmpty()
        set(value) = prefs.edit().putString("dpop_nonce", value).apply()

    /** Seconds the sign-in server's clock is ahead of this phone's ([Dpop]); 0 while they agree. */
    var dpopClockOffset: Long
        get() = prefs.getLong("dpop_clock_offset", 0L)
        set(value) = prefs.edit().putLong("dpop_clock_offset", value).apply()

    /** True once this install's proof key was made in the Android Keystore ([AndroidDpopKeys]). Written at once, as the session is. */
    var dpopKeyInKeystore: Boolean
        get() = prefs.getBoolean("dpop_key_in_keystore", false)
        set(value) = prefs.edit().putBoolean("dpop_key_in_keystore", value).commit().let { }

    /** The proof key of a phone whose Keystore would not make or use one ([AndroidDpopKeys]); empty otherwise. */
    var dpopSoftwareKey: String
        get() = prefs.getString("dpop_software_key", "").orEmpty()
        set(value) = prefs.edit().putString("dpop_software_key", value).commit().let { }

    /** The voice screen has said once what «فارسی بگو، انگلیسی بنویس» does (owner, 27 Nov). */
    /** Keyboard quality statistics, counts and timings only (keyboard/QUALITY_TELEMETRY.md): on by default (owner, 19 and 22 Dec 2026); the person can turn them off in the privacy page. */
    val hasQualityChoice: Boolean
        get() = prefs.contains("mirza_quality_stats_v3_actions") ||
            prefs.contains("mirza_quality_stats_v3") || prefs.contains("mirza_quality_stats")

    var qualityStats: Boolean
        get() = prefs.getBoolean("mirza_quality_stats_v3_actions",
            prefs.getBoolean("mirza_quality_stats_v3", prefs.getBoolean("mirza_quality_stats", true)))
        set(value) = prefs.edit().putBoolean("mirza_quality_stats_v3_actions", value).apply()

    /**
     * The detailed keyboard trace (docs/KEYBOARD_TRACE_V2_2026-12.md): key identity, where the finger landed and the
     * text of corrections. Off in a release until the person ticks the box in the privacy text (on by default only in an «-alpha» test build); unticking deletes the id below.
     */
    var qualityDetail: Boolean
        get() = prefs.getBoolean("mirza_quality_detail", detailDefault)
        set(value) = prefs.edit().putBoolean("mirza_quality_detail", value).apply()

    /** The person was shown the aggregate-only v3 choice. Legacy defaults never grant consent. */
    var qualityNoticeShown: Boolean
        get() = prefs.getBoolean("mirza_quality_notice_v3_actions", false)
        set(value) = prefs.edit().putBoolean("mirza_quality_notice_v3_actions", value).apply()

    /** The one-time «on» of an alpha test build was applied (see QualityHub.install). */
    var detailAlphaApplied: Boolean
        get() = prefs.getBoolean("mirza_quality_detail_alpha_applied", false)
        set(value) = prefs.edit().putBoolean("mirza_quality_detail_alpha_applied", value).apply()

    /** The random id of the detailed trace ([TraceIdKeeper]); null while the box is unticked. */
    var qualityTraceId: String?
        get() = prefs.getString("mirza_quality_trace_id", null)
        set(value) = prefs.edit().apply { if (value == null) remove("mirza_quality_trace_id") else putString("mirza_quality_trace_id", value) }.apply()

    var qualityTraceIdAt: Long
        get() = prefs.getLong("mirza_quality_trace_id_at", 0L)
        set(value) = prefs.edit().putLong("mirza_quality_trace_id_at", value).apply()

    var englishToolExplained: Boolean
        get() = prefs.getBoolean("english_tool_explained", false)
        set(value) = prefs.edit().putBoolean("english_tool_explained", value).apply()

    /** The server ended the session (a refused renewal): the next screen explains it once, then clears this. */
    var sessionEndedNotice: Boolean
        get() = prefs.getBoolean("session_ended_notice", false)
        set(value) = prefs.edit().putBoolean("session_ended_notice", value).apply()

    var apiBase: String
        get() = prefs.getString(KEY_API_BASE, DEFAULT_API_BASE).orEmpty().ifEmpty { DEFAULT_API_BASE }
        set(value) = prefs.edit().putString(KEY_API_BASE, value.trim()).apply()

    /** Developer's choice (owner, 27 Dec 2026): the live dictation link goes through the server in Iran. */
    var dictationViaIran: Boolean
        get() = prefs.getBoolean("dictation_via_iran", false)
        set(value) = prefs.edit().putBoolean("dictation_via_iran", value).apply()

    /** When false, raw transcript is inserted without the LLM cleanup step. */
    var cleanupEnabled: Boolean
        get() = prefs.getBoolean(KEY_CLEANUP, true)
        set(value) = prefs.edit().putBoolean(KEY_CLEANUP, value).apply()

    /** The keyboard's look (KeyboardLook); follows the phone by default. */
    var keyboardLook: KeyboardLook
        get() = KeyboardLook.entries.getOrElse(prefs.getInt("keyboard_look", 0)) { KeyboardLook.PHONE }
        set(value) = prefs.edit().putInt("keyboard_look", value.ordinal).apply()

    /**
     * Cleanup always runs in "speed" mode (owner, 4 Dec: the fast model only; the «دقیق» choice is gone). A value stored
     * by an older build is ignored, so the stored key stays harmless.
     */
    var cleanupMode: String
        get() = "speed"
        set(@Suppress("UNUSED_PARAMETER") value) = Unit

    var oauthState: String
        get() = prefs.getString(KEY_OAUTH_STATE, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OAUTH_STATE, value).apply()

    /** When the Telegram app's sign-in started; 0 when none is under way ([SignIn.telegramReturnFits]). */
    var telegramSignInAt: Long
        get() = prefs.getLong("telegram_sign_in_at", 0L)
        set(value) = prefs.edit().putLong("telegram_sign_in_at", value).apply()

    var oauthCodeVerifier: String
        get() = prefs.getString(KEY_OAUTH_VERIFIER, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_OAUTH_VERIFIER, value).apply()

    var userDisplayName: String
        get() = prefs.getString(KEY_USER_NAME, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_USER_NAME, value).apply()

    /** Floating dictation bubble over other apps (needs overlay + accessibility). */
    var bubbleEnabled: Boolean
        get() = prefs.getBoolean(KEY_BUBBLE, true)
        set(value) = prefs.edit().putBoolean(KEY_BUBBLE, value).apply()

    /** Light or dark screens; by default the app follows the phone. The choice is in the account page. */
    var appearance: AppearanceMode
        get() = AppearanceMode.entries.getOrElse(prefs.getInt("appearance", AppearanceMode.SYSTEM.ordinal)) { AppearanceMode.SYSTEM }
        set(value) = prefs.edit().putInt("appearance", value.ordinal).apply()

    /** Which calendar dates are written in; by default it follows the phone's language and region. */
    /** «زبان برنامه» in «تنظیمات» ([AppLanguage]); like the phone at first. */
    /** True once a language was set (chosen, or decided on the first start of a version with languages). */
    val languageChosen: Boolean get() = prefs.contains("language")

    var language: LanguageMode
        get() = LanguageMode.entries.getOrElse(prefs.getInt("language", LanguageMode.SYSTEM.ordinal)) { LanguageMode.SYSTEM }
        set(value) = prefs.edit().putInt("language", value.ordinal).apply()

    var calendar: CalendarMode
        get() = CalendarMode.entries.getOrElse(prefs.getInt("calendar", CalendarMode.AUTO.ordinal)) { CalendarMode.AUTO }
        set(value) = prefs.edit().putInt("calendar", value.ordinal).apply()

    /** True when dates should be written in the Jalali calendar (see [Dates.usesJalali]). */
    fun usesJalali(): Boolean = Dates.usesJalali(calendar, java.util.Locale.forLanguageTag(AppLanguage.current.tag))

    /** True once the user closed the "راه‌اندازی" card on Home (bubble and keyboard setup). */
    /** «ضبط‌های قبلی» in the library was answered «لازم نیست». */
    var olderRecordingsCardClosed: Boolean
        get() = prefs.getBoolean("older_recordings_card_closed", false)
        set(value) = prefs.edit().putBoolean("older_recordings_card_closed", value).apply()

    var setupCardClosed: Boolean
        get() = prefs.getBoolean("setup_card_closed", false)
        set(value) = prefs.edit().putBoolean("setup_card_closed", value).apply()

    /** How often Mirza Qalam said «hold the record button»; set to its limit once the user has held it. */
    var recordHoldHints: Int
        get() = prefs.getInt("record_hold_hints", 0)
        set(value) = prefs.edit().putInt("record_hold_hints", value).apply()

    /** True once the recordings of the old recorder (before 0.9.35) were moved into the recordings folder. */
    var legacyRecordingsMoved: Boolean
        get() = prefs.getBoolean("legacy_recordings_moved", false)
        set(value) = prefs.edit().putBoolean("legacy_recordings_moved", value).apply()

    /** A random id for this installation, for the usage events; it says nothing about the person. */
    val installId: String
        get() = prefs.getString("install_id", null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString("install_id", it).apply()
        }

    /** The account's user id (from the sign-in token), for error reports and usage events; never a name or number. */
    var userId: String
        get() = prefs.getString("user_id", "").orEmpty()
        set(value) = prefs.edit().putString("user_id", value).apply()

    /**
     * The last subscription status read from the server, as «user id, newline, JSON», so the keyboard app's status
     * card can show it at once while it reads it again (owner, 1 Dec: the card was empty while loading).
     */
    var subscriptionCache: String
        get() = prefs.getString("subscription_cache", "").orEmpty()
        set(value) = prefs.edit().putString("subscription_cache", value).apply()

    /**
     * The gift («gift») or a package («plan») ran out since it was last seen active; empty otherwise. The keyboard
     * app's Settings shows a card about it until «اشتراک‌ها» is opened (owner, 1 Dec).
     */
    var subscriptionEnded: String
        // Kept as «user id, newline, value», so another account on this phone is not told (merge review, 3 Dec).
        get() = prefs.getString("subscription_ended", "").orEmpty().let { raw ->
            if ('\n' !in raw) "" else raw.substringAfter('\n').takeIf { raw.substringBefore('\n') == userId }.orEmpty()
        }
        set(value) = prefs.edit().putString("subscription_ended", if (value.isEmpty()) "" else "$userId\n$value").apply()

    /**
     * The account whose library record and conversations are kept on this phone ([userId] at the time). Empty until the
     * first signed-in run after this was added; then it takes the signed-in account as it is.
     */
    var dataOwner: String
        get() = prefs.getString("data_owner", "").orEmpty()
        set(value) = prefs.edit().putString("data_owner", value).commit().let { }

    /** Draft of the words on the recording page while recording; the audio goes to the Mirza server for it. */
    var liveTextWhileRecording: Boolean
        get() = prefs.getBoolean(KEY_LIVE_TEXT, true)
        set(value) = prefs.edit().putBoolean(KEY_LIVE_TEXT, value).apply()

    /**
     * The first time, the online-meeting steps are explained before Android asks for the screen-share permission.
     * A new key since 0.15.1: the text changed (internet calls give only your own voice), so everyone sees it once more.
     */
    var onlineMeetingExplained: Boolean
        get() = prefs.getBoolean("online_meeting_explained_v2", false)
        set(value) = prefs.edit().putBoolean("online_meeting_explained_v2", value).apply()

    /** When «اعلان ضبط خاموش است» was last shown (ms); it shows at most once a day. */
    var notificationsExplainedAt: Long
        get() = prefs.getLong("notifications_explained_at", 0L)
        set(value) = prefs.edit().putLong("notifications_explained_at", value).apply()

    /**
     * When automatic text began on this phone (the first start of 0.10.2), in seconds. Recordings made after it get
     * their text by themselves, also when the user signs in later; older ones keep their «گرفتن متن» button.
     */
    var autoTextSinceSec: Long
        get() = prefs.getLong("auto_text_since", 0L)
        set(value) = prefs.edit().putLong("auto_text_since", value).apply()

    /** Last dragged bubble position in pixels; -1 means default placement. */
    var bubbleX: Int
        get() = prefs.getInt(KEY_BUBBLE_X, -1)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_X, value).apply()

    var bubbleY: Int
        get() = prefs.getInt(KEY_BUBBLE_Y, -1)
        set(value) = prefs.edit().putInt(KEY_BUBBLE_Y, value).apply()

    /** The first-run funnel's steps and dead ends already sent ([FirstRun]), one per line; never any text. */
    var firstRunSent: String
        get() = prefs.getString("first_run_sent", "").orEmpty()
        set(value) = prefs.edit().putString("first_run_sent", value).apply()

    /** When the app was first opened (ms); 0 until then. The start of "time to first dictation". */
    var firstOpenAtMs: Long
        get() = prefs.getLong("first_open_at_ms", 0L)
        set(value) = prefs.edit().putLong("first_open_at_ms", value).apply()

    /** The library new files go into and the «کتابخانه» page shows ([Library]); today always the main one. */
    var activeLibrary: String
        get() = prefs.getString("active_library", "main").orEmpty().ifEmpty { "main" }
        set(value) = prefs.edit().putString("active_library", value).apply()

    /**
     * «همگام‌سازی کتابخانه»: the names, dates and states of the library's files are kept in the signed-in account, so a
     * new phone or a reinstall gets the list back. Never the audio itself (that goes only when the user asks for a text).
     * On by default; off sends nothing at all.
     */
    var librarySync: Boolean
        get() = prefs.getBoolean("library_sync", true)
        set(value) = prefs.edit().putBoolean("library_sync", value).apply()

    /** The first-run step on screen (OnboardingScreen.Step name), so a rebuilt page goes on where it was. */
    var onboardingStep: String
        get() = prefs.getString("onboarding_step", "").orEmpty()
        set(value) = prefs.edit().putString("onboarding_step", value).apply()

    /** True once the first dictation that reached text was counted («aha»); counted once per install. */
    var firstDictationCounted: Boolean
        get() = prefs.getBoolean("first_dictation_counted", false)
        set(value) = prefs.edit().putBoolean("first_dictation_counted", value).apply()

    /** The first run's bubble choice («دکمه‌ی شناور»): kept until the run ends, so a rebuilt page still has it. */
    var onboardingBubble: Boolean
        get() = prefs.getBoolean("onboarding_bubble", false)
        set(value) = prefs.edit().putBoolean("onboarding_bubble", value).apply()

    /** True once the first run (welcome to ready) was finished. */
    var onboardingCompleted: Boolean
        get() = prefs.getBoolean(KEY_ONBOARDING_COMPLETED, false)
        set(value) = prefs.edit().putBoolean(KEY_ONBOARDING_COMPLETED, value).apply()

    /** Route dictation through the local model. Only meaningful once the model is downloaded. */
    var useOfflineModel: Boolean
        get() = prefs.getBoolean(KEY_OFFLINE, false)
        set(value) = prefs.edit().putBoolean(KEY_OFFLINE, value).apply()

    /** The developer switch of this account ([DevReport]), as the server last said it. */
    var developer: Boolean
        get() = prefs.getBoolean("developer", false)
        set(value) = prefs.edit().putBoolean("developer", value).apply()

    /** This account is offered the alpha versions too (owner, 28 Dec 2026), as the server last said it. */
    var alphaUpdates: Boolean
        get() = prefs.getBoolean("alpha_updates", false)
        set(value) = prefs.edit().putBoolean("alpha_updates", value).apply()

    /** The red mark under an unknown word, switched on for this account by the server (owner, 31 Dec 2026). */
    var spellMarks: Boolean
        get() = prefs.getBoolean("spell_marks", false)
        set(value) = prefs.edit().putBoolean("spell_marks", value).apply()

    /** The last device report the server took ([DeviceReport]). */
    var deviceReported: String
        get() = prefs.getString("device_reported", "").orEmpty()
        set(value) = prefs.edit().putString("device_reported", value).apply()

    /** The last dictations' link records, one per line, newest last (developer accounts only). */
    var devLinks: String
        get() = prefs.getString("dev_links", "").orEmpty()
        set(value) = prefs.edit().putString("dev_links", value).apply()

    /** Reports the server has not taken yet ([KeptReports]). */
    var keptReports: String
        get() = prefs.getString("kept_reports", "").orEmpty()
        set(value) = prefs.edit().putString("kept_reports", value).apply()

    /** Write the diagnostic log to a file. On by default in debug builds, off in releases until the user turns it on. */
    var debugLog: Boolean
        get() = prefs.getBoolean(KEY_DEBUG_LOG, AppIdentity.debug)
        set(value) = prefs.edit().putBoolean(KEY_DEBUG_LOG, value).apply()

    /**
     * False only when the phone is on no network. Not Android's own check of the internet: that asks a Google address,
     * which some lines in Iran do not reach. Unknown counts as a network.
     */
    fun hasNetwork(): Boolean = runCatching {
        context.getSystemService(android.net.ConnectivityManager::class.java).activeNetwork != null
    }.getOrDefault(true)

    /** True when the model file exists in the external models dir or internal storage. */
    fun isOfflineModelDownloaded(): Boolean = OfflineSetup.isReady(context)

    companion object {
        /** On for the owner's test builds (an «-alpha» version, owner 19 Dec 2026), off in every release; set by QualityHub.install. A stored choice always wins. */
        @Volatile var detailDefault = false
        const val DEFAULT_API_BASE = "https://getmirza.ir/api/ai/v1"
        private const val KEY_ACCESS = "usso_access"
        private const val KEY_REFRESH = "usso_refresh"
        private const val KEY_CLIENT_ID = "usso_client_id"
        private const val KEY_API_BASE = "api_base"
        private const val KEY_CLEANUP = "cleanup"
        private const val KEY_OAUTH_STATE = "oauth_state"
        private const val KEY_OAUTH_VERIFIER = "oauth_code_verifier"
        private const val KEY_USER_NAME = "user_name"
        private const val KEY_BUBBLE = "bubble_enabled"
        private const val KEY_LIVE_TEXT = "live_text_while_recording"
        private const val KEY_BUBBLE_X = "bubble_x"
        private const val KEY_BUBBLE_Y = "bubble_y"
        private const val KEY_OFFLINE = "use_offline_model"
        private const val KEY_DEBUG_LOG = "debug_log"
        private const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
    }
}
