package app.getmirza.keyboard.full

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import app.getmirza.qalam.Report
import kotlin.concurrent.thread

/**
 * The keyboard's own closings that no error report can catch: a crash inside a native library, or Android closing a
 * frozen keyboard. Android remembers them; the next start reports each once (29 Dec 2026: a native crash was seen on
 * the emulator and nobody could say whether phones have it). No typed text: only the kind and Android's one line.
 */
object MirzaExitReport {
    private const val PREFS = "mirza_exits"
    private const val K_SEEN = "seen_at"
    private const val MAX = 3

    data class Exit(val atMs: Long, val reason: Int, val status: Int)

    fun kind(reason: Int): String? = when (reason) {
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native_crash"
        ApplicationExitInfo.REASON_ANR -> "frozen"
        else -> null // a Java crash reports itself; the rest are the phone's or the person's doing
    }

    /** The closings after [seenAt] worth a report, newest first. */
    fun fresh(exits: List<Exit>, seenAt: Long): List<Exit> =
        exits.filter { it.atMs > seenAt && kind(it.reason) != null }.sortedByDescending { it.atMs }.take(MAX)

    /** Reports carry the running version; a closing from before the update belongs to the one it replaced. */
    fun tags(e: Exit, updatedAt: Long): Map<String, String> =
        mapOf("closed_by" to kind(e.reason).orEmpty(), "before_update" to (e.atMs < updatedAt).toString())

    fun start(context: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        thread(name = "mirza-exits") {
            runCatching {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val exits = context.getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(context.packageName, 0, 16)
                    .map { Exit(it.timestamp, it.reason, it.status) }
                @Suppress("DEPRECATION")
                val updatedAt = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
                for (e in fresh(exits, prefs.getLong(K_SEEN, 0L))) {
                    Report.problem("keyboard_closed", "${kind(e.reason)} status=${e.status}", tags = tags(e, updatedAt))
                }
                exits.maxOfOrNull { it.atMs }?.let { prefs.edit().putLong(K_SEEN, it).apply() }
            }
        }
    }
}
