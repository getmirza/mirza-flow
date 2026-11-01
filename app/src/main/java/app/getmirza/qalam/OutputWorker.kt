package app.getmirza.qalam

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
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
 */
class OutputWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val id = inputData.getLong(KEY_ID, -1)
        val key = inputData.getString(KEY_OUTPUT)
        if (id < 0 || key.isNullOrEmpty()) return Result.success()
        val outputs = FileOutputs.get(applicationContext)
        return when (outputs.work(id, key)) {
            LibraryTranscriber.Outcome.DONE, LibraryTranscriber.Outcome.STOPPED -> Result.success()
            LibraryTranscriber.Outcome.LATER ->
                if (runAttemptCount + 1 >= MAX_ATTEMPTS) {
                    outputs.giveUp(id, key)
                    Result.success()
                } else {
                    Result.retry()
                }
        }
    }

    companion object {
        private const val KEY_ID = "recording_id"
        private const val KEY_OUTPUT = "output"
        /** Several hours of tries with growing waits; then the row shows the error and «دوباره». */
        private const val MAX_ATTEMPTS = 10

        /** Queues output [key] of recording [id]; a second call while it waits or runs does nothing. */
        fun enqueue(context: Context, id: Long, key: String) {
            val request = OneTimeWorkRequest.Builder(OutputWorker::class.java)
                .setInputData(Data.Builder().putLong(KEY_ID, id).putString(KEY_OUTPUT, key).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("output-$id-$key", ExistingWorkPolicy.KEEP, request)
        }
    }
}
