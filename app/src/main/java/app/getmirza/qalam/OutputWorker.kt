package app.getmirza.qalam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * One output of one recording (minutes, booklet, …), run by Android's job scheduler like [TextWorker]: only with
 * internet, kept after the app closes or the phone restarts, tried again with growing waits. The steps are in
 * [FileOutputs.work].
 *
 * The server makes it as a task of its own; this only asks how it stands, so a cut connection loses nothing. While it
 * runs, a quiet notification shows it, like [TextWorker], so the result also arrives while the user is elsewhere.
 */
class OutputWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, -1)
        val key = inputData.getString(KEY_OUTPUT)
        if (id < 0 || key.isNullOrEmpty()) return Result.success()
        val outputs = FileOutputs.get(applicationContext)
        // Android may refuse a notification for work that started in the background; the work then runs anyway.
        runCatching { setForegroundAsync(foregroundInfo(id, key)).get() }
        val outcome = outputs.work(id, key) { isStopped }
        // Android took this turn away: it starts the job again itself, and this is not a failed try.
        if (isStopped) return Result.retry()
        return when (outcome) {
            LibraryTranscriber.Outcome.DONE, LibraryTranscriber.Outcome.STOPPED -> Result.success()
            LibraryTranscriber.Outcome.LATER -> {
                Monitoring.event("output_retry", mapOf("output" to key, "attempt" to runAttemptCount + 1))
                if (runAttemptCount + 1 >= MAX_ATTEMPTS) {
                    outputs.giveUp(id, key)
                    Result.success()
                } else {
                    Result.retry()
                }
            }
        }
    }

    private fun foregroundInfo(id: Long, key: String): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, tr("آماده کردن متن", "Preparing text"), NotificationManager.IMPORTANCE_LOW))
        val label = OutputRequest.fromKey(key)?.label ?: key
        val notification = Notification.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.sol_text)
            .setContentTitle(label)
            .setContentText(tr("در حال نوشتن", "Being written"))
            .setProgress(100, 0, true)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        val notificationId = NOTIFICATION_BASE + Math.floorMod("$id/$key".hashCode(), 1000)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        private const val KEY_ID = "recording_id"
        private const val KEY_OUTPUT = "output"
        /** The channel [TextWorker] uses: one switch in the phone's settings for both. */
        private const val CHANNEL_ID = "text"
        /** Next to [TextWorker]'s 7000–7999. */
        private const val NOTIFICATION_BASE = 8_000
        /** Several hours of tries with growing waits; then the row shows the error and «دوباره». */
        private const val MAX_ATTEMPTS = 10

        /**
         * Queues output [key] of recording [id]. [afterRunning] (a new ask): runs after a run of the same output still
         * going, so it is not dropped; otherwise (after a restart) a second call while one waits or runs does nothing.
         * [now]: one waiting for its next try starts at once instead.
         */
        fun enqueue(context: Context, id: Long, key: String, afterRunning: Boolean = false, now: Boolean = false) {
            val request = OneTimeWorkRequest.Builder(OutputWorker::class.java)
                .setInputData(Data.Builder().putLong(KEY_ID, id).putString(KEY_OUTPUT, key).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            val policy = when {
                now -> ExistingWorkPolicy.REPLACE
                afterRunning -> ExistingWorkPolicy.APPEND_OR_REPLACE
                else -> ExistingWorkPolicy.KEEP
            }
            WorkManager.getInstance(context).enqueueUniqueWork("output-$id-$key", policy, request)
        }
    }
}
