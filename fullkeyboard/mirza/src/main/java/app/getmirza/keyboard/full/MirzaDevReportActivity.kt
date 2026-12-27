package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TableLayout
import android.widget.TableRow
import android.widget.TextView
import androidx.core.content.FileProvider
import app.getmirza.qalam.AppLog
import app.getmirza.qalam.DevReport
import app.getmirza.qalam.DevReportData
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

/**
 * «گزارش توسعه‌دهنده»: the path to both servers, tested now, and how the last dictations' audio travelled. A test
 * build ([DevReport.testBuild]) compares the two servers instead, only when asked, keeps every comparison on the
 * phone ([PROBES]) and sums up the past; it also has the switch of the server the dictation goes to.
 */
class MirzaDevReportActivity : Activity() {
    private lateinit var out: TextView
    private lateinit var details: TextView
    private var probes: List<Pair<String, DevReport.Probe>> = emptyList()
    private var vpn = false
    private var testing = false
    private val testBuild = DevReport.testBuild
    private lateinit var compared: LinearLayout
    private var routes: List<DevReportData.Samples> = emptyList()
    private var progress = ""
    private var past: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Appearance.apply(this)
        title = TITLE
        fun text() = TextView(this).apply {
            applyType(MirzaTokens.Type.subtitle2)
            setTextColor(MirzaTokens.textPrimary)
            setTextIsSelectable(true)
        }
        out = text()
        // Numbers and addresses read left to right.
        details = text().apply { textDirection = View.TEXT_DIRECTION_LTR; visibility = View.GONE }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(MirzaTokens.background)
            if (testBuild) {
                compared = LinearLayout(this@MirzaDevReportActivity).apply { orientation = LinearLayout.VERTICAL }
                addView(primaryButton(tr("مقایسه‌ی سرورها", "Compare the servers")) { compare() })
                addView(compared)
                addView(Switch(this@MirzaDevReportActivity).apply {
                    text = tr("دیکته از سرور داخل ایران", "Dictation through the server in Iran")
                    applyType(MirzaTokens.Type.subtitle2)
                    setTextColor(MirzaTokens.textPrimary)
                    minHeight = dp(48)
                    isChecked = Prefs(this@MirzaDevReportActivity).dictationViaIran
                    setOnCheckedChangeListener { _, on -> Prefs(this@MirzaDevReportActivity).dictationViaIran = on }
                })
                addView(text().apply {
                    setTextColor(MirzaTokens.textSecondary)
                    text = tr("خاموش: کیبورد خودش مسیر را انتخاب می‌کند. روشن: اول این سرور را امتحان می‌کند.", "Off: the keyboard chooses the way by itself. On: it tries this server first.")
                })
            } else {
                addView(primaryButton(tr("آزمایش دوباره‌ی مسیر", "Test the path again")) { test() })
            }
            addView(secondaryButton(tr("فرستادن گزارش", "Send the report")) { send() })
            addView(out)
            addView(secondaryButton(tr("جزئیات فنی", "Technical details")) {
                details.visibility = if (details.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            })
            addView(details)
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(MirzaTokens.background)
            fitsSystemWindows = true
            addView(column)
        }
        setContentView(scroll)
        // A test build measures only when asked.
        if (testBuild) {
            past = runCatching { probesFile().readLines() }.getOrDefault(emptyList()).filter { it.isNotBlank() }
            show()
        } else {
            test()
        }
    }

    private fun probesFile() = File(filesDir, PROBES)

    private fun kept() = Prefs(this).devLinks.lines().filter { it.isNotBlank() }.asReversed()

    private fun line(words: String, ltr: Boolean = false) = TextView(this).apply {
        applyType(MirzaTokens.Type.subtitle2)
        setTextColor(MirzaTokens.textPrimary)
        setPadding(0, dp(8), 0, 0)
        if (ltr) textDirection = View.TEXT_DIRECTION_LTR
        text = words
    }

    private fun table(rows: List<List<String>>) = TableLayout(this).apply {
        isStretchAllColumns = true
        rows.forEach { cells ->
            addView(TableRow(this@MirzaDevReportActivity).apply {
                cells.forEach { cell ->
                    addView(TextView(this@MirzaDevReportActivity).apply {
                        applyType(MirzaTokens.Type.caption)
                        setTextColor(MirzaTokens.textPrimary)
                        setPadding(0, dp(4), dp(8), dp(4))
                        text = cell
                    })
                }
            })
        }
    }

    /** A test build: the last comparison first, then the past by conditions, then the dictations. */
    private fun showAlpha() {
        compared.removeAllViews()
        if (testing) compared.addView(line(tr("در حال مقایسه… ", "Comparing… ") + progress))
        if (routes.isNotEmpty()) {
            compared.addView(line(tr("مقایسه‌ی الان (میلی‌ثانیه)", "This comparison (ms)")))
            compared.addView(line(MirzaDevReportText.verdict(routes, vpn)))
            compared.addView(table(MirzaDevReportText.table(routes)))
        }
        val groups = DevReportData.past(past)
        compared.addView(line(tr("گذشته، به تفکیک شرایط (میلی‌ثانیه)", "The past, by conditions (ms)")))
        if (groups.isEmpty()) compared.addView(line(tr("هنوز مقایسه‌ای ثبت نشده است.", "No comparison kept yet.")))
        groups.forEach { group ->
            compared.addView(line(MirzaDevReportText.conditions(group.on, group.times)))
            compared.addView(line(group.on.version, ltr = true))
            compared.addView(line(MirzaDevReportText.verdict(group.routes, group.on.vpn)))
            compared.addView(table(MirzaDevReportText.table(group.routes)))
        }
        val dictations = kept()
        out.text = buildString {
            append("\n").append(tr("دیکته‌های گذشته", "Past dictations")).append("\n")
            append(MirzaDevReportText.summary(DevReportData.dictations(dictations)).ifEmpty { tr("هنوز دیکته‌ای ثبت نشده است.", "Nothing recorded yet.") })
            if (dictations.isNotEmpty()) append("\n\n").append(tr("تازه‌ترین بالا", "Newest first")).append("\n")
            append(dictations.joinToString("\n\n", transform = MirzaDevReportText::dictation))
        }
        details.text = raw()
    }

    private fun show() {
        if (testBuild) return showAlpha()
        val dictations = kept()
        val none = tr("هنوز دیکته‌ای ثبت نشده است.", "Nothing recorded yet.")
        val testingNow = tr("در حال آزمایش…", "Testing…")
        out.text = buildString {
            append(tr("سرورها", "Servers")).append("\n")
            append(if (testing) testingNow else probes.joinToString("\n\n") { (name, probe) -> MirzaDevReportText.server(name, probe, vpn) })
            append("\n\n").append(tr("دیکته‌های آخر، تازه‌ترین بالا", "Last dictations, newest first")).append("\n")
            append(dictations.joinToString("\n\n", transform = MirzaDevReportText::dictation).ifEmpty { none })
        }
        details.text = raw()
    }

    /** The technical lines: what «جزئیات فنی» shows and what is sent. */
    private fun raw(): String = buildString {
        if (testBuild) {
            // Kept comparisons as they are stored: times, conditions and numbers, nothing of the user's.
            append(past.asReversed().joinToString("\n")).append("\n\n")
            append(kept().joinToString("\n\n"))
            return@buildString
        }
        append(tr("مسیر به سرورها (میلی‌ثانیه، هر گام جدا)", "Path to the servers (ms, each step)")).append("\n")
        append(probes.joinToString("\n\n") { (name, probe) -> "$name: ${probe.raw(vpn)}" })
        append("\n\n").append(tr("دیکته‌های آخر، تازه‌ترین بالا", "Last dictations, newest first")).append("\n")
        append(kept().joinToString("\n\n"))
    }

    private fun vpnActive(): Boolean {
        val network = getSystemService(ConnectivityManager::class.java) ?: return false
        return network.getNetworkCapabilities(network.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    private fun test() {
        if (testing) return
        testing = true
        show()
        thread {
            val result = DevReport.SERVERS.map { (name, url) -> name to DevReport.probe(url) }
            runOnUiThread { testing = false; vpn = vpnActive(); probes = result; show() }
        }
    }

    /** One comparison of the servers, on the developer's tap; its lines are kept before it is shown. */
    private fun compare() {
        if (testing) return
        testing = true
        progress = ""
        show()
        thread {
            val on = DevReport.conditions(this)
            val result = DevReport.compare { done, of ->
                runOnUiThread { progress = tr("${done} از ${of}", "$done of $of"); if (testing) show() }
            }
            val time = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            val all = DevReportData.keep(past.joinToString("\n"), result.map { DevReportData.line(time, it, on) }, DevReportData.KEEP_PROBES)
            runCatching { probesFile().writeText(all) }
            runOnUiThread { testing = false; vpn = on.vpn; routes = result; past = all.lines(); show() }
        }
    }

    private fun send() {
        val uri = runCatching {
            // The folder AppLog writes to, which the logs provider shares.
            val dir = getExternalFilesDir("logs") ?: File(filesDir, "logs")
            val target = File(dir.apply { mkdirs() }, "mirza-developer.txt")
            target.writeText(raw() + "\n\n" + (AppLog.file()?.readText() ?: ""))
            FileProvider.getUriForFile(this, "$packageName.logs", target)
        }.getOrNull() ?: return Snack.show(this, tr("گزارش فرستاده نشد.", "The report couldn't be sent."))
        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .putExtra(Intent.EXTRA_SUBJECT, TITLE).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(share, TITLE))
    }

    companion object {
        val TITLE get() = tr("گزارش توسعه‌دهنده", "Developer report")

        /** The kept comparisons of the servers, one line per server per comparison ([DevReportData.line]). */
        const val PROBES = "dev_probes.txt"
    }
}
