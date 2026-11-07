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
 * Test builds ([AppIdentity.updateChannel] = "beta") also look at the app's own test address ([AppIdentity.betaUpdateUrl]), where test versions are
 * published; ordinary installs only see the public release.
 */
class AppUpdater(
    private val activity: Activity,
    private val io: Executor,
    private val api: MirzaApi,
    /** The newer version, or null: Home shows a card «نسخهٔ تازه آماده است» while there is one. */
    private val onOffer: (UpdateCheck.Offer?) -> Unit = {},
) {
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    /** Waiting for the user to allow installs from this app (they went to the settings screen). */
    private var waitingForPermission: UpdateCheck.Offer? = null
    @Volatile private var cancelled = false
    /** The update window on screen, if any; a second one never opens over it. */
    private var dialog: Dialog? = null
    private var offer: UpdateCheck.Offer? = null
    private var lastCheck = 0L

    /**
     * At app start and when the app comes back ([manual] false: quiet when there is nothing, and no window while
     * the user has said «بعداً» in the last hours), or from «بررسی به‌روزرسانی» ([manual] true: always answers).
     */
    fun check(manual: Boolean) {
        reportFinishedUpdate()
        lastCheck = System.currentTimeMillis()
        io.execute {
            val current = AppIdentity.versionName
            // The public release is announced by the server for the full app only; the keyboard app has test builds so far.
            val stable = if (AppIdentity.hasPublicRelease) api.fetchAppConfig()?.let { offerFrom(it, current, UpdateCheck.STABLE) } else null
            val beta = if (AppIdentity.updateChannel == UpdateCheck.BETA) fetchBeta()?.let { offerFrom(it, current, UpdateCheck.BETA) } else null
            val found = UpdateCheck.newest(stable, beta)
            main.post {
                if (activity.isDestroyed || activity.isFinishing) return@post
                offer = found
                onOffer(found)
                when {
                    found != null && (manual || found.required || !snoozed(found)) -> offerDialog(found)
                    found == null && manual -> Snack.show(activity, tr("نسخهٔ شما (${Dates.persianDigits(current)}) تازه‌ترین است.", "Your version (${Dates.persianDigits(current)}) is the latest."))
                }
            }
        }
    }

    /** The «به‌روزرسانی» button of Home's card: straight to the download (or the install, if already downloaded). */
    fun updateNow() {
        val o = offer ?: return check(manual = true)
        if (dialog?.isShowing == true) return
        start(o)
    }

    /**
     * The activity came back: continue an update that waited for «اجازهٔ نصب» in the settings, or look again
     * when the last look is old (an app left open in the background never starts again, so a check only at
     * start would miss new versions for days).
     */
    fun onResume() {
        val waiting = waitingForPermission
        if (waiting != null) {
            if (!canInstall()) return
            waitingForPermission = null
            download(waiting)
            return
        }
        if (System.currentTimeMillis() - lastCheck >= RECHECK_MS) check(manual = false)
    }

    private fun snoozed(o: UpdateCheck.Offer) =
        prefs.getString(KEY_SNOOZED_VERSION, null) == o.version && System.currentTimeMillis() < prefs.getLong(KEY_SNOOZED_UNTIL, 0)

    private fun snooze(o: UpdateCheck.Offer) {
        prefs.edit().putString(KEY_SNOOZED_VERSION, o.version).putLong(KEY_SNOOZED_UNTIL, System.currentTimeMillis() + SNOOZE_MS).apply()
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
        val req = Request.Builder().url("${AppIdentity.betaUpdateUrl}?t=${System.currentTimeMillis() / 60_000}").build()
        http.newCall(req).execute().use { if (it.isSuccessful) JSONObject(it.body?.string().orEmpty()) else null }
    }.getOrNull()

    private fun offerDialog(offer: UpdateCheck.Offer) {
        if (dialog?.isShowing == true) return
        Monitoring.event("update_offered", mapOf("version" to offer.version, "channel" to offer.channel, "required" to offer.required))
        val message = tr("نسخهٔ ${Dates.persianDigits(offer.version)} میرزا قلم آماده است.", "Mirza Qalam ${Dates.persianDigits(offer.version)} is ready.") +
            (if (offer.channel == UpdateCheck.BETA) tr(" (نسخهٔ آزمایشی)", " (test version)") else "") +
            (if (offer.changelog.isNotEmpty()) "\n\n${offer.changelog}" else "") +
            (if (offer.required) tr("\n\nاین نسخه برای ادامهٔ کار لازم است.", "\n\nThis version is needed to keep using the app.") else "")
        val update = DialogButton(tr("به‌روزرسانی", "Update"), DialogButton.Style.PRIMARY) { start(offer) }
        val buttons = if (offer.required) listOf(update) else listOf(DialogButton(tr("بعداً", "Later")) { snooze(offer) }, update)
        dialog = MirzaDialog.show(activity, tr("به‌روزرسانی میرزا قلم", "Update Mirza Qalam"), message, buttons, cancelable = !offer.required)
    }

    private fun start(offer: UpdateCheck.Offer) {
        if (canInstall()) { download(offer); return }
        // Android asks once per app: «اجازهٔ نصب از این منبع».
        dialog = MirzaDialog.show(
            activity, tr("یک اجازه لازم است", "One permission needed"),
            tr("برای نصب نسخهٔ تازه، اندروید یک‌بار می‌پرسد که میرزا قلم اجازهٔ نصب داشته باشد. در صفحهٔ بعد آن را روشن کنید و برگردید؛ دریافت خودش ادامه پیدا می‌کند.", "To install the new version, Android asks once whether Mirza Qalam may install apps. Turn it on on the next screen and come back; the download carries on by itself."),
            listOf(
                DialogButton(tr("بعداً", "Later")),
                DialogButton(tr("رفتن به تنظیمات", "Open settings"), DialogButton.Style.PRIMARY) {
                    waitingForPermission = offer
                    Monitoring.event("update_permission_asked", mapOf("version" to offer.version))
                    runCatching {
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                    }.onFailure { waitingForPermission = null; Snack.show(activity, tr("صفحهٔ تنظیمات باز نشد.", "The settings screen didn't open.")) }
                },
            ),
        )
    }

    private fun canInstall() = activity.packageManager.canRequestPackageInstalls()

    private fun download(offer: UpdateCheck.Offer) {
        cancelled = false
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; isIndeterminate = true; styleMirza() }
        val label = activity.text(tr("در حال دریافت…", "Downloading…"), MirzaTokens.Type.caption, MirzaTokens.textSecondary)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(label, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }
        val progress = MirzaDialog.show(
            activity, tr("دریافت نسخهٔ ${Dates.persianDigits(offer.version)}", "Downloading version ${Dates.persianDigits(offer.version)}"), null,
            listOf(DialogButton(tr("لغو", "Cancel")) { cancelled = true }), content = box, cancelable = false,
        )
        dialog = progress
        val started = System.currentTimeMillis()
        io.execute {
            val result = runCatching { fetch(offer) { percent -> main.post { showProgress(bar, label, percent) } } }
            main.post {
                runCatching { progress.dismiss() }
                if (activity.isDestroyed) return@post
                result.onSuccess { (file, reused) ->
                    Monitoring.event("update_downloaded", mapOf("version" to offer.version, "ms" to (System.currentTimeMillis() - started), "reused" to reused))
                    install(offer, file)
                }.onFailure { e ->
                    if (cancelled) return@onFailure
                    Monitoring.event("update_download_failed", mapOf("version" to offer.version, "error" to (e.message ?: e::class.java.simpleName)))
                    dialog = MirzaDialog.show(
                        activity, tr("دریافت نشد", "Download failed"),
                        if (e is BadFile) tr("فایل دریافت‌شده سالم نبود و نصب نشد. دوباره امتحان کنید.", "The downloaded file was damaged and wasn't installed. Try again.") else tr("اتصال را بررسی کنید و دوباره امتحان کنید.", "Check your connection and try again."),
                        listOf(DialogButton(tr("بستن", "Close")), DialogButton(tr("دوباره", "Retry"), DialogButton.Style.PRIMARY) { download(offer) }),
                    )
                }
            }
        }
    }

    private fun showProgress(bar: ProgressBar, label: TextView, percent: Int?) {
        if (percent == null) return
        bar.isIndeterminate = false
        bar.progress = percent
        label.text = tr("در حال دریافت · ${Dates.persianDigits(percent.toString())}٪", "Downloading · ${Dates.persianDigits(percent.toString())}%")
    }

    private class BadFile(message: String) : IOException(message)

    /**
     * Downloads to the app's own cache, hashing on the way; the file is kept only when size and hash match.
     * A file of this version that was downloaded and checked before (the user closed Android's «نصب» screen)
     * is used again after checking it once more; the second answer is true then.
     */
    private fun fetch(offer: UpdateCheck.Offer, onPercent: (Int?) -> Unit): Pair<File, Boolean> {
        val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
        val ready = File(dir, "qalam-${offer.version}.apk")
        if (ready.isFile && offer.sha256 != null && sha256(ready) == offer.sha256) return ready to true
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
        part.renameTo(ready)
        return ready to false
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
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
                .putString(KEY_FROM, AppIdentity.versionName).putString(KEY_TO, offer.version).apply()
            Monitoring.event("update_install_started", mapOf("version" to offer.version))
        }.onFailure { e ->
            Report.problem("update_install_failed", e.message ?: e::class.java.simpleName, e)
            Snack.show(activity, tr("نصب شروع نشد؛ دوباره امتحان کنید.", "The installation didn't start; try again."))
        }
    }

    /** First start after an update: say so once, for the update log. */
    private fun reportFinishedUpdate() {
        val from = prefs.getString(KEY_FROM, null) ?: return
        val to = prefs.getString(KEY_TO, null)
        if (to != AppIdentity.versionName) return
        prefs.edit().remove(KEY_FROM).remove(KEY_TO).apply()
        Monitoring.event("app_updated", mapOf("from" to from, "to" to to))
    }

    companion object {
        private const val PREFS = "mirza_update"
        private const val KEY_FROM = "from"
        private const val KEY_TO = "to"
        private const val KEY_SNOOZED_VERSION = "snoozed_version"
        private const val KEY_SNOOZED_UNTIL = "snoozed_until"
        /** «بعداً» keeps the window away for this long; Home's card stays. */
        private const val SNOOZE_MS = 6 * 60 * 60 * 1000L
        /** Coming back to the app looks again when the last look is older than this. */
        private const val RECHECK_MS = 30 * 60 * 1000L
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
                    Toast.makeText(context, tr("نصب نسخهٔ تازه نشد. دوباره از «به‌روزرسانی» امتحان کنید.", "The new version wasn't installed. Try again from “Update”."), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    companion object {
        const val EXTRA_VERSION = "version"
    }
}
