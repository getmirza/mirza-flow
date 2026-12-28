package app.getmirza.keyboard.full

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.getmirza.keyboard.full.MirzaVaultBackup.Result
import app.getmirza.qalam.tr

/**
 * «رمزها و پشتیبان»: the sealed copy on the account. It turns itself on; here the phrase is shown again after the lock,
 * a new phone brings the copy back, and it can be turned off. The keyboard's offers open it with [TASK].
 */
class MirzaVaultActivity : Activity() {
    companion object {
        const val TASK = "do"
        const val SHOW_PHRASE = "phrase"
        const val RESTORE = "restore"
    }

    private lateinit var status: TextView
    private lateinit var page: LinearLayout
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) // the recovery phrase is shown here
        val pad = (20 * resources.displayMetrics.density).toInt()
        page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LOCALE
            setPadding(pad, pad, pad, pad)
        }
        status = TextView(this).apply { textSize = 15f; setTextIsSelectable(false); setPadding(0, 0, 0, pad) }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(page) })
        show()
        // What waited for a connection goes now, and a copy changed or removed elsewhere is said here.
        val task = intent.getStringExtra(TASK).takeIf { savedInstanceState == null }
        when {
            task == SHOW_PHRASE -> seePhrase()
            task == RESTORE -> askPhrase()
            MirzaVault.backup(this) != null -> work { MirzaVaultBackup.push(it) }
        }
    }

    private fun seePhrase() = unlocked { MirzaVault.backup(this)?.phrase?.takeIf { it.isNotEmpty() }?.let { showPhrase(it) } }

    /** The phrase is in a window of its own: that one is kept from screenshots too. */
    private fun AlertDialog.Builder.showSecure() {
        val dialog = create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        dialog.show()
    }

    /** A new phrase is shown only here, so Back waits for the work that may make one. */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (!busy) super.onBackPressed()
    }

    private fun show() {
        page.removeAllViews()
        title = tr("رمزها و پشتیبان", "Passwords and backup")
        val on = MirzaVault.backup(this) != null
        status.text = if (on) {
            tr("پشتیبان روشن است. رمزها پیش از رفتن به حساب روی همین گوشی قفل می‌شوند.", "Backup is on. Everything is sealed on this phone before it goes to your account.")
        } else {
            tr("رمزها فقط روی همین گوشی‌اند. با پشتیبان، روی گوشی تازه برمی‌گردند.", "Your passwords are on this phone only. With a backup they come back on a new phone.")
        }
        page.addView(status)
        if (on) {
            if (MirzaVault.backup(this)?.phrase.isNullOrEmpty()) {
                button(tr("ساختن عبارت بازیابی تازه", "Make a new recovery phrase")) { unlocked { work { MirzaVaultBackup.start(it, true) } } }
            } else {
                button(tr("دیدن عبارت بازیابی", "Show the recovery phrase")) { seePhrase() }
            }
            button(tr("خاموش کردن پشتیبان و پاک کردن نسخه‌ی حساب", "Turn backup off and remove the account copy")) {
                work { MirzaVaultBackup.stop(it) }
            }
        } else {
            button(tr("روشن کردن پشتیبان", "Turn backup on")) { unlocked { work { MirzaVaultBackup.start(it, false) } } }
            button(tr("برگرداندن با عبارت بازیابی", "Restore with a recovery phrase")) { askPhrase() }
        }
    }

    private fun button(words: String, act: () -> Unit) {
        page.addView(Button(this).apply { text = words; isAllCaps = false; setOnClickListener { act() } })
    }

    private fun unlocked(then: () -> Unit) = MirzaUnlock.ask(this) { if (it) runOnUiThread(then) }

    private fun work(task: (android.content.Context) -> Result) {
        status.text = tr("کمی صبر کنید…", "One moment…")
        busy = true
        val app = applicationContext
        MirzaVaultBackup.io.execute {
            val result = task(app)
            runOnUiThread {
                busy = false
                if (!isFinishing && !isDestroyed) answer(result)
            }
        }
    }

    private fun answer(result: Result) {
        show()
        when (result) {
            is Result.Done -> result.phrase?.let { showPhrase(it) }
            Result.Exists -> AlertDialog.Builder(this)
                .setMessage(tr("روی حساب شما از قبل یک پشتیبان هست. اگر عبارتش را دارید آن را برگردانید. ساختن تازه آن را برای همیشه پاک می‌کند.", "Your account already holds a backup. Restore it if you have its phrase. A new one removes it for good."))
                .setPositiveButton(tr("برگرداندن", "Restore")) { _, _ -> askPhrase() }
                .setNegativeButton(tr("ساختن تازه", "Make a new one")) { _, _ -> work { MirzaVaultBackup.start(it, true) } }
                .setNeutralButton(tr("انصراف", "Cancel"), null)
                .showSecure()
            Result.Empty -> status.text = if (MirzaVault.backup(this) == null) {
                tr("روی حساب پشتیبانی نیست.", "There is no backup on this account.")
            } else {
                tr("روی این حساب نسخه‌ای نیست؛ پشتیبان را خاموش و دوباره روشن کنید.", "This account holds no copy; turn the backup off and on again.")
            }
            Result.Wrong -> status.text = if (MirzaVault.backup(this) == null) {
                tr("عبارت درست نیست.", "That phrase is not the one.")
            } else {
                tr("عبارت بازیابی روی گوشی دیگری عوض شده؛ از این گوشی پشتیبان گرفته نمی‌شود.", "The phrase was changed on another phone; this one no longer backs up.")
            }
            Result.SignedOut -> status.text = tr("اول در برنامه‌ی میرزا وارد حساب شوید.", "Sign in to Mirza first.")
            Result.Failed -> status.text = tr("نشد. اینترنت را بررسی کنید و دوباره بزنید.", "It did not work. Check the connection and try again.")
        }
    }

    private fun showPhrase(phrase: String) {
        AlertDialog.Builder(this)
            .setTitle(tr("عبارت بازیابی", "Recovery phrase"))
            .setMessage(phrase + "\n\n" + tr("آن را جایی بیرون از این گوشی نگه دارید؛ روی گوشی تازه همین را می‌پرسیم و بدون آن پشتیبان باز نمی‌شود. تا وقتی این گوشی را دارید، با اثر انگشت دوباره می‌بینیدش.", "Keep it somewhere off this phone: a new phone asks for it, and without it the backup cannot be opened. While you have this phone you can see it again after unlocking."))
            .setPositiveButton(tr("نگه داشتم", "I kept it")) { _, _ -> MirzaVaultBackup.io.execute { MirzaVault.markSeen(applicationContext) } }
            .setNegativeButton(tr("بعداً", "Later"), null)
            .showSecure()
    }

    private fun askPhrase() {
        val field = EditText(this).apply {
            hint = "XXXX-XXXX-XXXX-XXXX-XXXX"
            textDirection = View.TEXT_DIRECTION_LTR
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle(tr("عبارت بازیابی", "Recovery phrase"))
            .setView(field)
            .setPositiveButton(tr("برگرداندن", "Restore")) { _, _ -> work { MirzaVaultBackup.restore(it, field.text.toString()) } }
            .setNegativeButton(tr("انصراف", "Cancel"), null)
            .showSecure()
    }
}
