package app.getmirza.qalam

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings

/**
 * After Android answers the microphone question. Once the user has said no twice, Android no longer shows the
 * question and the request returns «denied» at once; without this the keyboard step's button would do nothing and the
 * first run would be stuck. Then the app's own settings page opens, where the microphone can still be allowed.
 *
 * On Android 11+ a question closed without an answer (a tap outside it) also returns «denied» with no rationale, as a
 * blocked one does. So «blocked» needs an earlier real refusal (the rationale was shown) or a second unanswered
 * question in a row; a first unanswered one only leaves the question to be asked again.
 */
object MicPermission {
    enum class Answer { ALLOWED, REFUSED, UNANSWERED, BLOCKED }

    private const val PREFS = "mic_permission"

    /** Pure: what «denied» means, from Android's rationale flag and what this install saw before. */
    fun answer(granted: Boolean, rationale: Boolean, refusedBefore: Boolean, unanswered: Int): Answer = when {
        granted -> Answer.ALLOWED
        rationale -> Answer.REFUSED
        refusedBefore || unanswered >= 1 -> Answer.BLOCKED
        else -> Answer.UNANSWERED
    }

    fun afterResult(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val granted = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val rationale = !granted && activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        when (answer(granted, rationale, prefs.getBoolean("refused", false), prefs.getInt("unanswered", 0))) {
            Answer.ALLOWED -> prefs.edit().clear().apply()
            Answer.REFUSED -> prefs.edit().putBoolean("refused", true).putInt("unanswered", 0).apply()
            Answer.UNANSWERED -> prefs.edit().putInt("unanswered", prefs.getInt("unanswered", 0) + 1).apply()
            Answer.BLOCKED -> {
                prefs.edit().putBoolean("refused", true).putInt("unanswered", 0).apply()   // blocked stays blocked
                Monitoring.event("mic_permission_blocked")
                Snack.show(activity, tr("اجازه‌ی میکروفون بسته است. در صفحه‌ی باز‌شده «مجوزها» ← «میکروفون» را روشن کنید.", "The microphone is blocked. On the page that opens, turn on Permissions → Microphone."), long = true)
                activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}")))
            }
        }
    }
}
