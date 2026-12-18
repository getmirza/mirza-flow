package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.MicPermission
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Snack
import app.getmirza.qalam.tr

/**
 * Image access (spec ک۵): opened from the clipboard page's «اجازه», or later from its quiet line. It says in plain
 * words what the access is for, then Android asks. «نه، ممنون» or Android's «اجازه نمی‌دهم» is remembered: the page
 * keeps one quiet line, and when Android no longer asks, the app's page in Android's settings opens.
 */
class MirzaImageAccessActivity : Activity() {
    private var asking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (MirzaImageAccess.isGranted(this)) return finish()
        val dialog = MirzaDialog.show(
            this,
            tr("نمایش عکس‌های صفحه", "Show screenshots"),
            tr(
                "میرزا با این اجازه، عکس صفحه‌ی تازه‌ای را که گرفته‌اید در کلیپ‌بورد کیبورد نشان می‌دهد تا با یک ضربه، یا پس از بریدن، بفرستید. عکس‌ها از گوشی بیرون نمی‌روند و فقط وقتی خودتان «فرستادن» را بزنید به برنامه‌ای که در آن می‌نویسید داده می‌شوند. بدون این اجازه هم کلیپ‌بورد کامل کار می‌کند.",
                "With this permission Mirza shows your newest screenshot in the keyboard's clipboard, so you can send it with one tap, or crop it first. Pictures never leave the phone; one goes to the app you are typing in only when you tap “Send”. The clipboard works fully without this permission.",
            ),
            listOf(
                DialogButton(tr("نه، ممنون", "No, thanks")) { answer(false) },
                DialogButton(tr("اجازه می‌دهم", "Allow"), DialogButton.Style.PRIMARY) {
                    asking = true
                    requestPermissions(MirzaImageAccess.requested, REQUEST)
                },
            ),
        )
        // The button's action runs after the dismiss: decide on the next turn of the main loop.
        dialog.setOnDismissListener { window.decorView.post { if (!asking && !isFinishing) finish() } }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode != REQUEST) return
        fun granted(name: String) = permissions.indexOf(name).let { it >= 0 && grantResults.getOrNull(it) == PackageManager.PERMISSION_GRANTED }
        val full = granted(MirzaImageAccess.permission)
        // «Selected photos only» (Android 14+): new screenshots never show; said once, then not asked again.
        if (!full && granted(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)) Snack.show(
            applicationContext,
            tr("برای نمایش عکس صفحه‌ی تازه، دسترسی به همه‌ی عکس‌ها لازم است. می‌توانید آن را در تنظیمات اندروید بدهید.", "To show new screenshots, Mirza needs access to all photos. You can allow it in Android's settings."),
        )
        // Android no longer asks for this app: its page in Android's settings is where the person can allow it (owner,
        // 1 Dec). On Android 11+ a question closed without an answer also comes back «denied» with no explanation, so
        // «blocked» needs a real refusal before or a second unanswered question in a row, as for the microphone
        // (review of alpha53, 1 Dec). «Selected photos only» is an answer, not a refusal.
        val partial = granted(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        if (!full && !partial) {
            val rationale = shouldShowRequestPermissionRationale(MirzaImageAccess.permission)
            when (MicPermission.answer(false, rationale, MirzaImageAccess.androidRefused(this), MirzaImageAccess.unanswered(this))) {
                MicPermission.Answer.REFUSED -> MirzaImageAccess.setAndroidRefused(this, true)
                MicPermission.Answer.UNANSWERED -> MirzaImageAccess.setUnanswered(this, MirzaImageAccess.unanswered(this) + 1)
                MicPermission.Answer.BLOCKED -> {
                    MirzaImageAccess.setAndroidRefused(this, true)
                    Monitoring.event("keyboard_image_access_settings_opened")
                    runCatching {
                        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
                        Snack.show(applicationContext, tr("در «اجازه‌ها»، «عکس‌ها» را اجازه بدهید.", "Under Permissions, allow Photos."), long = true)
                    }
                }
                MicPermission.Answer.ALLOWED -> Unit
            }
        } else if (full) MirzaImageAccess.setAndroidRefused(this, false)
        answer(full)
    }

    private fun answer(granted: Boolean) {
        MirzaImageAccess.setDeclined(this, !granted)
        Monitoring.event("keyboard_image_access", mapOf("granted" to granted))
        finish()
    }

    companion object {
        private const val REQUEST = 41

        fun intent(context: Context): Intent =
            Intent(context, MirzaImageAccessActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
