package app.getmirza.keyboard.full

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Snack
import app.getmirza.qalam.tr

/**
 * Contact names as suggestions: opened from the privacy page's switch. It says in plain words what the access is for,
 * then Android asks. «نه، ممنون» or Android's refusal leaves the switch off; when Android no longer asks, the app's page
 * in Android's settings opens. Same shape as MirzaImageAccessActivity.
 */
class MirzaContactsAccessActivity : Activity() {
    private var asking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!MirzaContactsAccess.available) return finish()
        if (MirzaContactsAccess.isGranted(this)) {
            MirzaContactsAccess.setOn(this, true)
            return finish()
        }
        val dialog = MirzaDialog.show(
            this,
            tr("نام مخاطبین در پیشنهادها", "Contact names in suggestions"),
            tr(
                "با این اجازه، نام‌های ذخیره‌شده در مخاطبین شما هم در پیشنهادها و سوایپ می‌آیند. نام‌ها فقط روی گوشی خوانده می‌شوند و جایی فرستاده نمی‌شوند. شماره و جزئیات دیگر خوانده نمی‌شود. بدون این اجازه هم کیبورد کامل کار می‌کند و هر وقت خواستید از «حریم خصوصی» خاموشش کنید.",
                "With this permission the names saved in your contacts also show up in suggestions and swipe. Names are read on the phone only and are never sent anywhere. Numbers and other details are not read. The keyboard works fully without it, and you can turn it off any time under Privacy.",
            ),
            listOf(
                DialogButton(tr("نه، ممنون", "No, thanks")) { answer(false) },
                DialogButton(tr("اجازه می‌دهم", "Allow"), DialogButton.Style.PRIMARY) {
                    asking = true
                    requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST)
                },
            ),
        )
        // The button's action runs after the dismiss: decide on the next turn of the main loop.
        dialog.setOnDismissListener { window.decorView.post { if (!asking && !isFinishing) finish() } }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode != REQUEST) return
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        // Android no longer asks (two refusals): its page for this app is where the person can allow it.
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)) runCatching {
            startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:$packageName")))
            Snack.show(applicationContext, tr("در «اجازه‌ها»، «مخاطبین» را اجازه بدهید.", "Under Permissions, allow Contacts."), long = true)
        }
        answer(granted)
    }

    private fun answer(granted: Boolean) {
        // Granted turns it on. A refusal changes nothing: the switch follows the permission (owner, 19 Dec 2026), so allowing it later in Android's settings turns it on by itself.
        if (granted) MirzaContactsAccess.setOn(this, true)
        Monitoring.event("keyboard_contacts_access", mapOf("granted" to granted))
        finish()
    }

    companion object {
        private const val REQUEST = 42

        fun intent(context: Context): Intent =
            Intent(context, MirzaContactsAccessActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
