package app.getmirza.qalam

import android.app.Activity
import android.app.Dialog
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Updates the app from inside the app: finds a newer version ([UpdateCheck]), downloads it with a progress bar,
 * checks the file against the published size and SHA-256, and hands it to Android's installer. Android shows its
 * own «نصب» screen; the very first time it also asks to allow installs from میرزا قلم.
 *
 * Test builds (BuildConfig.UPDATE_CHANNEL = "beta") also look at getmirza.ir/app/beta/, where test versions are
 * published; ordinary installs only see the public release.
 */
class AppUpdater(private val activity: Activity, private val io: Executor, private val api: MirzaApi) {
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    /** Waiting for the user to allow installs from this app (they went to the settings screen). */
    private var waitingForPermission: UpdateCheck.Offer? = null
    @Volatile private var cancelled = false
    private var shown = false

    /** At app start ([manual] false: quiet when there is nothing) or from «بررسی به‌روزرسانی» ([manual] true). */
    fun check(manual: Boolean) {
        reportFinishedUpdate()
        io.execute {
            val current = BuildConfig.VERSION_NAME
            val stable = api.fetchAppConfig()?.let { offerFrom(it, current, UpdateCheck.STABLE) }
            val beta = if (BuildConfig.UPDATE_CHANNEL == UpdateCheck.BETA) fetchBeta()?.let { offerFrom(it, current, UpdateCheck.BETA) } else null
            val offer = UpdateCheck.newest(stable, beta)
            main.post {
                if (activity.isDestroyed || activity.isFinishing) return@post
                when {
                    offer != null -> offerDialog(offer)
                    manual -> Snack.show(activity, "نسخهٔ شما (${Dates.persianDigits(current)}) تازه‌ترین است.")
                }
            }
        }
    }

    /** The activity came back (perhaps from the settings screen): continue a waiting update. */
    fun onResume() {
        val offer = waitingForPermission ?: return
        if (!canInstall()) return
        waitingForPermission = null
        download(offer)
    }

    private fun offerFrom(o: JSONObject, current: String, channel: String) = UpdateCheck.offer(
        latest = o.optString("latest_version"),
        minVersion = o.optString("min_version"),
        url = o.optString("update_url").ifEmpty { null },
        changelog = o.optString("changelog"),
        current = current,
        sha256 = o.optString("sha256").ifEmpty { null },
        sizeBytes = o.optLong("size_bytes", 0),
        channel = channel,
    )

    private fun fetchBeta(): JSONObject? = runCatching {
        // The time in the address keeps a cache from handing back an old list.
        val req = Request.Builder().url("$BETA_URL?t=${System.currentTimeMillis() / 60_000}").build()
        http.newCall(req).execute().use { if (it.isSuccessful) JSONObject(it.body?.string().orEmpty()) else null }
    }.getOrNull()

    private fun offerDialog(offer: UpdateCheck.Offer) {
        if (shown) return
        shown = true
        Monitoring.event("update_offered", mapOf("version" to offer.version, "channel" to offer.channel, "required" to offer.required))
        val message = "نسخهٔ ${Dates.persianDigits(offer.version)} میرزا قلم آماده است." +
            (if (offer.channel == UpdateCheck.BETA) " (نسخهٔ آزمایشی)" else "") +
            (if (offer.changelog.isNotEmpty()) "\n\n${offer.changelog}" else "") +
            (if (offer.required) "\n\nاین نسخه برای ادامهٔ کار لازم است." else "")
        val update = DialogButton("به‌روزرسانی", DialogButton.Style.PRIMARY) { start(offer) }
        val buttons = if (offer.required) listOf(update) else listOf(DialogButton("بعداً") { shown = false }, update)
        MirzaDialog.show(activity, "به‌روزرسانی میرزا قلم", message, buttons, cancelable = !offer.required)
    }

    private fun start(offer: UpdateCheck.Offer) {
        if (canInstall()) { download(offer); return }
        // Android asks once per app: «اجازهٔ نصب از این منبع».
        MirzaDialog.show(
            activity, "یک اجازه لازم است",
            "برای نصب نسخهٔ تازه، اندروید یک‌بار می‌پرسد که میرزا قلم اجازهٔ نصب داشته باشد. در صفحهٔ بعد آن را روشن کنید و برگردید؛ دریافت خودش ادامه پیدا می‌کند.",
            listOf(
                DialogButton("بعداً") { shown = false },
                DialogButton("رفتن به تنظیمات", DialogButton.Style.PRIMARY) {
                    waitingForPermission = offer
                    Monitoring.event("update_permission_asked", mapOf("version" to offer.version))
                    runCatching {
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                    }.onFailure { waitingForPermission = null; Snack.show(activity, "صفحهٔ تنظیمات باز نشد.") }
                },
            ),
        )
    }

    private fun canInstall() = activity.packageManager.canRequestPackageInstalls()

    private fun download(offer: UpdateCheck.Offer) {
        cancelled = false
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true; styleMirza() }
        val label = activity.text("در حال دریافت…", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(label, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }
        val dialog = MirzaDialog.show(
            activity, "دریافت نسخهٔ ${Dates.persianDigits(offer.version)}", null,
            listOf(DialogButton("لغو") { cancelled = true; shown = false }), content = box, cancelable = false,
        )
        val started = System.currentTimeMillis()
        io.execute {
            val result = runCatching { fetch(offer) { percent -> main.post { showProgress(bar, label, percent) } } }
            main.post {
                runCatching { dialog.dismiss() }
                if (activity.isDestroyed) return@post
                result.onSuccess { file ->
                    Monitoring.event("update_downloaded", mapOf("version" to offer.version, "ms" to (System.currentTimeMillis() - started)))
                    install(offer, file)
                }.onFailure { e ->
                    shown = false
                    if (cancelled) return@onFailure
                    Monitoring.event("update_download_failed", mapOf("version" to offer.version, "error" to (e.message ?: e::class.java.simpleName)))
                    MirzaDialog.show(
                        activity, "دریافت نشد",
                        if (e is BadFile) "فایل دریافت‌شده سالم نبود و نصب نشد. دوباره امتحان کنید." else "اتصال را بررسی کنید و دوباره امتحان کنید.",
                        listOf(DialogButton("بستن"), DialogButton("دوباره", DialogButton.Style.PRIMARY) { download(offer) }),
                    )
                }
            }
        }
    }

    private fun showProgress(bar: ProgressBar, label: TextView, percent: Int?) {
        if (percent == null) return
        bar.isIndeterminate = false
        bar.progress = percent
        label.text = "در حال دریافت · ${Dates.persianDigits(percent.toString())}٪"
    }

    private class BadFile(message: String) : IOException(message)

    /** Downloads to the app's own cache, hashing on the way; the file is kept only when size and hash match. */
    private fun fetch(offer: UpdateCheck.Offer, onPercent: (Int?) -> Unit): File {
        val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // an older or half download
        val part = File(dir, "qalam-${offer.version}.apk.part")
        val digest = MessageDigest.getInstance("SHA-256")
        http.newCall(Request.Builder().url(offer.url).build()).execute().use { res ->
            if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
            val body = res.body ?: throw IOException("empty response")
            val total = body.contentLength().takeIf { it > 0 } ?: offer.sizeBytes
            var done = 0L
            var lastPercent = -1
            body.byteStream().use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (cancelled) throw IOException("cancelled")
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        digest.update(buf, 0, n)
                        done += n
                        val percent = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else null
                        if (percent != lastPercent) { lastPercent = percent ?: -1; onPercent(percent) }
                    }
                }
            }
            if (offer.sizeBytes > 0 && done != offer.sizeBytes) { part.delete(); throw BadFile("size $done != ${offer.sizeBytes}") }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (offer.sha256 != null && hash != offer.sha256) { part.delete(); throw BadFile("sha256 mismatch") }
        return File(dir, "qalam-${offer.version}.apk").also { part.renameTo(it) }
    }

    /** Hands the file to Android's installer; its answer comes to [UpdateReceiver]. */
    private fun install(offer: UpdateCheck.Offer, file: File) {
        runCatching {
            val installer = activity.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(activity.packageName)
                setSize(file.length())
                // Once this app has installed itself, later updates may go without the extra «نصب» screen.
                if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                file.inputStream().use { input ->
                    session.openWrite("qalam.apk", 0, file.length()).use { out ->
                        input.copyTo(out)
                        session.fsync(out)
                    }
                }
                val intent = Intent(activity, UpdateReceiver::class.java).putExtra(UpdateReceiver.EXTRA_VERSION, offer.version)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(activity, id, intent, flags).intentSender)
            }
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_FROM, BuildConfig.VERSION_NAME).putString(KEY_TO, offer.version).apply()
            Monitoring.event("update_install_started", mapOf("version" to offer.version))
        }.onFailure { e ->
            shown = false
            Report.problem("update_install_failed", e.message ?: e::class.java.simpleName, e)
            Snack.show(activity, "نصب شروع نشد؛ دوباره امتحان کنید.")
        }
    }

    /** First start after an update: say so once, for the update log. */
    private fun reportFinishedUpdate() {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val from = prefs.getString(KEY_FROM, null) ?: return
        val to = prefs.getString(KEY_TO, null)
        if (to != BuildConfig.VERSION_NAME) return
        prefs.edit().remove(KEY_FROM).remove(KEY_TO).apply()
        Monitoring.event("app_updated", mapOf("from" to from, "to" to to))
    }

    companion object {
        const val BETA_URL = "https://getmirza.ir/app/beta/latest.json"
        private const val PREFS = "mirza_update"
        private const val KEY_FROM = "from"
        private const val KEY_TO = "to"
    }
}

/** Android's installer answers here: it may need the user's «نصب», or say that it failed. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Monitoring.event("update_installed", mapOf("version" to version))
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                Monitoring.event("update_install_failed", mapOf("version" to version, "status" to status, "message" to message.take(200)))
                // Aborted is the user's «لغو» on Android's screen: nothing to explain.
                if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                    Toast.makeText(context, "نصب نسخهٔ تازه نشد. دوباره از «به‌روزرسانی» امتحان کنید.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    companion object {
        const val EXTRA_VERSION = "version"
    }
}
