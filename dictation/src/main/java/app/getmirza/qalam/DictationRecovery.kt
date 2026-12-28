package app.getmirza.qalam

import app.getmirza.dictation.R
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException
import okhttp3.internal.http2.ConnectionShutdownException
import okhttp3.internal.http2.StreamResetException
import java.io.File

/** Texts recovered from dictations that never reached the text field. Plain files, newest first. */
class RecoveredDictations(private val dir: File) {
    fun add(id: String, text: String) {
        dir.mkdirs()
        File(dir, "$id.txt").writeText(text)
    }

    fun list(): List<Pair<String, String>> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.nameWithoutExtension to it.readText() }
            .orEmpty()

    fun remove(id: String) {
        File(dir, "$id.txt").delete()
    }
}

/**
 * On app start, turns audio left behind by an interrupted dictation into text. A file is removed
 * only after its text is saved, so a failed attempt is simply retried next start.
 */
object DictationRecovery {
    private const val CHANNEL = "dictation-recovery"

    fun recoveredStore(context: Context) = RecoveredDictations(File(context.filesDir, "recovered-dictations"))

    fun spoolStore(context: Context) = DictationSpoolStore(File(context.filesDir, "dictation-spool"))

    /** What a run did: texts saved, and audio files that could not be sent this time (try again later). */
    data class Outcome(
        val recovered: Int,
        val left: Int,
        val signedOut: Boolean,
        /** Operation id and exception class of the last failure that was not a refusal (no credit, signed out). */
        val lastFailure: Pair<String, String>? = null,
    )

    /**
     * Blocking; call off the main thread. Each recovered text is also cleaned (بازنویسی) when the user has that on,
     * the same as a dictation that went through; if the cleaning fails, the plain text is kept.
     */
    fun run(context: Context, api: MirzaApi, prefs: Prefs? = null, now: Long = System.currentTimeMillis()): Outcome {
        running = true
        try {
            return synchronized(this) { sendKept(context, api, prefs, now) }
                .also { failedAtMs = if (it.left > 0) System.currentTimeMillis() else 0L }
        } finally {
            running = false
        }
    }

    /** Kept audio is being sent now: a new request waits for it instead of taking its place. */
    @Volatile var running = false
        private set

    /** When the last run ended with audio it could not send; 0 when it sent everything. */
    @Volatile private var failedAtMs = 0L

    /** On a line that does not carry it, the kept audio must not go again at every opening of the keyboard. */
    fun mayNudge(now: Long): Boolean = !running && now - failedAtMs >= AFTER_FAILURE_MS
    private const val AFTER_FAILURE_MS = 10 * 60_000L

    private fun sendKept(context: Context, api: MirzaApi, prefs: Prefs?, now: Long): Outcome {
        val spool = spoolStore(context)
        val saved = recoveredStore(context)
        var recovered = 0
        var left = 0
        var lastFailure: Pair<String, String>? = null
        for (file in spool.orphans(now)) {
            if (now - file.lastModified() > DictationSpoolStore.MAX_AGE_MS || file.length() < DictationSpoolStore.MIN_USEFUL_BYTES) {
                if (isLost(now - file.lastModified(), file.length())) reportLost(file.nameWithoutExtension, file.length())
                file.delete()
                continue
            }
            val id = file.nameWithoutExtension
            try {
                // The kept audio is named by its dictation's id: the same attempt, charged once in total.
                val raw = cleanTranscript(api.transcribeWhole(file.readBytes(), attemptId = id)).trim()
                if (raw.isNotEmpty()) {
                    val text = if (prefs?.cleanupEnabled == true) {
                        runCatching { cleanTranscript(api.cleanup(raw, null, prefs.cleanupMode).first).trim() }.getOrNull()?.ifEmpty { null } ?: raw
                    } else raw
                    saved.add(id, text)
                    recovered++
                }
                file.delete()
                Monitoring.event("dictation_recovered", mapOf("operation_id" to id, "chars" to raw.length))
            } catch (e: Exception) {
                left++
                reportFailure(id, e)
                if (!isRefusal(e)) lastFailure = id to e.javaClass.simpleName
                // Signed out: keep the audio until the user signs in.
                if (e is ApiException && e.code == 401) return Outcome(recovered, left, signedOut = true, lastFailure = lastFailure).also { if (recovered > 0) notify(context, recovered) }
            }
        }
        if (recovered > 0) notify(context, recovered)
        return Outcome(recovered, left, signedOut = false, lastFailure = lastFailure)
    }

    /** No credit or signed out: the server answering as it should; the audio waits. */
    private fun isRefusal(e: Throwable) = e is ApiException && (e.code == 401 || e.code == 402)

    /** The phone's network, not a fault: the audio stays and a later try sends it. Other I/O errors (disk full, a
     * refused certificate or sign-in proof) are not the network. */
    fun isNetwork(e: Throwable): Boolean {
        val chain = generateSequence(e) { it.cause }.take(8).toList()
        if (chain.any { it is CertificateException || it is SSLPeerUnverifiedException }) return false
        return chain.any {
            it is UnknownHostException || it is SocketException || it is InterruptedIOException || it is EOFException ||
                it is SSLException || it is StreamResetException || it is ConnectionShutdownException
        }
    }

    /** GlitchTip is for faults (MIRZA-QALAM-B): a try refused or lost to the network is an event; [reportGaveUp] reports the end. */
    internal fun reportFailure(id: String, e: Exception) {
        if (isRefusal(e) || isNetwork(e)) {
            val reason = if (e is ApiException) "http_${e.code}" else e.javaClass.simpleName
            Monitoring.event("dictation_recovery_deferred", mapOf("operation_id" to id, "reason" to reason))
        } else {
            Report.problem("dictation_recovery_failed", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to id))
        }
    }

    /** Old enough to be dropped, and long enough to have held speech. */
    internal fun isLost(ageMs: Long, bytes: Long) = ageMs > DictationSpoolStore.MAX_AGE_MS && bytes >= DictationSpoolStore.MIN_USEFUL_BYTES

    /** A kept recording dropped for its age never became text. Whatever kept it waiting, this is its one report: a
     * worker that is started again before its last try never reaches [reportGaveUp]. */
    internal fun reportLost(id: String, bytes: Long) = Report.problem(
        "dictation_recording_lost",
        "kept audio of ${bytes / DictationController.BYTES_PER_SECOND} s dropped after ${DictationSpoolStore.MAX_AGE_MS / 86_400_000L} days without text",
        null,
        mapOf("operation_id" to id),
    )

    /** The worker stopped retrying. Silent when only refusals are left. */
    internal fun reportGaveUp(outcome: Outcome) {
        val (id, why) = outcome.lastFailure ?: return
        Report.problem("dictation_recovery_gave_up", "${outcome.left} recordings still without text; last: $why", null, mapOf("operation_id" to id))
    }

    private fun notify(context: Context, count: Int) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, tr("بازیابی دیکته", "Dictation recovery"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, RecoveredActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.sol_mic)
            .setContentTitle(tr("دیکته‌ی ناتمام بازیابی شد", "Unfinished dictation recovered"))
            .setContentText(tr("متن $count دیکته که به نوشته نرسیده بود آماده است؛ برای دیدن و کپی بزنید.", "The text of $count dictations that hadn't been written is ready; tap to see and copy it."))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(7301, notification) }
    }
}

/**
 * Sends the audio of dictations that did not become text once there is internet again, so the text is not lost
 * when the link dropped in the moment (2026-11-01: mobile data with a VPN). Started by the keyboard and the
 * bubble right after such a dictation, and at app start. It retries with a growing wait, up to [MAX_ATTEMPTS].
 */
class DictationRecoveryWorker(context: Context, params: androidx.work.WorkerParameters) : androidx.work.Worker(context, params) {
    override fun doWork(): Result {
        val prefs = Prefs(applicationContext)
        if (prefs.accessToken.isBlank() && prefs.refreshToken.isBlank()) return Result.success() // after sign-in, app start tries again
        val outcome = DictationRecovery.run(applicationContext, MirzaApi(prefs), prefs)
        if (outcome.left == 0 || outcome.signedOut) return Result.success()
        if (runAttemptCount + 1 < MAX_ATTEMPTS) return Result.retry()
        DictationRecovery.reportGaveUp(outcome)
        return Result.success()
    }

    companion object {
        private const val NAME = "dictation-recovery"
        /** The wait between tries doubles up to five hours, so this covers the week the audio is kept. */
        private const val MAX_ATTEMPTS = 40
        private const val NUDGE_EVERY_MS = 60_000L
        @Volatile private var nudgedAtMs = 0L

        /** The keyboard opened: audio that waits on the phone is tried again at once. Reads the disk. */
        fun nudge(context: Context, now: Long = System.currentTimeMillis()) {
            if (!DictationRecovery.mayNudge(now) || now - nudgedAtMs < NUDGE_EVERY_MS) return
            if (DictationRecovery.spoolStore(context).orphans(now).isEmpty()) return
            nudgedAtMs = now
            enqueue(context, delayMs = 0)
        }

        /**
         * [delayMs]: a fresh dictation's file counts as left behind only after [DictationSpoolStore.MIN_ORPHAN_AGE_MS],
         * so the first look waits a little longer than that.
         */
        fun enqueue(context: Context, delayMs: Long = DictationSpoolStore.MIN_ORPHAN_AGE_MS + 15_000) {
            val request = androidx.work.OneTimeWorkRequest.Builder(DictationRecoveryWorker::class.java)
                .setInitialDelay(delayMs, java.util.concurrent.TimeUnit.MILLISECONDS)
                .setConstraints(androidx.work.Constraints.Builder().setRequiredNetworkType(androidx.work.NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            // Queued after one that is sending, so two never send the same file at once. One that only waits for its next
            // try (up to hours) is replaced: the new one sends everything kept, and new audio does not wait behind it.
            val policy = if (DictationRecovery.running) androidx.work.ExistingWorkPolicy.APPEND_OR_REPLACE else androidx.work.ExistingWorkPolicy.REPLACE
            androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, request)
        }
    }
}
