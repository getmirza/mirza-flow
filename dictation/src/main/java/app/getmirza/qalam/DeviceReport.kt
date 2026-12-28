package app.getmirza.qalam

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.util.Locale

/**
 * The phone and app of a signed-in installation, kept on the server for support (owner, 25 Dec 2026). Sent at sign-in
 * and again only when something in it changes (an app or Android update). Android gives apps no IMEI: the
 * installation's random id stands for the phone.
 */
object DeviceReport {
    fun body(context: Context, prefs: Prefs): JSONObject {
        // The application's metrics, short side first: a turned phone or a split window is not a change.
        val screen = context.applicationContext.resources.displayMetrics
        val short = minOf(screen.widthPixels, screen.heightPixels)
        val long = maxOf(screen.widthPixels, screen.heightPixels)
        val memory = ActivityManager.MemoryInfo().also {
            context.getSystemService(ActivityManager::class.java)?.getMemoryInfo(it)
        }
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getInstallerPackageName(context.packageName)
            }
        }.getOrNull()
        return JSONObject()
            .put("install_id", prefs.installId)
            .put("app_id", AppIdentity.appId.take(100))
            .put("version", AppIdentity.versionName.take(40))
            .put("version_code", AppIdentity.versionCode)
            .put("installer", installer.orEmpty().take(100))
            .put("manufacturer", Build.MANUFACTURER.orEmpty().take(60))
            .put("model", Build.MODEL.orEmpty().take(60))
            .put("android", Build.VERSION.RELEASE.orEmpty().take(20))
            .put("sdk", Build.VERSION.SDK_INT)
            .put("locale", Locale.getDefault().toLanguageTag().take(35))
            .put("screen", "${short}x$long@${screen.densityDpi}")
            .put("ram_mb", memory.totalMem / (1024 * 1024))
            .put("abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty().take(30))
    }

    /** Sends the report unless this account already has the same one. Blocking; never throws. */
    fun sendIfChanged(context: Context, prefs: Prefs, post: (String) -> Boolean) {
        runCatching {
            val body = body(context, prefs).apply { remove("ram_mb") }.toString()
            val key = prefs.userId + "|" + body
            if (key == prefs.deviceReported) return
            if (post(body(context, prefs).toString())) prefs.deviceReported = key
        }
    }
}
