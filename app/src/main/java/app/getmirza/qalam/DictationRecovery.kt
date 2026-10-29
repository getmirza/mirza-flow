package app.getmirza.qalam

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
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

    /** Blocking; call off the main thread. */
    fun run(context: Context, api: MirzaApi, now: Long = System.currentTimeMillis()) {
        val spool = spoolStore(context)
        val saved = recoveredStore(context)
        var recovered = 0
        for (file in spool.orphans(now)) {
            if (now - file.lastModified() > DictationSpoolStore.MAX_AGE_MS || file.length() < DictationSpoolStore.MIN_USEFUL_BYTES) {
                file.delete()
                continue
            }
            val id = file.nameWithoutExtension
            try {
                val text = cleanTranscript(api.transcribeBatch(file.readBytes())).trim()
                if (text.isNotEmpty()) {
                    saved.add(id, text)
                    recovered++
                }
                file.delete()
            } catch (e: Exception) {
                Report.problem("dictation_recovery_failed", e.message ?: e::class.java.simpleName, e, mapOf("operation_id" to id))
                if (e is ApiException && e.code == 401) return // signed out: keep the audio until the user signs in
            }
        }
        if (recovered > 0) notify(context, recovered)
    }

    private fun notify(context: Context, count: Int) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "بازیابی دیکته", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, RecoveredActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_kb_mic)
            .setContentTitle("دیکتهٔ ناتمام بازیابی شد")
            .setContentText("متن $count دیکته که به نوشته نرسیده بود آماده است؛ برای دیدن و کپی بزنید.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(7301, notification) }
    }
}
