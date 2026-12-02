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

    /**
     * Pure: what «denied» means, from Android's rationale flag after the question ([rationale]) and before it
     * ([rationaleBefore]: true means the person had refused once, so this denial with the flag now gone is the
     * permanent one), and what this install saw before. No timing (review of alpha63).
     */
    fun answer(granted: Boolean, rationale: Boolean, refusedBefore: Boolean, unanswered: Int, rationaleBefore: Boolean = false): Answer = when {
        granted -> Answer.ALLOWED
        rationale -> Answer.REFUSED
        rationaleBefore || refusedBefore || unanswered >= 1 -> Answer.BLOCKED
        else -> Answer.UNANSWERED
    }

    /** A real refusal on record and no rationale to show: Android will not ask again, so the settings page opens at once. */
    fun straightToSettings(refusedBefore: Boolean, rationale: Boolean): Boolean = refusedBefore && !rationale

    fun refusedBefore(activity: Activity) = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("refused", false)

    /** The app's page in Android's settings, where the microphone can still be allowed. */
    fun openAppSettings(activity: Activity) {
        Monitoring.event("mic_permission_blocked")
        Snack.show(activity, tr("اجازه‌ی میکروفون بسته است. در صفحه‌ی باز‌شده «مجوزها» ← «میکروفون» را روشن کنید.", "The microphone is blocked. On the page that opens, turn on Permissions → Microphone."), long = true)
        runCatching { activity.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))) }
    }

    /** [rationaleBefore]: Android's rationale flag read just before the question was asked (false: not known). */
    fun afterResult(activity: Activity, rationaleBefore: Boolean = false) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val granted = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val rationale = !granted && activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        when (answer(granted, rationale, prefs.getBoolean("refused", false), prefs.getInt("unanswered", 0), rationaleBefore)) {
            Answer.ALLOWED -> prefs.edit().clear().apply()
            Answer.REFUSED -> prefs.edit().putBoolean("refused", true).putInt("unanswered", 0).apply()
            Answer.UNANSWERED -> {
                prefs.edit().putInt("unanswered", prefs.getInt("unanswered", 0) + 1).apply()
                // The tap always visibly does something: the question was closed, or Android did not show it.
                // No promise that Android asks again (review of alpha64): if it does not, the next tap opens its page.
                Snack.show(activity, tr("اجازه‌ی میکروفون داده نشد. اگر پرسشی ندیدید، دوباره بزنید تا صفحه‌ی اجازه‌ها باز شود.", "The microphone wasn't allowed. If you saw no question, tap again to open the permissions page."))
            }
            Answer.BLOCKED -> {
                prefs.edit().putBoolean("refused", true).putInt("unanswered", 0).apply()   // blocked stays blocked
                openAppSettings(activity)
            }
        }
    }
}
