package app.getmirza.keyboard.full

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.tr

/** Takes a tapped link while Mirza is the default browser: warns if it is suspicious, then hands it on. */
class MirzaLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri == null || uri.scheme?.lowercase() !in setOf("http", "https")) return finish()
        val reason = MirzaLinkGuard.reason(uri.toString())
        // The verdict only: never the address.
        Monitoring.event("link_checked", mapOf("verdict" to (reason?.name ?: "clean")))
        if (reason == null) return forward()
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(MirzaLinkGuard.message(reason))
            .setMessage(uri.host)
            .setPositiveButton(tr("باز نکن", "Don't open")) { _, _ -> choice("stayed"); finish() }
            .setNegativeButton(tr("با این حال باز کن", "Open anyway")) { _, _ -> choice("opened"); forward() }
            .setOnCancelListener { choice("stayed"); finish() }
            .show()
    }

    private fun choice(what: String) = Monitoring.event("link_warning_choice", mapOf("choice" to what))

    private fun forward() {
        val browser = MirzaLinkGuard.browser(this)
        // A new intent: the caller's flags and target are not taken over; its extras (custom tabs) are.
        fun send(extras: Boolean) = runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, intent.data).addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(browser).apply { if (extras) intent.extras?.let { putExtras(it) } })
        }.isSuccess
        // Extras this app cannot read must not cost the person their link.
        val sent = browser != null && (send(extras = true) || send(extras = false))
        if (!sent) {
            Monitoring.event("link_forward_failed")
            Toast.makeText(this, tr("مرورگر دیگری پیدا نشد.", "No other browser found."), Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
