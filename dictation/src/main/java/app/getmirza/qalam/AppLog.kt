package app.getmirza.qalam

import android.content.Context
import android.util.Log
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** A size-capped text log on disk: when it passes [maxBytes] the old content moves to `<name>.1`. */
class LogFile(private val file: File, private val maxBytes: Long = 512 * 1024) {
    @Synchronized
    fun append(line: String) {
        file.parentFile?.mkdirs()
        if (file.length() > maxBytes) {
            val old = File(file.path + ".1")
            old.delete()
            file.renameTo(old)
        }
        file.appendText(line + "\n")
    }

    @Synchronized
    internal fun removeLegacyVoiceScores() {
        for (target in listOf(File(file.path + ".1"), file).filter { it.isFile }) {
            val lines = target.readLines()
            val cleaned = lines.filterNot { " D/own-voice: phrase of " in it }
            if (cleaned.size == lines.size) continue
            val replacement = File.createTempFile("log-redaction-", ".tmp", target.parentFile)
            try {
                replacement.bufferedWriter().use { writer ->
                    cleaned.forEach { line ->
                        writer.write(line)
                        writer.newLine()
                    }
                }
                Files.move(replacement.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } finally {
                replacement.delete()
            }
        }
    }

    /** Both files, oldest first, as one text. */
    @Synchronized
    fun readAll(): String =
        listOf(File(file.path + ".1"), file).filter { it.isFile }.joinToString("") { it.readText() }

    @Synchronized
    fun clear() {
        File(file.path + ".1").delete()
        file.delete()
    }
}

/**
 * Diagnostic log for finding out why something did not work on a phone. It records what the app did
 * (engine chosen, download steps, timings, errors with their stack), never dictated text, audio or
 * sign-in secrets: every line goes through [CrashScrub]. It is written to a file only while the user
 * has turned it on in Settings (always on in debug builds); the file can be shared from Settings or
 * pulled with `adb pull /sdcard/Android/data/app.getmirza.qalam/files/logs/mirza-qalam.log`.
 *
 * Each line also becomes a breadcrumb on crash and problem reports, so those reports show what led up to them.
 */
object AppLog {
    @Volatile var fileEnabled = false
    @Volatile var breadcrumb: ((String) -> Unit)? = null
    @Volatile private var log: LogFile? = null
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-applog").apply { isDaemon = true } }
    private val stamp = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }

    @Volatile private var path: File? = null

    fun init(context: Context, enabled: Boolean) {
        val dir = context.getExternalFilesDir("logs") ?: File(context.filesDir, "logs")
        val file = File(dir, FILE_NAME)
        val candidate = LogFile(file)
        val clean = runCatching { candidate.removeLegacyVoiceScores() }.isSuccess
        path = file.takeIf { clean }
        log = candidate.takeIf { clean }
        fileEnabled = enabled
        isDebuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
    }

    /** The log file for sharing, or null when there is nothing in it yet. */
    fun file(): File? = path?.takeIf { it.isFile && it.length() > 0 }

    fun d(tag: String, message: String) = write('D', tag, message, null)
    fun w(tag: String, message: String, error: Throwable? = null) = write('W', tag, message, error)
    fun e(tag: String, message: String, error: Throwable? = null) = write('E', tag, message, error)

    fun readAll(): String = log?.readAll().orEmpty()
    fun clear() { log?.clear() }

    private fun write(level: Char, tag: String, message: String, error: Throwable?) {
        val line = format(stamp.get()!!.format(Date()), level, tag, message, error)
        runCatching { breadcrumb?.invoke("$tag: ${line.substringAfter(": ").lineSequence().first()}".take(300)) }
        if (!fileEnabled) return
        runCatching { if (isDebuggable) Log.println(priority(level), "Mirza/$tag", line) }
        val target = log ?: return
        runCatching { io.execute { runCatching { target.append(line) } } }
    }

    @Volatile var isDebuggable = false

    private fun priority(level: Char) = when (level) { 'E' -> Log.ERROR; 'W' -> Log.WARN; else -> Log.DEBUG }

    /** One log line (plus a short stack for errors), with secrets and personal data removed. */
    fun format(time: String, level: Char, tag: String, message: String, error: Throwable?): String {
        val head = "$time $level/$tag: ${CrashScrub.scrub(message).orEmpty()}"
        if (error == null) return head
        val stack = error.stackTrace.take(MAX_STACK).joinToString("\n") { "    at $it" }
        val cause = error.cause?.let { "\n  caused by ${it::class.java.name}: ${CrashScrub.scrub(it.message)}" }.orEmpty()
        return "$head\n  ${error::class.java.name}: ${CrashScrub.scrub(error.message)}$cause\n$stack"
    }

    const val FILE_NAME = "mirza-qalam.log"
    private const val MAX_STACK = 12
}
