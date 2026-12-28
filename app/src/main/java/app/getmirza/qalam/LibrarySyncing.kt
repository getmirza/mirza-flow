package app.getmirza.qalam

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** The account's library over HTTP (`/library/...`), for [LibrarySync]. */
class MirzaSyncApi(private val api: MirzaApi) : SyncApi {
    override fun put(clientRef: String, payload: Payload, traceId: String): Remote =
        Remote.fromJson(JSONObject(api.libraryCall("PUT", "/sources/by-ref/$clientRef", payload.toJson().toString(), traceId)))

    override fun delete(serverId: String, traceId: String) {
        api.libraryCall("DELETE", "/sources/$serverId", null, traceId)
    }

    override fun changes(cursor: String?, limit: Int, traceId: String): ChangesPage {
        val since = cursor?.let { "&since=" + java.net.URLEncoder.encode(it, "UTF-8") }.orEmpty()
        return ChangesPage.fromJson(JSONObject(api.libraryCall("GET", "/sources/changes?limit=$limit$since", null, traceId)))
    }
}

/** What is on this phone, as [LibrarySync] sees it: recordings, and the links, documents and scans the user added. */
class AppLocalLibrary(context: Context, private val api: MirzaApi) : LocalLibrary {
    private val app = context.applicationContext
    private val prefs = Prefs(app)
    private val recordings = RecordingLibrary(app)
    private val texts = LibraryTranscriber.get(app)
    private val durations = app.getSharedPreferences("file_durations", Context.MODE_PRIVATE)

    override val signedIn get() = api.auth.isSignedIn
    override val enabled get() = prefs.librarySync

    override fun snapshot(): List<LocalItem> {
        val processOnly = LibrarySyncing.processOnlyKeys(app)
        val recordingNow = RecorderHub.state.takeIf { it.phase != RecorderHub.Phase.IDLE }?.item?.id
        val files = recordings.list().filter { it.id != recordingNow }.map { item ->
            val job = texts.job(item)
            val key = "media:${item.id}"
            LocalItem(
                key = key, kind = "recording",
                title = FileMeta.baseName(item.name),
                // The moment recording began (from the automatic name), not the last edit: stable on every phone.
                createdMs = FileMeta.madeSec(item.name, item.createdSec) * 1000,
                durationMs = durationOf(item),
                text = FileStates.recordingForAccount(job.done, texts.isRunning(item), job.error, onPhone = job.onPhone),
                uploading = texts.uploadPercent(item) != null,
                processOnly = key in processOnly,
            )
        }
        val added = Sources.get(app).all().map { item -> SyncRules.local(item, processOnly = "source:${item.id}" in processOnly) }
        return files + added
    }

    override fun released(key: String) {
        AppLibraryHost.localId(key)?.let { Sources.get(app).keepOffAccount(it) }
    }

    /** Reading a length opens the file, so it is remembered per file and size (the same memory the lists use). */
    private fun durationOf(item: LibraryItem): Long? {
        val key = "${item.id}:${item.sizeBytes}"
        val known = durations.getLong(key, -1)
        if (known >= 0) return known
        val ms = recordings.durationMs(item)
        durations.edit().putLong(key, ms).apply()
        return ms
    }
}

/**
 * Runs the library sync through Android's job scheduler (like [TextWorker]): only with internet, kept after the app
 * closes or the phone restarts, tried again later with growing waits. The queue is the rows of [LibraryDb], so nothing
 * is lost whichever way a run ends.
 */
object LibrarySyncing {
    private const val UNIQUE = "library-sync"
    private const val PERIODIC = "library-sync-periodic"
    /** A change asks for a run a few seconds later, so a burst of changes (a long list opening) is one run. */
    private const val SETTLE_SECONDS = 5L
    private const val PERIOD_HOURS = 6L
    private const val MAX_ATTEMPTS = 30

    fun create(context: Context, api: MirzaApi = MirzaApi(Prefs(context))): LibrarySync {
        val app = context.applicationContext
        return LibrarySync(
            store = SqliteSyncStore(LibraryDb.get(app)),
            api = MirzaSyncApi(api),
            local = AppLocalLibrary(app, api),
            log = SyncLog { name, trace, data ->
                AppLog.d("sync", "$name trace=$trace $data")
                Monitoring.event(name, data + ("trace_id" to trace))
            },
        )
    }

    /** Something changed (a new file, a name, a text, a removal) or the app opened: sync soon. Safe to call often. */
    fun kick(context: Context) {
        val app = context.applicationContext
        if (!Prefs(app).librarySync) return
        runCatching {
            val request = OneTimeWorkRequest.Builder(LibrarySyncWorker::class.java)
                .setInitialDelay(SETTLE_SECONDS, TimeUnit.SECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 2, TimeUnit.MINUTES)
                .build()
            // KEEP: a run that is waiting or running will see this change too (it reads the phone when it starts, and
            // goes round again when it sent something).
            WorkManager.getInstance(app).enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.KEEP, request)
        }
    }

    /** Other devices' changes come in at least every few hours even when this phone changes nothing. */
    fun schedulePeriodic(context: Context) {
        val app = context.applicationContext
        runCatching {
            val request = PeriodicWorkRequest.Builder(LibrarySyncWorker::class.java, PERIOD_HOURS, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(app).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }

    internal fun maxAttempts() = MAX_ATTEMPTS

    // ---- The screens that show the library ----

    private val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()

    /** [listener] runs, on any thread, when a run brought the library up to date or more texts became searchable. */
    fun addListener(listener: () -> Unit) { listeners += listener }
    fun removeListener(listener: () -> Unit) { listeners -= listener }
    internal fun changed() = listeners.forEach { it() }

    // ---- «فقط پردازش»: the text is wanted, the entry is not listed (nothing is deleted either way) ----

    private fun flags(context: Context) = context.getSharedPreferences("library_process_only", Context.MODE_PRIVATE)

    fun processOnlyKeys(context: Context): Set<String> = flags(context).getStringSet("keys", emptySet()).orEmpty()

    fun isProcessOnly(context: Context, key: String) = key in processOnlyKeys(context)

    fun setProcessOnly(context: Context, key: String, on: Boolean) {
        val now = processOnlyKeys(context).toMutableSet()
        if (!(if (on) now.add(key) else now.remove(key))) return
        flags(context).edit().putStringSet("keys", now).apply()
        kick(context)
    }
}

/** One run of [LibrarySync]; see [LibrarySyncing]. */
class LibrarySyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        // A run may start between a sign-in and its follow-up: never with the old account's record.
        runCatching { AccountData.claim(applicationContext) }
        val outcome = runCatching { LibrarySyncing.create(applicationContext).run() }.getOrElse {
            Report.problem("library_sync_crashed", it.message ?: it::class.java.simpleName, it)
            return Result.success()
        }
        return when (outcome) {
            LibrarySync.Outcome.DONE -> {
                LibrarySyncing.changed()
                TextIndexWorker.kick(applicationContext)
                Result.success()
            }
            // Off or signed out: nothing to retry; signing in or switching on runs it again.
            LibrarySync.Outcome.OFF, LibrarySync.Outcome.SIGNED_OUT -> Result.success()
            LibrarySync.Outcome.LATER -> {
                val attempt = runAttemptCount + 1
                if (attempt == REPORT_AFTER_ATTEMPTS) Report.problem("library_sync_delayed", "attempts=$attempt", null, mapOf("attempts" to attempt.toString()))
                // The next change or the periodic run starts it afresh.
                if (attempt >= LibrarySyncing.maxAttempts()) Result.success() else Result.retry()
            }
        }
    }

    private companion object {
        /** The fifth failed try in a row (about twenty minutes) is no longer a passing bad connection. */
        const val REPORT_AFTER_ATTEMPTS = 5
    }
}
