package app.getmirza.qalam

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

/**
 * After Android answers the microphone question. Once the user has said no twice, Android no longer shows the
 * question and the request returns «denied» at once; without this the keyboard step's button would do nothing and the
 * first run would be stuck. Then the app's own settings page opens, where the microphone can still be allowed.
 */
object MicPermission {
    fun afterResult(activity: Activity) {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return
        if (activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) return
        Monitoring.event("mic_permission_blocked")
        Snack.show(activity, tr("اجازه‌ی میکروفون بسته است. در صفحه‌ی باز‌شده «مجوزها» ← «میکروفون» را روشن کنید.", "The microphone is blocked. On the page that opens, turn on Permissions → Microphone."), long = true)
        activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
    }
}
