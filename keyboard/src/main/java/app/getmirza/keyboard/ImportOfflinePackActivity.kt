package app.getmirza.keyboard

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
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
import app.getmirza.qalam.secondaryButton
import app.getmirza.qalam.text
import app.getmirza.qalam.tr
import java.io.File
import java.util.concurrent.Executors

/**
 * Installs an offline dictation pack sent from another phone (owner, 2 Dec). Opened by «نصب از فایل» (then Android's
 * file picker), by the first run's «مدل را از گوشی دیگری داری؟», or by Telegram, Bluetooth or a file manager opening
 * the .zip. The file is copied into the app's cache and checked completely ([OfflinePackSharing.check]); nothing is
 * installed and the model in use does not change until the person chooses «نصب» on «نصب مدل … ؟» (re-check of
 * alpha65: this screen is open to other apps). No network is used.
 *
 * One job at a time for the app: it outlives a turned screen, and the screen in front shows it. A second file sent
 * while one is being checked or installed is told so and not started.
 */
class ImportOfflinePackActivity : android.app.Activity() {
    companion object {
        private val worker = Executors.newSingleThreadExecutor { Thread(it, "mirza-pack-import") }
        /** Where the jobs run; tests hold them to see a job in progress. */
        @Volatile internal var io: java.util.concurrent.Executor = worker

        /** What the job is doing; read and changed on the main thread. */
        private sealed interface Stage {
            data object Idle : Stage
            data object Checking : Stage
            data class Ask(val checked: OfflinePackShare.Imported) : Stage
            data object Installing : Stage
            data class Done(val result: OfflinePackShare.Imported) : Stage
        }

        private var stage: Stage = Stage.Idle
        private var current: ImportOfflinePackActivity? = null
        private const val REQ_PICK = 71
        private const val STATE_SHOWN = "shown"

        /** For tests: forgets any job (the companion outlives a test's activities). */
        internal fun resetForTests() {
            (stage as? Stage.Ask)?.let { OfflinePackSharing.cancel(it.checked) }
            stage = Stage.Idle
            current = null
            io = worker
        }
    }

    private val status by lazy { text("", MirzaTokens.Type.body1, MirzaTokens.textPrimary) }
    private val install by lazy { primaryButton(tr("نصب", "Install")) { confirm() } }
    private val cancel by lazy { secondaryButton(tr("لغو", "Cancel")) { cancelAsk() } }
    private val done by lazy { primaryButton(tr("تمام", "Done")) { finish() } }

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
                addView(install, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
                addView(cancel, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) })
                addView(done, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(16) })
            })
        })
        val busy = stage is Stage.Checking || stage is Stage.Installing || stage is Stage.Ask
        val fresh = savedInstanceState == null
        // A second file while a job runs (re-check of alpha65): said so here; the job goes on and reports here.
        if (fresh && busy && (incoming(intent) != null)) {
            current = this
            render()
            status.text = tr("یک نصب در جریان است؛ بعد از تمام شدنش دوباره امتحان کنید.", "An install is in progress; try again when it is done.")
            return
        }
        current = this
        if (!fresh || busy) return render() // a turned screen, or back to a job in progress
        stage = Stage.Idle
        val uri = incoming(intent)
        if (uri != null) start(uri) else pick()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHOWN, true)
    }

    private fun incoming(intent: Intent?): Uri? = when (intent?.action) {
        Intent.ACTION_VIEW -> intent.data
        Intent.ACTION_SEND -> @Suppress("DEPRECATION") (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
        else -> null
    }

    /** Shows [stage]: what it says, and only the buttons that do something now. */
    private fun render() {
        val s = stage
        status.text = when (s) {
            Stage.Idle -> tr("فایلی را که از گوشی دیگر گرفته‌اید انتخاب کنید.", "Choose the file you got from the other phone.")
            Stage.Checking -> tr("در حال بررسی فایل… چند لحظه صبر کنید.", "Checking the file… one moment.")
            is Stage.Ask -> OfflinePackSharing.question(s.checked)
            Stage.Installing -> tr("در حال نصب… چند لحظه صبر کنید.", "Installing… one moment.")
            is Stage.Done -> OfflinePackSharing.message(s.result)
        }
        install.visibility = if (s is Stage.Ask) View.VISIBLE else View.GONE
        cancel.visibility = if (s is Stage.Ask) View.VISIBLE else View.GONE
        done.visibility = if (s is Stage.Done) View.VISIBLE else View.GONE
    }

    private fun pick() {
        render()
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

    /** Runs [work] off the main thread, then [after] on it, on whichever screen is in front. */
    private fun job(work: () -> Stage, after: (Stage) -> Unit = {}) {
        io.execute {
            val next = work()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                stage = next
                after(next)
                current?.takeIf { !it.isFinishing }?.render()
            }
        }
    }

    private fun start(uri: Uri) {
        stage = Stage.Checking
        render()
        val app = applicationContext
        val resolver = contentResolver
        // At most the biggest real pack (computed from the app's own pins), not a fixed large number.
        val cap = OfflinePackShare.maxPackBytes(OfflinePackShare.appPins())
        job({
            val copy = File(app.cacheDir, "offline-import.zip")
            try {
                val checked = runCatching {
                    resolver.openInputStream(uri)!!.use { input ->
                        copy.outputStream().use { out ->
                            val buf = ByteArray(1 shl 16)
                            var total = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > cap) return@runCatching OfflinePackShare.Imported(OfflinePackShare.Result.NOT_A_PACK)
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    OfflinePackSharing.check(app, copy)
                }.getOrElse { e ->
                    OfflinePackShare.Imported(if (e is java.io.IOException && e !is java.io.FileNotFoundException) OfflinePackShare.Result.IO_ERROR else OfflinePackShare.Result.NOT_A_PACK)
                }
                if (checked.result == OfflinePackShare.Result.OK) Stage.Ask(checked) else Stage.Done(checked)
            } finally {
                copy.delete()
            }
        })
    }

    /** The person chose «نصب»: only now the files go into place and the model is switched. */
    private fun confirm() {
        val ask = stage as? Stage.Ask ?: return
        stage = Stage.Installing
        render()
        val app = applicationContext
        job({
            try {
                Stage.Done(OfflinePackSharing.install(app, ask.checked))
            } finally {
                File(app.cacheDir, "offline-import").deleteRecursively()
            }
        })
    }

    private fun cancelAsk() {
        val ask = stage as? Stage.Ask ?: return
        OfflinePackSharing.cancel(ask.checked)
        stage = Stage.Idle
        finish()
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }
}
