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
 * The steps themselves are in [LibraryTranscriber.work].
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
        val outcome = LibraryTranscriber.get(applicationContext).work(id) { percent ->
            runCatching { setForegroundAsync(foregroundInfo(id, percent)) }
        }
        return when (outcome) {
            LibraryTranscriber.Outcome.DONE, LibraryTranscriber.Outcome.STOPPED -> Result.success()
            LibraryTranscriber.Outcome.LATER ->
                if (runAttemptCount + 1 >= MAX_ATTEMPTS) {
                    LibraryTranscriber.get(applicationContext).giveUp(id)
                    Result.success()
                } else {
                    Result.retry()
                }
        }
    }

    private fun foregroundInfo(id: Long, percent: Int?): ForegroundInfo {
        val notification = notification(applicationContext, percent)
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
        private const val MAX_ATTEMPTS = 12

        /** Queues the text of recording [id]; a second call while it waits or runs does nothing. */
        fun enqueue(context: Context, id: Long) {
            val request = OneTimeWorkRequest.Builder(TextWorker::class.java)
                .setInputData(Data.Builder().putLong(KEY_ID, id).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("text-$id", ExistingWorkPolicy.KEEP, request)
        }

        private fun notification(context: Context, percent: Int?): Notification {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "آماده کردن متن", NotificationManager.IMPORTANCE_LOW))
            return Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.sol_text)
                .setContentTitle("آماده کردن متن")
                .setContentText(if (percent != null) "ارسال ضبط · ${Dates.persianDigits(percent.toString())}٪" else "متن ضبط در راه است")
                .setProgress(100, percent ?: 0, percent == null)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        }
    }
}
