package ir.getmirza.flow

import android.content.Context

/** App-private settings. Never backed up (allowBackup=false). */
class Prefs(context: Context) {
    private val prefs = context.getSharedPreferences("mirza_flow", Context.MODE_PRIVATE)

    var accessToken: String
        get() = prefs.getString(KEY_ACCESS, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_ACCESS, value).apply()

    var refreshToken: String
        get() = prefs.getString(KEY_REFRESH, "").orEmpty()
        set(value) = prefs.edit().putString(KEY_REFRESH, value).apply()

    var apiBase: String
        get() = prefs.getString(KEY_API_BASE, DEFAULT_API_BASE).orEmpty().ifEmpty { DEFAULT_API_BASE }
        set(value) = prefs.edit().putString(KEY_API_BASE, value.trim()).apply()

    /** When false, raw transcript is inserted without the LLM cleanup step. */
    var cleanupEnabled: Boolean
        get() = prefs.getBoolean(KEY_CLEANUP, true)
        set(value) = prefs.edit().putBoolean(KEY_CLEANUP, value).apply()

    companion object {
        const val DEFAULT_API_BASE = "https://getmirza.ir/api/ai/v1"
        private const val KEY_ACCESS = "usso_access"
        private const val KEY_REFRESH = "usso_refresh"
        private const val KEY_API_BASE = "api_base"
        private const val KEY_CLEANUP = "cleanup"
    }
}
