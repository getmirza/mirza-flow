package app.getmirza.qalam

import android.content.Context
import java.util.concurrent.locks.ReentrantLock

/**
 * Brings back from the account the texts of recordings that are on the phone but whose text the app no longer has
 * (after a reinstall, or a text file Android closed to the app). Reading past texts costs nothing: nothing is made
 * again. Matching is [TextMatch]; a recording with no certain match keeps its «گرفتن متن» button.
 *
 * Runs in the background, at most once every [MIN_GAP_MS] by itself; [run] with `force` (the page's «برگرداندن متن»)
 * runs at once.
 */
object TextRecovery {
    private const val MIN_GAP_MS = 10 * 60_000L
    /** How many of the account's past texts are looked through. */
    private const val SERVER_TEXTS = 300

    private val lock = ReentrantLock()
    @Volatile private var lastRun = 0L

    data class Outcome(val missing: Int, val recovered: Int)

    /**
     * [done] gets null when nothing was looked up (too soon, or the account could not be reached): the caller must
     * not conclude the account lacks a text from that. A `force` run waits for one already running, then runs.
     */
    fun runInBackground(context: Context, force: Boolean = false, done: (Outcome?) -> Unit = {}) {
        val app = context.applicationContext
        if (!force && System.currentTimeMillis() - lastRun < MIN_GAP_MS) return done(null)
        Thread({
            if (force) lock.lock() else if (!lock.tryLock()) return@Thread done(null)
            val outcome = try {
                runCatching { run(app) }
                    .onFailure(::reportFailure)
                    .getOrNull()
            } finally {
                lastRun = System.currentTimeMillis()
                lock.unlock()
            }
            done(outcome)
        }, "mirza-text-recovery").start()
    }

    /** GlitchTip holds faults (MIRZA-QALAM-1B): the account not reached over the phone's network, or a sign-in that
     * ended, is an event, and a later run looks again. */
    internal fun reportFailure(e: Throwable) {
        val signedOut = e is ApiException && e.code == 401
        if (signedOut || DictationRecovery.isNetwork(e)) {
            Monitoring.event("text_recovery_deferred", mapOf("reason" to if (signedOut) "http_401" else e.javaClass.simpleName))
        } else {
            Report.problem("text_recovery_failed", e.message ?: e::class.java.simpleName, e)
        }
    }

    /** Null when signed out: nothing could be looked up, which is not the same as «not in the account». */
    private fun run(app: Context): Outcome? {
        val api = MirzaApi(Prefs(app))
        if (!api.auth.isSignedIn) return null
        val library = RecordingLibrary(app)
        val texts = RecordingTexts.get(app)
        val transcriber = LibraryTranscriber.get(app)
        val state = library.list().filter { !transcriber.isRunning(it) }.associateWith { texts.read(it) }
        val missing = state.filterValues { it == RecordingTexts.Result.None || it == RecordingTexts.Result.Lost }.keys.toList()
        if (missing.isEmpty()) return Outcome(0, 0)
        val server = api.fetchHistory(scope = "transcribe", limit = SERVER_TEXTS)
            .filter { it.type == "transcribe" }
            .map { TextMatch.ServerText(it.uid, it.audioUrl, it.durationSeconds, it.createdAt, it.text) }
        val db = LibraryDb.get(app)
        val taken = db.serverTasks().toMutableSet()
        var recovered = 0
        for (item in missing) {
            val recording = TextMatch.Recording(item.name, library.durationMs(item), item.createdSec)
            val lost = state[item] == RecordingTexts.Result.Lost
            // Matching by length alone only for a text known to have existed: a recording never transcribed must not
            // take the text of another recording that happens to be as long.
            val match = TextMatch.find(recording, server, taken, byLength = lost) ?: continue
            if (!transcriber.adopt(item, match.text, replaceLost = lost)) continue
            taken += match.uid
            val row = db.ensure(item)
            db.setServerTask(row.uid, match.uid)
            db.event(row.uid, "text_recovered", "server")
            recovered++
        }
        Monitoring.event("text_recovery", mapOf("missing" to missing.size, "recovered" to recovered, "server_texts" to server.size))
        return Outcome(missing.size, recovered)
    }
}
