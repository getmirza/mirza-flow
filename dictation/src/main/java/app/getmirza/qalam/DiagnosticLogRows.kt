package app.getmirza.qalam

import android.app.Activity
import android.content.Intent
import android.widget.LinearLayout
import androidx.core.content.FileProvider

/**
 * «ثبت گزارش عیب‌یابی» and «فرستادن فایل گزارش»: the same in Mirza Qalam's settings and the keyboard app's
 * (owner, 18 Nov). [authority] is the app's FileProvider that may share the logs folder; [title] names the
 * app and version in the message's subject.
 */
object DiagnosticLogRows {
    fun addTo(parent: LinearLayout, activity: Activity, prefs: Prefs, authority: String, title: String) {
        parent.addView(ToggleRow(activity, tr("ثبت گزارش عیب‌یابی", "Keep a diagnostic log"), tr("مراحل کار اپ روی همین گوشی نوشته می‌شود؛ بدون متن و صدا. با خطا هم به تیم می‌رسد.", "The app's steps are written down on this phone, without any text or audio. It also reaches the team with an error.")).apply {
            isChecked = prefs.debugLog
            onChange = { on ->
                prefs.debugLog = on
                AppLog.fileEnabled = on
                if (on) AppLog.d("log", "diagnostic log turned on, $title")
            }
        })
        parent.addView(activity.secondaryButton(tr("فرستادن فایل گزارش", "Send the log file"), Icon.SHARE) { share(activity, authority, title) })
    }

    private fun share(activity: Activity, authority: String, title: String) {
        val file = AppLog.file() ?: return Snack.show(activity, tr("هنوز گزارشی ثبت نشده؛ کلید بالا را روشن کنید و کار را تکرار کنید", "Nothing logged yet; turn on the switch above and repeat what you did"))
        val uri = runCatching { FileProvider.getUriForFile(activity, authority, file) }.getOrNull()
            ?: return Snack.show(activity, tr("فایل گزارش فرستاده نشد", "The log file couldn't be sent"))
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, tr("گزارش $title", "Log: $title"))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        activity.startActivity(Intent.createChooser(send, tr("فرستادن گزارش", "Send log")))
    }
}
