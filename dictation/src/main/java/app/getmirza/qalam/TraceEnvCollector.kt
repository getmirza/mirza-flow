package app.getmirza.qalam

import android.content.Context
import android.os.Build
import android.view.inputmethod.InputMethodManager

/** The env block is rebuilt at most every few minutes: the phone and the settings do not change per key. */
class TraceEnvCache(private val ttlMs: Long = 300_000L, private val build: () -> TraceEnv?) {
    private var at = Long.MIN_VALUE
    private var value: TraceEnv? = null

    @Synchronized
    fun get(): TraceEnv? {
        val now = android.os.SystemClock.elapsedRealtime()
        if (at == Long.MIN_VALUE || now - at > ttlMs) {
            value = runCatching(build).getOrNull()
            at = now
        }
        return value
    }
}

/**
 * Reads the phone and keyboard context for the detailed trace (docs/KEYBOARD_TRACE_V2_2026-12.md, section h): hardware
 * maker and model, Android version, screen size and density, locale, the app's build number, the keyboard settings
 * snapshot, and the package ids of the other enabled keyboards. No device id, no account, no advertising id, no IP.
 */
object TraceEnvCollector {
    fun collect(context: Context, appVersion: String, settings: Map<String, Any>): TraceEnv {
        val app = context.applicationContext
        val dm = app.resources.displayMetrics
        val density = dm.density.takeIf { it > 0f } ?: 1f
        @Suppress("DEPRECATION")
        val build = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionCode }.getOrDefault(0)
        val imes = runCatching {
            (app.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).enabledInputMethodList
                .map { it.packageName }.filter { it != app.packageName }
        }.getOrDefault(emptyList())
        return TraceEnvRules.clean(
            TraceEnv(
                maker = Build.MANUFACTURER.orEmpty(),
                model = Build.MODEL.orEmpty(),
                sdk = Build.VERSION.SDK_INT,
                os = Build.VERSION.RELEASE.orEmpty(),
                widthDp = (dm.widthPixels / density).toInt(),
                heightDp = (dm.heightPixels / density).toInt(),
                densityDpi = dm.densityDpi,
                locale = java.util.Locale.getDefault().let { if (it.country.isEmpty()) it.language else "${it.language}-${it.country}" },
                build = build,
                settings = settings,
                imes = imes,
            ),
        )
    }
}
