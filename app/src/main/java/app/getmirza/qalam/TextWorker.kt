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
 * One recording's text, run by Android's job scheduler (WorkManager). The scheduler starts it only when there
 * is internet, keeps it after the app closes or the phone restarts, and tries again later with growing waits.
 * The steps themselves are in [LibraryTranscriber.work]. A text the phone writes itself (no internet, or no account)
 * needs no internet to start, only a battery that is not low.
 *
 * While it runs, a quiet notification shows it («آماده کردن متن · ۴۵٪»), so Android lets a long upload finish.
 */
class TextWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, -1)
        if (id < 0) return Result.success()
        // Android may refuse a notification for work that started while the app was in the background;
        // the work then runs anyway, only with less time.
        runCatching { setForegroundAsync(foregroundInfo(id, null)).get() }
        val outcome = LibraryTranscriber.get(applicationContext).work(id, { isStopped }) { percent ->
            runCatching { setForegroundAsync(foregroundInfo(id, percent)) }
        }
        // Android took this turn away (battery, time): it starts the job again itself, and this is not a failed try.
        if (isStopped) return Result.retry()
        return when (outcome) {
            LibraryTranscriber.Outcome.DONE, LibraryTranscriber.Outcome.STOPPED -> Result.success()
            LibraryTranscriber.Outcome.LATER -> {
                val texts = LibraryTranscriber.get(applicationContext)
                val attempt = runAttemptCount + 1
                Monitoring.event("text_retry", mapOf("attempt" to attempt))
                // Several failed tries in a row is no longer a passing bad connection: reported, with why.
                if (attempt == REPORT_AFTER_ATTEMPTS) {
                    Report.problem("text_send_delayed", texts.lastFailure(id) ?: "unknown", null, mapOf("operation_id" to id.toString(), "attempts" to attempt.toString()))
                }
                if (attempt >= MAX_ATTEMPTS) {
                    texts.giveUp(id)
                    Result.success()
                } else {
                    Result.retry()
                }
            }
        }
    }

    private fun foregroundInfo(id: Long, percent: Int?): ForegroundInfo {
        val notification = notification(applicationContext, percent, onPhone = LibraryTranscriber.get(applicationContext).phonePercent(id) != null)
        val notificationId = NOTIFICATION_BASE + (id % 1000).toInt()
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    companion object {
        private const val KEY_ID = "recording_id"
        private const val CHANNEL_ID = "text"
        private const val NOTIFICATION_BASE = 7_000
        /** About a day of tries with growing waits; after that the file shows the error and a retry button. */
        /** About six hours of tries in all, then «دوباره امتحان کنید». */
        private const val MAX_ATTEMPTS = 20
        /** The third failed try in a row (about twelve minutes with the growing wait) is reported as a problem. */
        private const val REPORT_AFTER_ATTEMPTS = 3

        /** Queues the text of recording [id]; a second call while it waits or runs does nothing. */
        fun enqueue(context: Context, id: Long, onPhone: Boolean = false, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP, delaySec: Long = 0) {
            val constraints = if (onPhone) Constraints.Builder().setRequiredNetworkType(NetworkType.NOT_REQUIRED).setRequiresBatteryNotLow(true)
                else Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED)
            val request = OneTimeWorkRequest.Builder(TextWorker::class.java)
                .setInputData(Data.Builder().putLong(KEY_ID, id).build())
                .setConstraints(constraints.build())
                .setInitialDelay(delaySec, TimeUnit.SECONDS)
                // Waits grow by two minutes a try (2, 4, 6… up to about 40), never hours: once the connection is back,
                // the text comes soon (1 Nov: doubling waits held a shared file back for nine hours).
                .setBackoffCriteria(BackoffPolicy.LINEAR, 2, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("text-$id", policy, request)
        }

        private fun notification(context: Context, percent: Int?, onPhone: Boolean): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, tr("آماده کردن متن", "Preparing text"), NotificationManager.IMPORTANCE_LOW))
            return Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.sol_text)
                .setContentTitle(tr("آماده کردن متن", "Preparing text"))
                .setContentText(if (percent != null && onPhone) tr("نوشتن روی گوشی · ${Dates.persianDigits(percent.toString())}٪", "Writing on the phone · ${Dates.persianDigits(percent.toString())}%") else if (percent != null) tr("ارسال ضبط · ${Dates.persianDigits(percent.toString())}٪", "Uploading recording · ${Dates.persianDigits(percent.toString())}%") else tr("متن ضبط در راه است", "The recording's text is on its way"))
                .setProgress(100, percent ?: 0, percent == null)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        }
    }
}
