package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Route
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.Snack
import app.getmirza.qalam.tr

/**
 * The update's few screens outside the keyboard, over whatever is open (a see-through activity): the one-time
 * «اجازه‌ی نصب از این برنامه» with a plain explanation, the start of the install after the person's tap (Android's own
 * «نصب» screen opens over this one when the phone wants it), and «تازه‌ها» after an update.
 */
class MirzaUpdateActivity : Activity() {
    private var waitingForPermission = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val updater = MirzaUpdates.instance ?: return finish()
        if (intent.getStringExtra(EXTRA_MODE) == MODE_NOTES) showNotes() else proceed(updater)
    }

    override fun onResume() {
        super.onResume()
        if (!waitingForPermission) return
        waitingForPermission = false
        val updater = MirzaUpdates.instance
        if (updater != null && packageManager.canRequestPackageInstalls()) proceed(updater) else finish()
    }

    private fun proceed(updater: MirzaUpdater) {
        when (updater.route()) {
            Route.STORE_PAGE -> { MirzaUpdates.openStore(this, updater.config.store); finish() }
            Route.NONE -> finish()
            Route.ASK_PERMISSION -> askPermission()
            Route.SILENT, Route.PROMPT -> if (updater.readyFile() != null) {
                updater.installAsync { ok ->
                    if (isFinishing || isDestroyed) return@installAsync
                    // Android's «نصب» screen (when the phone wants it) opens over this one; then this one goes.
                    if (ok) window.decorView.postDelayed({ finish() }, 5_000)
                    // The keyboard came back before the copy ended: it installs once the keyboard closes (R5).
                    else if (updater.tapWaiting) say(tr("نسخه‌ی تازه آماده است. کیبورد را یک بار ببندید و دوباره باز کنید تا نصب شود.", "The new version is ready. Close the keyboard once and open it again to install it."))
                    else say(tr("نصب شروع نشد؛ دوباره امتحان کنید.", "The installation didn't start; try again."))
                }
            } else {
                updater.startDownload(userAsked = true)
                say(
                    if (updater.route() == Route.SILENT) tr("نسخه‌ی تازه در حال دریافت است. وقتی تمام شد، کیبورد را یک بار ببندید و دوباره باز کنید تا نصب شود.", "The new version is downloading. When it's done, close the keyboard once and open it again to install it.")
                    else tr("دریافت نسخه‌ی تازه شروع شد. وقتی تمام شد، در نوار بالای کیبورد «به‌روزرسانی» را بزنید.", "The new version is downloading. When it's done, tap “Update” in the keyboard's top bar."),
                )
            }
        }
    }

    /** Android asks once whether this app may install apps; the person decides on Android's own page. */
    private fun askPermission() {
        MirzaUpdates.event("full_update_permission_asked")
        val dialog = MirzaDialog.show(
            this,
            tr("یک اجازه لازم است", "One permission needed"),
            tr(
                "برای نصب نسخه‌ی تازه، اندروید یک بار می‌پرسد که میرزا اجازه‌ی نصب داشته باشد. در صفحه‌ی بعد آن را روشن کنید و برگردید. پس از آن، در بیشتر گوشی‌ها نسخه‌های تازه خودشان نصب می‌شوند.",
                "To install the new version, Android asks once whether Mirza may install apps. Turn it on on the next screen and come back. After that, on most phones new versions install themselves.",
            ),
            listOf(
                DialogButton(tr("بعداً", "Later")),
                DialogButton(tr("رفتن به تنظیمات", "Open settings"), DialogButton.Style.PRIMARY) {
                    waitingForPermission = true
                    runCatching { startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))) }
                        .onFailure { waitingForPermission = false; say(tr("صفحه‌ی تنظیمات باز نشد.", "The settings screen didn't open.")) }
                },
            ),
        )
        dialog.setOnDismissListener { if (!waitingForPermission) finish() }
    }

    private fun showNotes() {
        val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        val notes = intent.getStringExtra(EXTRA_NOTES).orEmpty().ifEmpty { tr("یادداشتی برای این نسخه نیست.", "There are no notes for this version.") }
        val dialog = MirzaDialog.show(this, tr("تازه‌های نسخه‌ی ${MirzaUpdateText.version(version)}", "What's new in $version"), notes, listOf(DialogButton(tr("باشه", "OK"), DialogButton.Style.PRIMARY)))
        dialog.setOnDismissListener { finish() }
    }

    private fun say(text: String) {
        Snack.show(applicationContext, text, long = true)
        finish()
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_NOTES = "notes"
        const val EXTRA_VERSION = "version"
        const val MODE_INSTALL = "install"
        const val MODE_NOTES = "notes"

        fun intent(context: Context, mode: String): Intent =
            Intent(context, MirzaUpdateActivity::class.java).putExtra(EXTRA_MODE, mode).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
