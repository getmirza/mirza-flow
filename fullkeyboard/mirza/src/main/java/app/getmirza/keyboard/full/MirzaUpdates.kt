package app.getmirza.keyboard.full

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.getmirza.keyboard.BuildConfig
import app.getmirza.keyboard.KeyboardUpdates
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Answer
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Phase
import app.getmirza.keyboard.full.MirzaUpdatePolicy.Route
import app.getmirza.qalam.AppIdentity
import app.getmirza.qalam.Dates
import app.getmirza.qalam.DialogButton
import app.getmirza.qalam.MirzaDialog
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Report
import app.getmirza.qalam.Snack
import app.getmirza.qalam.UpdateFetcher
import app.getmirza.qalam.tr
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The full keyboard's own updates (spec ر۳–ر۷, keyboard/UPDATES.md): looks at its lists on getmirza.ir in the
 * background, downloads a newer version (size and SHA-256 checked, a cut download resumed), and installs it without a
 * tap where Android allows it, only while the keyboard is not on screen; otherwise the top bar's chip asks for one tap.
 * The state lives in its own preferences and cache folder, so it outlives the process. Never on the key-press path:
 * the network and files are on [io] and in [MirzaUpdateWorker]. Created after the first unlock ([MirzaUpdates.start]).
 */
class MirzaUpdater(
    context: Context,
    val config: MirzaUpdateConfig,
    private val running: Int,
    val runningName: String,
    private val http: OkHttpClient,
    private val io: Executor,
    /** Runs on the main thread after [delayMs]. */
    private val main: (delayMs: Long, block: () -> Unit) -> Unit,
    /** Starts the background download ([MirzaUpdateWorker]); any network, or Wi-Fi only. */
    private val scheduleDownload: (anyNetwork: Boolean) -> Unit,
    private val device: () -> MirzaUpdatePolicy.Device,
    private val installer: Installer,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Hands the checked file to Android's installer ([MirzaUpdateInstaller]); false when the session failed. */
    fun interface Installer { fun commit(file: File, versionCode: Int): Boolean }

    enum class Download { DONE, RETRY, BAD, NOTHING }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    @Volatile var keyboardShowing = false
        private set
    /** The commit in flight was the person's tap: Android's «نصب» screen may open for it. */
    @Volatile private var tapped = false

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)
    private fun changed() = main(0) { listeners.forEach { it() } }

    val offer: MirzaUpdateFeed?
        get() {
            val code = prefs.getInt(O_CODE, 0).takeIf { it > 0 } ?: return null
            return MirzaUpdateFeed(
                prefs.getString(O_NAME, "").orEmpty(), code, prefs.getString(O_URL, "").orEmpty(), prefs.getLong(O_SIZE, 0),
                prefs.getString(O_SHA, "").orEmpty(), prefs.getInt(O_MIN_SDK, 0), prefs.getBoolean(O_FORCED, false),
                prefs.getString(O_NOTES, "").orEmpty(), prefs.getString(O_CHANNEL, MirzaUpdateFeed.STABLE).orEmpty(),
            )
        }

    val phase: Phase get() = runCatching { Phase.valueOf(prefs.getString(K_PHASE, Phase.IDLE.name).orEmpty()) }.getOrDefault(Phase.IDLE)
    val percent: Int? get() = if (prefs.contains(K_PERCENT)) prefs.getInt(K_PERCENT, 0) else null
    /** The notes of the version installed silently, for «تازه‌ها». */
    val noticeNotes: String get() = prefs.getString(K_NOTICE_NOTES, "").orEmpty()

    /** First thing after the process starts: did the last install go through? */
    fun onStart() {
        val installing = prefs.getInt(K_INSTALLING, 0)
        if (installing > 0) {
            val at = prefs.getLong(K_INSTALLING_AT, 0)
            if (running >= installing) {
                val route = prefs.getString(K_INSTALLING_ROUTE, ROUTE_PROMPT).orEmpty()
                report(MirzaUpdatePolicy.event(MirzaUpdatePolicy.INSTALLED, null, mapOf("from" to prefs.getInt(K_INSTALLING_FROM, 0), "to" to running, "route" to route)))
                val notes = prefs.getString(K_INSTALLING_NOTES, "").orEmpty()
                clearInstalling(prefs.edit()).apply { if (route == ROUTE_SILENT) putInt(K_NOTICE, running).putString(K_NOTICE_NOTES, notes) }.commit()
            } else if (clock() - at > LOST_MS || clock() < at) {
                report(MirzaUpdatePolicy.failed(offer, "install", "lost"))
                clearInstalling(prefs.edit()).commit()
            }
        }
        offer?.let { if (it.versionCode <= running) clearOffer() }
    }

    /** At keyboard open: a background look when it is due (never before the first unlock: this object exists only then). */
    fun maybeCheck() {
        if (MirzaUpdatePolicy.checkDue(clock(), prefs.getLong(K_LAST_TRY, 0), unlocked = true)) check(manual = false)
    }

    /** Reads the lists ([manual]: «بررسی به‌روزرسانی»); [onAnswer] runs on the main thread. */
    fun check(manual: Boolean, onAnswer: (Answer, MirzaUpdateFeed?) -> Unit = { _, _ -> }) {
        prefs.edit().putLong(K_LAST_TRY, clock()).apply()
        io.execute {
            var reached = false
            val feeds = config.lists.map { (url, channel) ->
                val (answered, feed) = fetchList(url, channel)
                if (answered) reached = true
                feed
            }
            val found = MirzaUpdatePolicy.pick(feeds, running, device().sdk, config.debugOrigin)
            main(0) {
                when {
                    found != null -> adopt(found)
                    // The site answered and offers nothing newer: a version taken back is not installed.
                    reached && offer != null -> { clearOffer(); changed() }
                }
                onAnswer(MirzaUpdatePolicy.answer(reached, found), found)
            }
        }
    }

    private fun fetchList(url: String, channel: String): Pair<Boolean, MirzaUpdateFeed?> = runCatching {
        // The minute in the address keeps a cache from handing back an old list.
        val request = Request.Builder().url("$url${if ('?' in url) '&' else '?'}t=${clock() / 60_000}").build()
        http.newCall(request).execute().use { res ->
            if (!res.isSuccessful) return@runCatching false to null
            true to parse(JSONObject(res.body?.string().orEmpty()), channel)
        }
    }.getOrElse { false to null }

    /** One latest.json (keyboard/UPDATES.md). Forced when the list says so, or the running version is below its floor. */
    internal fun parse(json: JSONObject, channel: String): MirzaUpdateFeed? {
        val code = json.optInt("version_code", 0).takeIf { it > 0 } ?: return null
        return MirzaUpdateFeed(
            versionName = json.optString("latest_version").ifEmpty { code.toString() },
            versionCode = code,
            url = json.optString("update_url"),
            sizeBytes = json.optLong("size_bytes", 0),
            sha256 = json.optString("sha256").trim().lowercase(),
            minSdk = json.optInt("min_sdk", 0),
            forced = json.optBoolean("forced", false) || running < json.optInt("min_version_code", 0),
            notes = json.optString("changelog").trim(),
            channel = channel,
        )
    }

    private fun adopt(feed: MirzaUpdateFeed) {
        val old = offer
        val fresh = old == null || old.versionCode != feed.versionCode || old.sha256 != feed.sha256
        val edit = prefs.edit()
            .putString(O_NAME, feed.versionName).putInt(O_CODE, feed.versionCode).putString(O_URL, feed.url).putLong(O_SIZE, feed.sizeBytes)
            .putString(O_SHA, feed.sha256).putInt(O_MIN_SDK, feed.minSdk).putBoolean(O_FORCED, feed.forced).putString(O_NOTES, feed.notes)
            .putString(O_CHANNEL, feed.channel)
        if (fresh) {
            edit.putString(K_PHASE, Phase.IDLE.name).remove(K_PERCENT).remove(K_AUTO_TRIES).remove(K_USER_ASKED)
            dir().listFiles()?.filter { !it.name.startsWith(fileName(feed.versionCode)) }?.forEach { it.delete() }
        }
        edit.commit()
        if (fresh) report(MirzaUpdatePolicy.event(MirzaUpdatePolicy.FOUND, feed))
        if (config.selfUpdate && phase != Phase.READY) startDownload(userAsked = false)
        changed()
    }

    /** Queues the download: by itself on Wi-Fi only; the person's tap or a forced update on any network. */
    fun startDownload(userAsked: Boolean) {
        val o = offer ?: return
        if (!config.selfUpdate || readyFile() != null) return
        if (userAsked) prefs.edit().putBoolean(K_USER_ASKED, true).apply()
        scheduleDownload(MirzaUpdatePolicy.anyNetwork(userAsked || prefs.getBoolean(K_USER_ASKED, false), o.forced))
    }

    /** The download itself, from [MirzaUpdateWorker] (a background thread). */
    fun downloadNow(isStopped: () -> Boolean = { false }): Download {
        val o = offer ?: return Download.NOTHING
        if (!config.selfUpdate) return Download.NOTHING
        if (readyFile() != null) return Download.DONE
        setPhase(Phase.DOWNLOADING, percent ?: 0)
        val started = clock()
        val resumed = File(dir(), "${fileName(o.versionCode)}.part").length() > 0
        return try {
            var last = -1
            UpdateFetcher(http, dir(), isStopped) { p -> if (p != null && p != last) { last = p; setPhase(Phase.DOWNLOADING, p) } }
                .fetch(o.versionCode.toString(), o.url, o.sha256, o.sizeBytes)
            // Installed the next time the keyboard closes ([onKeyboardShown]), or at the person's tap.
            setPhase(Phase.READY, 100)
            report(MirzaUpdatePolicy.event(MirzaUpdatePolicy.DOWNLOADED, o, mapOf("ms" to (clock() - started), "resumed" to resumed)))
            Download.DONE
        } catch (e: UpdateFetcher.BadFile) {
            setPhase(Phase.FAILED, null)
            report(MirzaUpdatePolicy.failed(o, "download", e.message.orEmpty()))
            Download.BAD
        } catch (e: IOException) {
            Download.RETRY
        }
    }

    /** The worker stopped trying (the connection kept breaking). */
    fun downloadGaveUp() {
        setPhase(Phase.FAILED, null)
        report(MirzaUpdatePolicy.failed(offer, "download", "network"))
    }

    /** The checked file of the offered version, or null. */
    fun readyFile(): File? {
        val o = offer ?: return null
        return File(dir(), fileName(o.versionCode)).takeIf { phase == Phase.READY && it.isFile }
    }

    fun route(): Route = MirzaUpdatePolicy.route(config.store, config.selfUpdate, device().copy(silentRefused = prefs.getBoolean(K_SILENT_REFUSED, false)))

    /** The keyboard came on screen or went away. Hidden: a silent install may go ahead after a short wait. */
    fun onKeyboardShown(showing: Boolean) {
        keyboardShowing = showing
        if (!showing) commitWhenHidden()
    }

    private fun commitWhenHidden() {
        if (phase != Phase.READY) return
        // A field change closes and opens the keyboard at once: wait, then only if it stayed hidden. The APK is copied
        // into the session on [io], never on the keyboard's thread.
        main(HIDDEN_GRACE_MS) { if (!keyboardShowing) io.execute { if (!keyboardShowing) installNow(userTapped = false) } }
    }

    /** [installNow] after the person's tap, on [io]; [onDone] on the main thread. */
    fun installAsync(onDone: (Boolean) -> Unit) {
        io.execute {
            val ok = installNow(userTapped = true)
            main(0) { onDone(ok) }
        }
    }

    /**
     * Hands the downloaded file to Android: by itself only on the silent route while the keyboard is hidden
     * ([MirzaUpdatePolicy.commitNow]); after the person's tap on either route. True when the session was committed.
     */
    fun installNow(userTapped: Boolean): Boolean {
        val o = offer ?: return false
        val file = readyFile() ?: return false
        val route = route()
        if (!MirzaUpdatePolicy.commitNow(route, keyboardShowing, userTapped)) return false
        if (!userTapped && prefs.getInt(K_AUTO_TRIES, 0) >= MAX_AUTO_TRIES) return false
        // A silent install is on its way: closing the keyboard again must not replace its session.
        val since = clock() - prefs.getLong(K_INSTALLING_AT, 0)
        if (!userTapped && prefs.getInt(K_INSTALLING, 0) == o.versionCode && since in 0 until IN_FLIGHT_MS) return false
        tapped = userTapped
        val routeName = if (route == Route.SILENT) ROUTE_SILENT else ROUTE_PROMPT
        if (!userTapped) prefs.edit().putInt(K_AUTO_TRIES, prefs.getInt(K_AUTO_TRIES, 0) + 1).commit()
        prefs.edit().putInt(K_INSTALLING, o.versionCode).putInt(K_INSTALLING_FROM, running).putLong(K_INSTALLING_AT, clock())
            .putString(K_INSTALLING_ROUTE, routeName).putString(K_INSTALLING_NOTES, o.notes).commit()
        if (!installer.commit(file, o.versionCode)) {
            clearInstalling(prefs.edit()).commit()
            report(MirzaUpdatePolicy.failed(o, "install", "session"))
            return false
        }
        report(MirzaUpdatePolicy.event(MirzaUpdatePolicy.INSTALL_STARTED, o, mapOf("route" to routeName, "tapped" to userTapped)))
        return true
    }

    /** Android's installer answered ([MirzaUpdateReceiver]). */
    fun onInstallResult(status: Int, message: String?, confirm: Intent?) {
        val o = offer
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                prefs.edit().putString(K_INSTALLING_ROUTE, ROUTE_PROMPT).apply()
                if (tapped) {
                    confirm?.let { runCatching { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                } else {
                    // The phone wants a tap after all: no screen pops up by itself; the chip waits for the person.
                    prefs.edit().putBoolean(K_SILENT_REFUSED, true).apply()
                    report(MirzaUpdatePolicy.failed(o, "install", "needs_tap"))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // the new version's first start reports it ([onStart])
            else -> {
                clearInstalling(prefs.edit()).commit()
                val reason = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) "cancelled" else "status_$status"
                report(MirzaUpdatePolicy.failed(o, "install", reason))
                if (message != null) Report.problem("full_update_install", "status $status: ${message.take(120)}")
            }
        }
        changed()
    }

    /** What the top bar's chip shows now ([typing]: a key was pressed since the keyboard opened). */
    fun chip(typing: Boolean): MirzaUpdatePolicy.Chip? {
        val o = offer
        return MirzaUpdatePolicy.chip(
            MirzaUpdatePolicy.ChipInput(
                o?.versionCode, o?.forced == true, phase, percent, prefs.getInt(K_NOTICE, 0).takeIf { it > 0 },
                prefs.getInt(K_DISMISSED_CODE, 0), prefs.getLong(K_DISMISSED_UNTIL, 0), clock(), typing,
            ),
        )
    }

    /** «بستن» on the chip: this version's chip stays away for a day (a forced one cannot be closed). */
    fun dismiss() {
        val o = offer ?: return
        if (o.forced) return
        prefs.edit().putInt(K_DISMISSED_CODE, o.versionCode).putLong(K_DISMISSED_UNTIL, MirzaUpdatePolicy.dismissedUntil(clock())).apply()
        changed()
    }

    /** «میرزا به‌روز شد» was shown (or closed): it does not come back. */
    fun noticeDone() {
        if (!prefs.contains(K_NOTICE)) return
        prefs.edit().remove(K_NOTICE).remove(K_NOTICE_NOTES).apply()
        changed()
    }

    private fun setPhase(phase: Phase, percent: Int?) {
        prefs.edit().putString(K_PHASE, phase.name).apply { if (percent != null) putInt(K_PERCENT, percent) else remove(K_PERCENT) }.commit()
        changed()
    }

    private fun clearOffer() {
        val edit = prefs.edit()
        listOf(O_NAME, O_CODE, O_URL, O_SIZE, O_SHA, O_MIN_SDK, O_FORCED, O_NOTES, O_CHANNEL, K_PHASE, K_PERCENT, K_AUTO_TRIES, K_USER_ASKED).forEach { edit.remove(it) }
        edit.commit()
        dir().listFiles()?.forEach { it.delete() }
    }

    private fun clearInstalling(edit: android.content.SharedPreferences.Editor) =
        edit.remove(K_INSTALLING).remove(K_INSTALLING_FROM).remove(K_INSTALLING_AT).remove(K_INSTALLING_ROUTE).remove(K_INSTALLING_NOTES)

    private fun dir() = File(app.cacheDir, DIR).apply { mkdirs() }

    /** [UpdateFetcher]'s name for the file of a version. */
    private fun fileName(code: Int) = "qalam-$code.apk"

    private fun report(event: Pair<String, Map<String, Any?>>) = Monitoring.event(event.first, event.second)

    companion object {
        private const val PREFS = "mirza_full_update"
        private const val DIR = "full-update"
        private const val HIDDEN_GRACE_MS = 10_000L
        /** A commit whose new version never started: given up after this. */
        private const val LOST_MS = 30 * 60 * 1000L
        private const val IN_FLIGHT_MS = 2 * 60 * 1000L
        /** Silent tries per version; then only the person's tap. */
        private const val MAX_AUTO_TRIES = 3
        private const val ROUTE_SILENT = "silent"
        private const val ROUTE_PROMPT = "prompt"
        private const val O_NAME = "offer_name"
        private const val O_CODE = "offer_code"
        private const val O_URL = "offer_url"
        private const val O_SIZE = "offer_size"
        private const val O_SHA = "offer_sha"
        private const val O_MIN_SDK = "offer_min_sdk"
        private const val O_FORCED = "offer_forced"
        private const val O_NOTES = "offer_notes"
        private const val O_CHANNEL = "offer_channel"
        private const val K_PHASE = "phase"
        private const val K_PERCENT = "percent"
        private const val K_LAST_TRY = "last_try"
        private const val K_USER_ASKED = "user_asked"
        private const val K_AUTO_TRIES = "auto_tries"
        private const val K_SILENT_REFUSED = "silent_refused"
        private const val K_DISMISSED_CODE = "dismissed_code"
        private const val K_DISMISSED_UNTIL = "dismissed_until"
        private const val K_NOTICE = "notice_code"
        private const val K_NOTICE_NOTES = "notice_notes"
        private const val K_INSTALLING = "installing_code"
        private const val K_INSTALLING_FROM = "installing_from"
        private const val K_INSTALLING_AT = "installing_at"
        private const val K_INSTALLING_ROUTE = "installing_route"
        private const val K_INSTALLING_NOTES = "installing_notes"

        fun clearForTests(context: Context) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
            File(context.applicationContext.cacheDir, DIR).deleteRecursively()
        }
    }
}

/** The install session: Android 12+ is asked to update without a tap (it decides; see [MirzaUpdatePolicy.silentPossible]). */
object MirzaUpdateInstaller {
    const val EXTRA_CODE = "version_code"

    fun params(packageName: String, size: Long): PackageInstaller.SessionParams =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(size)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }

    fun commit(context: Context, file: File, versionCode: Int): Boolean = runCatching {
        val app = context.applicationContext
        val installer = app.packageManager.packageInstaller
        // An earlier session of ours that waited for a tap is replaced by this one.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val id = installer.createSession(params(app.packageName, file.length()))
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("mirza-keyboard-full.apk", 0, file.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent = Intent(app, MirzaUpdateReceiver::class.java).putExtra(EXTRA_CODE, versionCode)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(app, id, intent, flags).intentSender)
        }
        true
    }.getOrElse { e ->
        Report.problem("full_update_session", e.message ?: e::class.java.simpleName, e)
        false
    }
}

/** Android's installer answers here: done, it needs the person's «نصب», or it failed. */
class MirzaUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        @Suppress("DEPRECATION")
        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        MirzaUpdates.instance?.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), confirm)
    }
}

/** The download in the background (WorkManager): goes on after the keyboard closes or the process dies. */
class MirzaUpdateWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val updater = MirzaUpdates.instance ?: return Result.retry()
        return when (updater.downloadNow { isStopped }) {
            MirzaUpdater.Download.DONE, MirzaUpdater.Download.NOTHING -> Result.success()
            MirzaUpdater.Download.BAD -> Result.failure()
            MirzaUpdater.Download.RETRY -> when {
                isStopped || runAttemptCount < MAX_ATTEMPTS -> Result.retry()
                else -> { updater.downloadGaveUp(); Result.failure() }
            }
        }
    }

    private companion object { const val MAX_ATTEMPTS = 6 }
}

/** The app's one [MirzaUpdater], and the update's screens outside the keyboard. */
object MirzaUpdates {
    @Volatile var instance: MirzaUpdater? = null

    private const val WORK = "full_update_download"
    /** Debug builds only: a file holding a test list's address (emulator test, keyboard/UPDATES.md). */
    const val TEST_URL_FILE = "update_test_url"
    private const val SILENT_PERMISSION = "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION"

    /** After the first unlock ([MirzaFullKeyboardApp]). */
    fun start(app: Application) {
        val testUrl = if (BuildConfig.DEBUG) runCatching { File(app.filesDir, TEST_URL_FILE).takeIf { it.isFile }?.readText() }.getOrNull() else null
        val config = MirzaUpdateConfig.build(BuildConfig.DEBUG, BuildConfig.UPDATE_CHANNEL, BuildConfig.STORE, BuildConfig.IN_APP_UPDATE, testUrl)
        val handler = Handler(Looper.getMainLooper())
        val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-update").apply { priority = Thread.MIN_PRIORITY } }
        val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
        instance = MirzaUpdater(
            context = app,
            config = config,
            running = BuildConfig.VERSION_CODE,
            runningName = BuildConfig.VERSION_NAME,
            http = http,
            io = io,
            main = { delay, block -> handler.postDelayed(block, delay) },
            scheduleDownload = { any -> enqueue(app, any) },
            device = { device(app) },
            installer = { file, code -> MirzaUpdateInstaller.commit(app, file, code) },
        ).also { it.onStart() }
        installSettingsHook()
    }

    /** «بررسی به‌روزرسانی» in the settings page uses this app's own lists, not the voice keyboard's [app.getmirza.qalam.AppUpdater]. */
    fun installSettingsHook() {
        KeyboardUpdates.manualCheck = { activity, done -> manualCheck(activity, done) }
    }

    fun device(context: Context): MirzaUpdatePolicy.Device {
        val pm = context.packageManager
        val pkg = context.packageName
        val owner = if (Build.VERSION.SDK_INT >= 34) runCatching { pm.getInstallSourceInfo(pkg).updateOwnerPackageName }.getOrNull() else null
        return MirzaUpdatePolicy.Device(
            sdk = Build.VERSION.SDK_INT,
            targetSdk = context.applicationInfo.targetSdkVersion,
            canRequestInstalls = runCatching { pm.canRequestPackageInstalls() }.getOrDefault(false),
            declaresSilentPermission = pm.checkPermission(SILENT_PERMISSION, pkg) == PackageManager.PERMISSION_GRANTED,
            updateOwner = owner,
            packageName = pkg,
        )
    }

    private fun enqueue(context: Context, anyNetwork: Boolean) {
        val request = OneTimeWorkRequestBuilder<MirzaUpdateWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (anyNetwork) NetworkType.CONNECTED else NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        // The person's tap replaces a download that waited for Wi-Fi; a background look keeps a running one.
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, if (anyNetwork) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
    }

    fun manualCheck(activity: Activity, done: () -> Unit) {
        val updater = instance ?: run {
            done()
            Snack.show(activity, MirzaUpdateText.answer(Answer.NOT_REACHED, BuildConfig.VERSION_NAME), long = true)
            return
        }
        updater.check(manual = true) { answer, offer ->
            done()
            Monitoring.event("full_update_check_manual", mapOf("answer" to answer.name.lowercase()))
            if (activity.isFinishing || activity.isDestroyed) return@check
            if (answer == Answer.FOUND && offer != null) offerDialog(activity, updater, offer)
            else Snack.show(activity, MirzaUpdateText.answer(answer, updater.runningName), long = answer == Answer.NOT_REACHED)
        }
    }

    private fun offerDialog(activity: Activity, updater: MirzaUpdater, offer: MirzaUpdateFeed) {
        val name = AppIdentity.displayName
        val message = tr("نسخهٔ ${Dates.persianDigits(offer.versionName)} آماده است.", "Version ${offer.versionName} is ready.") +
            (if (offer.notes.isNotEmpty()) "\n\n${offer.notes}" else "") +
            (if (offer.forced) tr("\n\nاین نسخه برای ادامهٔ کار لازم است.", "\n\nThis version is needed to keep using the app.") else "")
        val update = DialogButton(tr("به‌روزرسانی", "Update"), DialogButton.Style.PRIMARY) {
            activity.startActivity(MirzaUpdateActivity.intent(activity, MirzaUpdateActivity.MODE_INSTALL))
        }
        val buttons = if (offer.forced) listOf(update) else listOf(DialogButton(tr("بعداً", "Later")) { updater.dismiss() }, update)
        MirzaDialog.show(activity, tr("به‌روزرسانی ${name.fa}", "Update ${name.en}"), message, buttons)
    }

    /** A store build: the store's page for this app (its app, else its web page). */
    fun openStore(context: Context, store: String): Boolean {
        val pkg = context.packageName
        for (url in listOfNotNull(MirzaUpdatePolicy.storePage(store, pkg), MirzaUpdatePolicy.storeWeb(store, pkg))) {
            val opened = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
            if (opened) return true
        }
        return false
    }
}
