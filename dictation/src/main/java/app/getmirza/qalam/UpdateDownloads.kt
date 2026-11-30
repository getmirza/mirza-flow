package app.getmirza.qalam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PendingIntent.FLAG_IMMUTABLE
import android.app.PendingIntent.FLAG_UPDATE_CURRENT
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit

/**
 * The app update's download, in the background. It is a WorkManager job, so it goes on when the user leaves the
 * app, turns the phone, or the app is stopped, and picks up where it stopped (the file is kept and asked for again
 * from the byte it reached). The screen only watches [State] (a card with a bar) and the notification; nothing
 * locks the app. The file is checked against the published size and SHA-256; only then is it [Phase.READY], and the
 * install starts when the user presses «نصب» (card or notification), never by itself.
 */
object UpdateDownloads {
    enum class Phase { IDLE, DOWNLOADING, READY, FAILED }

    data class State(val phase: Phase = Phase.IDLE, val version: String? = null, val percent: Int? = null, val error: String? = null)

    private const val PREFS = "mirza_update_dl"
    private const val WORK = "app_update_download"
    private const val CHANNEL = "app_update"
    private const val NOTIFICATION_ID = 7421
    private val listeners = CopyOnWriteArraySet<(State) -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun addListener(l: (State) -> Unit) = listeners.add(l)
    fun removeListener(l: (State) -> Unit) = listeners.remove(l)

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun state(context: Context): State {
        val p = prefs(context)
        val phase = runCatching { Phase.valueOf(p.getString("phase", Phase.IDLE.name).orEmpty()) }.getOrDefault(Phase.IDLE)
        val percent = if (p.contains("percent")) p.getInt("percent", 0) else null
        return UpdateCheck.stillNews(State(phase, p.getString("version", null), percent, p.getString("error", null)), AppIdentity.versionName)
    }


    private fun publish(context: Context, state: State) {
        prefs(context).edit().putString("phase", state.phase.name).putString("version", state.version).putString("error", state.error)
            .apply { if (state.percent != null) putInt("percent", state.percent) else remove("percent") }.commit()
        main.post { listeners.forEach { it(state) } }
    }

    /** The downloaded, checked file of [version], or null. */
    fun readyFile(context: Context, version: String): File? =
        File(dir(context), "qalam-$version.apk").takeIf { it.isFile && state(context).let { s -> s.phase == Phase.READY && s.version == version } }

    private fun dir(context: Context) = File(context.applicationContext.cacheDir, "updates").apply { mkdirs() }

    /** Starts (or restarts) the download of [offer]; returns at once. */
    fun start(context: Context, offer: UpdateCheck.Offer) {
        val app = context.applicationContext
        prefs(app).edit().putString("url", offer.url).putString("sha", offer.sha256).putLong("size", offer.sizeBytes)
            .putString("target", offer.version).commit()
        // An older version's file is no use; the same version's half file is kept and resumed.
        dir(app).listFiles()?.filter { !it.name.startsWith("qalam-${offer.version}.apk") }?.forEach { it.delete() }
        publish(app, State(Phase.DOWNLOADING, offer.version, 0))
        val request = OneTimeWorkRequestBuilder<UpdateWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 20, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
        Monitoring.event("update_download_queued", mapOf("version" to offer.version))
    }

    /**
     * True while the download work is queued or running. WorkManager answers late, so call this off the main thread;
     * an unanswered query counts as not alive, and the download then starts again (the same file is resumed).
     */
    fun workAlive(context: Context): Boolean = runCatching {
        WorkManager.getInstance(context.applicationContext).getWorkInfosForUniqueWork(WORK).get(5, TimeUnit.SECONDS)
            .any { it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED }
    }.getOrDefault(false)

    fun cancel(context: Context) {
        val app = context.applicationContext
        WorkManager.getInstance(app).cancelUniqueWork(WORK)
        dir(app).listFiles()?.forEach { it.delete() }
        notifier(app)?.cancel(NOTIFICATION_ID)
        publish(app, State())
        Monitoring.event("update_download_cancelled")
    }

    // ---- the notification ------------------------------------------------------------------------

    private fun notifier(context: Context): NotificationManager? = context.getSystemService(NotificationManager::class.java)

    private fun notify(context: Context, title: String, text: String, percent: Int?, ongoing: Boolean) {
        val manager = notifier(context) ?: return
        runCatching {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("به‌روزرسانی برنامه", "App update"), NotificationManager.IMPORTANCE_LOW))
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, 0, it, FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE)
            }
            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(if (ongoing) android.R.drawable.stat_sys_download else android.R.drawable.stat_sys_download_done)
                .setContentTitle(title).setContentText(text).setOngoing(ongoing).setOnlyAlertOnce(true).setAutoCancel(!ongoing)
                .setContentIntent(open)
            if (percent != null) builder.setProgress(100, percent, false) else if (ongoing) builder.setProgress(0, 0, true)
            manager.notify(NOTIFICATION_ID, builder.build())
        }
    }

    internal fun notifyProgress(context: Context, version: String, percent: Int?) =
        notify(context, tr("در حال دریافت نسخه‌ی ${Dates.persianDigits(version)}", "Downloading version ${Dates.persianDigits(version)}"),
            percent?.let { tr("${Dates.persianDigits(it.toString())}٪ — می‌توانید به کار ادامه دهید", "$it% — you can keep using the app") }.orEmpty(), percent, ongoing = true)

    internal fun notifyReady(context: Context, version: String) =
        notify(context, tr("نسخه‌ی ${Dates.persianDigits(version)} آماده نصب است", "Version ${Dates.persianDigits(version)} is ready to install"),
            tr("برنامه را باز کنید و «نصب» را بزنید.", "Open the app and tap “Install”."), null, ongoing = false)

    internal fun notifyFailed(context: Context, version: String) =
        notify(context, tr("دریافت نسخه‌ی ${Dates.persianDigits(version)} کامل نشد", "Downloading version ${Dates.persianDigits(version)} didn't finish"),
            tr("برنامه را باز کنید و «دوباره» را بزنید.", "Open the app and tap “Retry”."), null, ongoing = false)

    internal fun report(context: Context, state: State) = publish(context, state)

    // ---- the install -----------------------------------------------------------------------------

    /** Hands the checked file to Android's installer; its answer comes to [UpdateReceiver]. True when it was handed over. */
    fun install(context: Context, version: String): Boolean {
        val app = context.applicationContext
        val file = readyFile(app, version) ?: return false
        return runCatching {
            val installer = app.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(app.packageName)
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
                val intent = Intent(app, UpdateReceiver::class.java).putExtra(UpdateReceiver.EXTRA_VERSION, version)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(app, id, intent, flags).intentSender)
            }
            app.getSharedPreferences("mirza_update", Context.MODE_PRIVATE).edit()
                .putString("from", AppIdentity.versionName).putString("to", version).apply()
            notifier(app)?.cancel(NOTIFICATION_ID)
            Monitoring.event("update_install_started", mapOf("version" to version))
            true
        }.getOrElse { e ->
            Report.problem("update_install_failed", e.message ?: e::class.java.simpleName, e)
            false
        }
    }
}

/** Downloads the update in the background, keeps going after interruptions, and checks the file. */
class UpdateWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("mirza_update_dl", Context.MODE_PRIVATE)
        val version = prefs.getString("target", null) ?: return Result.failure()
        val url = prefs.getString("url", null) ?: return Result.failure()
        val sha = prefs.getString("sha", null)
        val size = prefs.getLong("size", 0)
        val started = System.currentTimeMillis()
        return try {
            val dir = File(applicationContext.cacheDir, "updates").apply { mkdirs() }
            val file = UpdateFetcher(http, dir, { isStopped }) { percent ->
                UpdateDownloads.report(applicationContext, UpdateDownloads.State(UpdateDownloads.Phase.DOWNLOADING, version, percent))
                val now = System.currentTimeMillis()
                if (now - lastNotify > 1000) { lastNotify = now; UpdateDownloads.notifyProgress(applicationContext, version, percent) }
            }.fetch(version, url, sha, size)
            UpdateDownloads.report(applicationContext, UpdateDownloads.State(UpdateDownloads.Phase.READY, version, 100))
            UpdateDownloads.notifyReady(applicationContext, version)
            Monitoring.event("update_downloaded", mapOf("version" to version, "ms" to (System.currentTimeMillis() - started), "resumed" to (file.length() > 0), "attempt" to runAttemptCount))
            Result.success()
        } catch (e: UpdateFetcher.BadFile) {
            fail(version, tr("فایل دریافت‌شده سالم نبود و نصب نشد. دوباره امتحان کنید.", "The downloaded file was damaged and wasn't installed. Try again."), e)
        } catch (e: IOException) {
            if (isStopped) return stopped(version)
            if (runAttemptCount < MAX_ATTEMPTS) Result.retry()
            else fail(version, tr("اتصال قطع شد؛ اتصال را بررسی کنید و دوباره امتحان کنید.", "The connection broke; check it and try again."), e)
        }
    }

    /**
     * WorkManager stopped the work. A download that was running is failed (publishes FAILED and replaces the ongoing
     * notification); a cancel has already cleared the saved state, so nothing is said then.
     */
    private fun stopped(version: String): Result {
        if (UpdateCheck.stoppedMidDownload(UpdateDownloads.state(applicationContext), version)) {
            return fail(version, tr("دریافت قطع شد؛ دوباره امتحان کنید.", "The download was stopped; try again."), IOException("stopped"))
        }
        return Result.failure()
    }

    private fun fail(version: String, message: String, e: Exception): Result {
        Monitoring.event("update_download_failed", mapOf("version" to version, "error" to (e.message ?: e::class.java.simpleName).take(120)))
        UpdateDownloads.report(applicationContext, UpdateDownloads.State(UpdateDownloads.Phase.FAILED, version, null, message))
        UpdateDownloads.notifyFailed(applicationContext, version)
        return Result.failure()
    }

    private var lastNotify = 0L

    private companion object {
        const val MAX_ATTEMPTS = 6
        val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }
}

/**
 * The download itself, apart from Android so a test can run it against a small web server: it keeps a half file
 * and asks for the rest from the byte it reached (HTTP Range), then checks size and SHA-256. Throws [BadFile]
 * for a damaged file (the half file is removed), [IOException] for a broken connection (the half file is kept).
 */
class UpdateFetcher(
    private val http: OkHttpClient,
    private val dir: File,
    private val isStopped: () -> Boolean = { false },
    private val onPercent: (Int?) -> Unit = {},
) {
    class BadFile(message: String) : IOException(message)

    fun fetch(version: String, url: String, sha: String?, size: Long): File {
        val ready = File(dir, "qalam-$version.apk")
        // A kept file is used again only when it is still the declared size and digest.
        if (ready.isFile && sha != null && (size <= 0 || ready.length() == size) && sha256(ready) == sha) return ready
        val part = File(dir, "qalam-$version.apk.part")
        val have = if (part.isFile) part.length() else 0L
        val request = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        http.newCall(request).execute().use { res ->
            val resumed = res.code == 206 && have > 0
            if (!res.isSuccessful) {
                if (res.code == 416) part.delete() // the kept part is not of this file: start again
                throw IOException("HTTP ${res.code}")
            }
            val body = res.body ?: throw IOException("empty response")
            val startAt = if (resumed) have else 0L
            // An answer longer than the declared size is refused before it is read (wave 2b review, U-2).
            if (size > 0 && body.contentLength() > 0 && startAt + body.contentLength() > size) { part.delete(); throw BadFile("size ${startAt + body.contentLength()} > $size") }
            val total = (body.contentLength().takeIf { it > 0 }?.plus(startAt)) ?: size
            var done = startAt
            var last = -1
            java.io.FileOutputStream(part, resumed).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        if (isStopped()) throw IOException("stopped")
                        val n = input.read(buf)
                        if (n < 0) break
                        done += n
                        if (size > 0 && done > size) { part.delete(); throw BadFile("size $done > $size") }
                        out.write(buf, 0, n)
                        val percent = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else null
                        if (percent != last) { last = percent ?: -1; onPercent(percent) }
                    }
                }
            }
        }
        if (size > 0 && part.length() != size) { part.delete(); throw BadFile("size ${part.length()} != $size") }
        if (sha != null && sha256(part) != sha) { part.delete(); throw BadFile("sha256 mismatch") }
        // A file that did not take its name is not the checked file (wave 2b review, U-1).
        if (!part.renameTo(ready)) throw IOException("rename failed")
        return ready
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; digest.update(buf, 0, n) }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
