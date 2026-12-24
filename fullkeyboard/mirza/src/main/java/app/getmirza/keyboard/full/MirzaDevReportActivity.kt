package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.FileProvider
import app.getmirza.qalam.AppLog
import app.getmirza.qalam.DevReport
import app.getmirza.qalam.MirzaTokens
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.Snack
import app.getmirza.qalam.Appearance
import app.getmirza.qalam.UiStyle.applyType
import app.getmirza.qalam.dp
import app.getmirza.qalam.primaryButton
import app.getmirza.qalam.secondaryButton
import app.getmirza.qalam.tr
import java.io.File
import kotlin.concurrent.thread

/** «گزارش توسعه‌دهنده»: the path to both servers, tested now, and how the last dictations' audio travelled. */
class MirzaDevReportActivity : Activity() {
    private lateinit var out: TextView
    private var paths = ""
    private var testing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Appearance.apply(this)
        title = TITLE
        out = TextView(this).apply {
            applyType(MirzaTokens.Type.subtitle2)
            setTextColor(MirzaTokens.textPrimary)
            setTextIsSelectable(true)
            // Numbers and addresses read left to right.
            textDirection = View.TEXT_DIRECTION_LTR
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(MirzaTokens.background)
            addView(primaryButton(tr("آزمایش دوباره‌ی مسیر", "Test the path again")) { test() })
            addView(secondaryButton(tr("فرستادن گزارش", "Send the report")) { send() })
            addView(out)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(MirzaTokens.background)
            fitsSystemWindows = true
            addView(column)
        }
        setContentView(scroll)
        test()
    }

    private fun show() {
        val dictations = Prefs(this).devLinks.lines().filter { it.isNotBlank() }.asReversed()
        out.text = buildString {
            append(tr("مسیر به سرورها (میلی‌ثانیه از شروع)", "Path to the servers (ms from the start)")).append("\n")
            append(paths).append("\n\n")
            append(tr("دیکته‌های آخر، تازه‌ترین بالا", "Last dictations, newest first")).append("\n")
            append(dictations.joinToString("\n\n").ifEmpty { tr("هنوز دیکته‌ای ثبت نشده است.", "Nothing recorded yet.") })
        }
    }

    private fun test() {
        if (testing) return
        testing = true
        paths = tr("در حال آزمایش…", "Testing…")
        show()
        thread {
            val result = DevReport.SERVERS.joinToString("\n\n") { (name, url) -> "$name: ${DevReport.probe(url)}" }
            runOnUiThread { testing = false; paths = result; show() }
        }
    }

    private fun send() {
        val uri = runCatching {
            // The folder AppLog writes to, which the logs provider shares.
            val dir = getExternalFilesDir("logs") ?: File(filesDir, "logs")
            val target = File(dir.apply { mkdirs() }, "mirza-developer.txt")
            target.writeText(out.text.toString() + "\n\n" + (AppLog.file()?.readText() ?: ""))
            FileProvider.getUriForFile(this, "$packageName.logs", target)
        }.getOrNull() ?: return Snack.show(this, tr("گزارش فرستاده نشد.", "The report couldn't be sent."))
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, TITLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(share, TITLE))
    }

    companion object {
        val TITLE get() = tr("گزارش توسعه‌دهنده", "Developer report")
    }
}
