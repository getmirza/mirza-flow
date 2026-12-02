package app.getmirza.keyboard

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.MATCH
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.OfflinePackShare
import app.getmirza.qalam.OfflinePackSharing
import app.getmirza.qalam.WRAP
import app.getmirza.qalam.card
import app.getmirza.qalam.cardTitle
import app.getmirza.qalam.dp
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.scrollPage
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import java.io.File
import java.util.concurrent.Executors

/**
 * Installs an offline dictation pack sent from another phone (owner, 2 Dec). Opened by «نصب از فایل» (then Android's
 * file picker), by the first run's «مدل را از گوشی دیگری داری؟», or by Telegram, Bluetooth or a file manager opening
 * the .zip. The file is copied into the app's cache and checked completely before anything is installed
 * ([OfflinePackShare.import]); no network is used.
 */
class ImportOfflinePackActivity : android.app.Activity() {
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-pack-import") }
    private val status by lazy { text("", MirzaTokens.Type.body1, MirzaTokens.textPrimary) }
    private val done by lazy { primaryButton(tr("تمام", "Done")) { finish() }.apply { isEnabled = false; alpha = 0.4f } }

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = Appearance.apply(this)
        super.onCreate(savedInstanceState)
        Appearance.styleBars(window, dark)
        window.statusBarColor = MirzaTokens.background
        window.navigationBarColor = MirzaTokens.background
        setContentView(scrollPage {
            addView(card {
                addView(cardTitle(tr("نصب دیکته‌ی آفلاین از فایل", "Install offline dictation from a file")))
                addView(status, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
                addView(done, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
            })
        })
        val uri = incoming(intent)
        when {
            uri != null -> start(uri)
            savedInstanceState == null -> pick()
        }
    }

    private fun incoming(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> @Suppress("DEPRECATION") (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
        else -> null
    }

    private fun pick() {
        status.text = tr("فایلی را که از گوشی دیگر گرفته‌اید انتخاب کنید.", "Choose the file you got from the other phone.")
        val open = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf(OfflinePackShare.MIME, "application/octet-stream", "application/x-zip-compressed"))
        runCatching { startActivityForResult(open, REQ_PICK) }.onFailure { finish() }
    }

    @Deprecated("Android's file picker answers here")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_PICK) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return finish()
        start(uri)
    }

    private fun start(uri: Uri) {
        status.text = tr("در حال بررسی و نصب… چند لحظه صبر کنید.", "Checking and installing… one moment.")
        io.execute {
            val copy = File(cacheDir, "offline-import.zip")
            val result = runCatching {
                // Bounded: a pack is the engine and one model, well under this.
                contentResolver.openInputStream(uri)!!.use { input ->
                    copy.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_BYTES) throw java.io.IOException("too large")
                            out.write(buf, 0, n)
                        }
                    }
                }
                OfflinePackSharing.import(this, copy)
            }.getOrElse { OfflinePackShare.Imported(OfflinePackShare.Result.NOT_A_PACK) }
            copy.delete()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                status.text = OfflinePackSharing.message(result)
                done.isEnabled = true
                done.alpha = 1f
            }
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private companion object {
        const val REQ_PICK = 71
        const val MAX_BYTES = 900L * 1024 * 1024
    }
}
