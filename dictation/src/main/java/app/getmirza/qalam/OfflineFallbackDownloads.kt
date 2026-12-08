package app.getmirza.qalam

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PendingIntent.FLAG_IMMUTABLE
import android.app.PendingIntent.FLAG_UPDATE_CURRENT
import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit

/**
 * Durable queue and persistence for the post-first-dictation offline fallback download.
 *
 * Uses [WorkManager] so a queued or running fallback download survives leaving the screen, switching apps, or
 * process death, and resumes partial files via [ModelDownloads.runForWorker]. Never changes [Prefs.useOfflineModel].
 */
object OfflineFallbackDownloads {
    private const val PREFS = "mirza_offline_fallback"
    private const val WORK = "offline_fallback_download"
    private const val CHANNEL = "offline_fallback"
    private const val NOTIFICATION_ID = 7422

    private const val KEY_DISMISSED = "dismissed"
    private const val KEY_QUEUED = "queued"
    private const val KEY_WIFI_ONLY = "wifi_only"
    private const val KEY_MODEL_ID = "model_id"
    private const val KEY_ERROR = "error"
    internal const val REQUEST_ID = "request_id"

    /** Replaced in unit tests so Activity/Robolectric checks run without starting Android WorkManager. */
    @androidx.annotation.VisibleForTesting @Volatile var scheduleWork: (Context, Boolean, String) -> Unit = ::enqueueWorkManager
    @androidx.annotation.VisibleForTesting @Volatile var cancelWork: (Context) -> Unit = ::cancelWorkManager

    @androidx.annotation.VisibleForTesting @Volatile
    var checkLiveWork: (Context, String?, (Boolean) -> Unit) -> Unit = ::findLiveWork

    private val listeners = CopyOnWriteArraySet<(OfflineModelSpec?) -> Unit>()
    private val main = Handler(Looper.getMainLooper())

    fun listen(listener: (OfflineModelSpec?) -> Unit) = listeners.add(listener)
    fun unlisten(listener: (OfflineModelSpec?) -> Unit) = listeners.remove(listener)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun targetModel(context: Context): OfflineModelSpec = OfflineModels.current(context)

    fun fitsPhone(context: Context, model: OfflineModelSpec): Boolean {
        val ram = runCatching {
            val info = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
            info.totalMem / (1024L * 1024L)
        }.getOrDefault(0L)
        return OfflineModels.fits(model, ram)
    }

    fun isQueued(context: Context): Boolean = prefs(context).getBoolean(KEY_QUEUED, false)

    fun isWifiOnly(context: Context): Boolean = prefs(context).getBoolean(KEY_WIFI_ONLY, true)

    fun isDismissed(context: Context): Boolean = prefs(context).getBoolean(KEY_DISMISSED, false)

    fun savedError(context: Context): String? = prefs(context).getString(KEY_ERROR, null)

    internal fun savedModelId(context: Context): String? = prefs(context).getString(KEY_MODEL_ID, null)

    fun readInput(context: Context, prefs: Prefs, api: MirzaApi): OfflineFallback.Input {
        val app = context.applicationContext
        val model = targetModel(app)
        val active = ModelDownloads.state
        val ready = prefs.isOfflineModelDownloaded()
        val totalMb = OfflineModels.downloadMb(model, EnginePack.isInstalled(app), modelReady = false)
        val packKept = if (model.runtime.needsPack && !EnginePack.isInstalled(app)) {
            listOf("engine-pack.zip", "engine-pack.zip.unchecked", "engine-pack.zip.unchecked.part")
                .map { java.io.File(app.cacheDir, it) }
                .firstOrNull { it.isFile }?.length() ?: 0L
        } else 0L
        val keptMb = if (ready) 0 else ((OfflineModel.bytesOnPhone(app, model) + packKept + 500_000L) / 1_000_000L).toInt()
        val metered = runCatching {
            app.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered
        }.getOrNull() ?: false
        val activeThis = active?.takeIf { it.fallback && !ModelDownloads.isStopping() }
        return OfflineFallback.Input(
            supported = OfflineSetup.isSupported(),
            fits = fitsPhone(app, model),
            signedIn = api.auth.isSignedIn,
            preferOffline = prefs.useOfflineModel,
            modelReady = ready,
            hadFirstDictation = prefs.firstDictationCounted,
            onboardingCompleted = prefs.onboardingCompleted,
            dismissed = isDismissed(app),
            queued = isQueued(app),
            wifiOnly = isWifiOnly(app),
            downloading = activeThis != null,
            fraction = activeThis?.fraction,
            error = savedError(app),
            online = OfflineEngine.isOnline(app),
            metered = metered,
            keptMb = keptMb,
            totalMb = totalMb,
        )
    }

    fun state(context: Context, prefs: Prefs, api: MirzaApi): OfflineFallback.State =
        OfflineFallback.decide(readInput(context, prefs, api))

    /** Starts downloading the fallback model immediately on the current network, backed by WorkManager. */
    @Synchronized
    fun startNow(context: Context, surface: String) {
        val app = context.applicationContext
        val model = targetModel(app)
        val requestId = UUID.randomUUID().toString()
        prefs(app).edit()
            .putString(REQUEST_ID, requestId)
            .putBoolean(KEY_DISMISSED, false)
            .putBoolean(KEY_QUEUED, true)
            .putBoolean(KEY_WIFI_ONLY, false)
            .putString(KEY_MODEL_ID, model.id)
            .remove(KEY_ERROR)
            .commit()
        Monitoring.event("offline_fallback_download_started", mapOf("model" to model.id, "surface" to surface))
        scheduleWork(app, false, requestId)
        notifyChanged(null)
    }

    /** Queues the fallback model for background download once network constraints (Wi-Fi by default) are met. */
    @Synchronized
    fun enqueue(context: Context, wifiOnly: Boolean = true, surface: String) {
        val app = context.applicationContext
        val model = targetModel(app)
        val requestId = UUID.randomUUID().toString()
        prefs(app).edit()
            .putString(REQUEST_ID, requestId)
            .putBoolean(KEY_DISMISSED, false)
            .putBoolean(KEY_QUEUED, true)
            .putBoolean(KEY_WIFI_ONLY, wifiOnly)
            .putString(KEY_MODEL_ID, model.id)
            .remove(KEY_ERROR)
            .commit()
        Monitoring.event(
            "offline_fallback_queued",
            mapOf("model" to model.id, "wifi_only" to wifiOnly, "surface" to surface),
        )
        scheduleWork(app, wifiOnly, requestId)
        notifyChanged(null)
    }

    /** Restore a durable request if WorkManager has no unfinished worker for it. */
    fun recoverQueued(context: Context) {
        val app = context.applicationContext
        if (!isQueued(app)) return
        val requestId = prefs(app).getString(REQUEST_ID, null)
        checkLiveWork(app, requestId) { live ->
            if (!live) restoreMissingWork(app, requestId)
        }
    }

    @Synchronized
    private fun restoreMissingWork(app: Context, previousId: String?) {
        if (!ownsQueue(app, previousId)) return
        val requestId = previousId ?: UUID.randomUUID().toString()
        prefs(app).edit().putString(REQUEST_ID, requestId).commit()
        scheduleWork(app, isWifiOnly(app), requestId)
    }

    /** Stops an active download while preserving partial bytes on disk for later resumption. */
    @Synchronized
    fun stop(context: Context) {
        val app = context.applicationContext
        cancelWork(app)
        val targetId = targetModel(app).id
        if (ModelDownloads.state?.fallback == true) {
            ModelDownloads.stop()
        }
        prefs(app).edit()
            .putBoolean(KEY_QUEUED, false)
            .remove(KEY_ERROR)
            .commit()
        Monitoring.event("offline_fallback_stopped", mapOf("model" to targetId))
        notifyChanged(null)
    }

    /** Cancels a pending queued download without dismissing future eligibility if requested again. */
    @Synchronized
    fun cancelQueue(context: Context) {
        val app = context.applicationContext
        cancelWork(app)
        prefs(app).edit()
            .putBoolean(KEY_QUEUED, false)
            .remove(KEY_ERROR)
            .commit()
        Monitoring.event("offline_fallback_cancelled", mapOf("model" to targetModel(app).id))
        notifyChanged(null)
    }

    /** Hides the post-first-dictation offer card while keeping keyboard no-internet recovery available. */
    fun dismiss(context: Context, fromPhase: OfflineFallback.Phase) {
        val app = context.applicationContext
        prefs(app).edit()
            .putBoolean(KEY_DISMISSED, true)
            .remove(KEY_ERROR)
            .commit()
        Monitoring.event("offline_fallback_dismissed", mapOf("phase" to fromPhase.name.lowercase()))
        notifyChanged(null)
    }

    /** Clears fallback queue/dismissal state when signing out so nothing downloads or lingers without an account. */
    @Synchronized
    fun onSignOut(context: Context) {
        val app = context.applicationContext
        cancelWork(app)
        if (ModelDownloads.state?.fallback == true) {
            ModelDownloads.stop()
        }
        prefs(app).edit()
            .putBoolean(KEY_QUEUED, false)
            .putBoolean(KEY_DISMISSED, false)
            .remove(KEY_ERROR)
            .remove(KEY_MODEL_ID)
            .commit()
        notifyChanged(null)
    }

    internal fun ownsQueue(context: Context, requestId: String?): Boolean =
        isQueued(context) && prefs(context).getString(REQUEST_ID, null) == requestId

    @Synchronized
    internal fun finish(context: Context, requestId: String?, model: OfflineModelSpec? = null): Boolean {
        if (!ownsQueue(context, requestId)) return false
        prefs(context).edit()
            .putBoolean(KEY_QUEUED, false)
            .remove(KEY_ERROR)
            .commit()
        notifyChanged(model)
        return true
    }

    @androidx.annotation.VisibleForTesting(otherwise = androidx.annotation.VisibleForTesting.PACKAGE_PRIVATE)
    @Synchronized
    fun recordFailure(context: Context, requestId: String?, error: String): Boolean {
        if (!ownsQueue(context, requestId)) return false
        prefs(context).edit()
            .putBoolean(KEY_QUEUED, false)
            .putString(KEY_ERROR, error)
            .commit()
        notifyChanged(null)
        return true
    }

    internal fun notifyChanged(finished: OfflineModelSpec?) {
        main.post { listeners.forEach { it(finished) } }
    }

    internal fun notifyCompleted(context: Context) {
        val app = context.applicationContext
        val manager = app.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL,
                    tr("پشتیبان آفلاین", "Offline backup"),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            val open = app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
                PendingIntent.getActivity(app, 0, it, FLAG_UPDATE_CURRENT or FLAG_IMMUTABLE)
            }
            val builder = Notification.Builder(app, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(tr("پشتیبان آفلاین میرزا آماده است", "Mirza offline backup is ready"))
                .setContentText(tr("هنگام قطعی اینترنت، دیکته خودکار روی گوشی انجام می‌شود.", "When there is no internet, dictation runs automatically on the phone."))
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
            manager.notify(NOTIFICATION_ID, builder.build())
        }
    }

    private fun findLiveWork(context: Context, requestId: String?, done: (Boolean) -> Unit) {
        val future = runCatching { WorkManager.getInstance(context).getWorkInfosForUniqueWork(WORK) }
            .getOrNull() ?: return
        future.addListener({
            val work = runCatching { future.get() }.getOrNull() ?: return@addListener
            done(work.any { info ->
                !info.state.isFinished && (requestId == null || requestTag(requestId) in info.tags)
            })
        }, { main.post(it) })
    }

    private fun requestTag(requestId: String) = "$WORK:$requestId"

    private fun enqueueWorkManager(context: Context, wifiOnly: Boolean, requestId: String) {
        val app = context.applicationContext
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<OfflineFallbackWorker>()
            .setInputData(workDataOf(REQUEST_ID to requestId))
            .addTag(requestTag(requestId))
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        runCatching {
            WorkManager.getInstance(app).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
        }
    }

    private fun cancelWorkManager(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK)
        }
    }

    @androidx.annotation.VisibleForTesting
    fun resetForTest(context: Context) {
        prefs(context).edit().clear().commit()
        scheduleWork = ::enqueueWorkManager
        cancelWork = ::cancelWorkManager
        checkLiveWork = ::findLiveWork
    }
}

/** Background worker that fetches the fallback offline model reliably across process restarts. */
class OfflineFallbackWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        val requestId = inputData.getString(OfflineFallbackDownloads.REQUEST_ID)
        fun ownsQueue() = OfflineFallbackDownloads.ownsQueue(app, requestId)
        if (!ownsQueue()) return Result.success()
        val prefs = Prefs(app)
        val signedIn = prefs.refreshToken.isNotEmpty() || prefs.accessToken.isNotEmpty()
        if (!signedIn || prefs.useOfflineModel) {
            OfflineFallbackDownloads.finish(app, requestId)
            return Result.success()
        }
        if (OfflineSetup.isReady(app)) {
            OfflineFallbackDownloads.finish(app, requestId)
            return Result.success()
        }
        val model = OfflineFallbackDownloads.targetModel(app)
        return when (val outcome = ModelDownloads.runForWorker(app, model, isCancelled = { isStopped || !ownsQueue() }, onProgress = {})) {
            ModelDownloads.WorkerOutcome.BUSY -> Result.retry()
            ModelDownloads.WorkerOutcome.READY -> {
                if (!OfflineFallbackDownloads.finish(app, requestId, model)) return Result.success()
                Monitoring.event("offline_fallback_download_done", mapOf("model" to model.id))
                OfflineFallbackDownloads.notifyCompleted(app)
                Result.success()
            }
            is ModelDownloads.WorkerOutcome.STOPPED -> {
                if (outcome.byUser || !ownsQueue()) {
                    // The stop action owns queue state. A newer request may already be queued.
                    Result.success()
                } else {
                    // Constraint dropped mid-download (e.g. Wi-Fi lost): keep queued = true so WorkManager resumes later.
                    OfflineFallbackDownloads.notifyChanged(null)
                    Result.retry()
                }
            }
            is ModelDownloads.WorkerOutcome.FAILED -> {
                val e = outcome.error
                if (e !is ModelDownloadException && runAttemptCount < MAX_RETRIES) {
                    OfflineFallbackDownloads.notifyChanged(null)
                    Result.retry()
                } else {
                    val msg = UserErrors.text(e, tr("دانلود نشد", "Download failed"))
                    if (!OfflineFallbackDownloads.recordFailure(app, requestId, msg)) return Result.success()
                    Report.problem("offline_fallback_download_failed", "model=${model.id}: ${e.message ?: e::class.java.simpleName}", e)
                    Monitoring.event("offline_fallback_download_failed", mapOf("model" to model.id))
                    Result.failure()
                }
            }
        }
    }

    private companion object {
        const val MAX_RETRIES = 3
    }
}
