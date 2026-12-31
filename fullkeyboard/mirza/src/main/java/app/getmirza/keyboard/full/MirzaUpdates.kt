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
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.DevReport
import app.getmirza.qalam.AppIdentity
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
import java.security.MessageDigest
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
    /** Starts the background download ([MirzaUpdateWorker]); any network or Wi-Fi only; [replace]: a new offer's work replaces queued or running work. */
    private val scheduleDownload: (anyNetwork: Boolean, replace: Boolean) -> Unit,
    private val device: () -> MirzaUpdatePolicy.Device,
    private val installer: Installer,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The whole time one list request may take, connection to last byte (U-2). */
    feedTimeoutMs: Long = FEED_TIMEOUT_MS,
    /** The whole time one APK request may take; a cut download resumes on the next try (U-2). */
    apkTimeoutMs: Long = APK_TIMEOUT_MS,
    /** Private mode is on in the keyboard (spec ا۱): no update usage event then (U-5). */
    private val isPrivate: () -> Boolean = { false },
    /** Android's reading of a downloaded APK: this app, the listed version, above the running one (U-1). */
    private val archiveOk: (File, MirzaUpdateInstaller.Expected) -> Boolean = { _, _ -> true },
    /** This account is offered alpha versions; asked on the update thread. From the button ([manual]) the server is asked first. */
    private val alphaUser: (manual: Boolean) -> Boolean = { false },
) {
    /**
     * Hands the downloaded file to Android's installer ([MirzaUpdateInstaller.commit]): only when it is [expected]'s
     * APK, byte for byte, and only while [stillWanted] holds right before the commit; [register] gets the session id
     * before the commit, so an early answer of Android's installer is matched (review R7). The session id, or null.
     */
    fun interface Installer {
        fun commit(file: File, expected: MirzaUpdateInstaller.Expected, stillWanted: () -> Boolean, register: (Int) -> Unit): Int?
    }

    enum class Download { DONE, RETRY, BAD, NOTHING }

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    /** Offer, readiness and files change together under this lock (U-1). */
    private val lock = Any()
    /** Session creation and the installer's answers, one at a time (R7). */
    private val installLock = Any()
    /** The offer the running download is for: its give-up concerns only that offer (R6). */
    @Volatile private var attemptKey: String? = null
    /** No redirect is followed (U-2): the site serves its lists and APKs itself; a 3xx answer is no answer. */
    private val feedHttp = http.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(feedTimeoutMs, TimeUnit.MILLISECONDS).build()
    private val apkHttp = http.newBuilder().followRedirects(false).followSslRedirects(false)
        .callTimeout(apkTimeoutMs, TimeUnit.MILLISECONDS)
        .addInterceptor { chain ->
            val res = chain.proceed(chain.request())
            if (res.isRedirect) { res.close(); throw UpdateFetcher.BadFile("redirect") }
            res
        }.build()
    /** The phone's Android level does not change while the app runs. */
    private val sdk by lazy { device().sdk }
    /** null until the keyboard says: a silent install waits for a known close. */
    @Volatile private var showing: Boolean? = null
    val keyboardShowing: Boolean get() = showing == true

    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)
    private fun changed() = main(0) { listeners.forEach { it() } }

    /** The version on offer, checked again against this build's rules each time (a kept offer too: U-2). */
    val offer: MirzaUpdateFeed?
        get() {
            val code = prefs.getInt(O_CODE, 0).takeIf { it > 0 } ?: return null
            val feed = MirzaUpdateFeed(
                prefs.getString(O_NAME, "").orEmpty(), code, prefs.getString(O_URL, "").orEmpty(), prefs.getLong(O_SIZE, 0),
                prefs.getString(O_SHA, "").orEmpty(), prefs.getInt(O_MIN_SDK, 0), prefs.getBoolean(O_FORCED, false),
                prefs.getString(O_NOTES, "").orEmpty(), prefs.getString(O_CHANNEL, MirzaUpdateFeed.STABLE).orEmpty(),
            )
            return feed.takeIf { MirzaUpdatePolicy.usable(it, running, sdk, config.debugOrigin) && key(it) !in refused() }
        }

    /** A version was on offer and its build was refused (its check failed); the phase then says FAILED. */
    val refusedOffer: Boolean get() {
        val code = prefs.getInt(O_CODE, 0).takeIf { it > 0 } ?: return false
        return "$code:${prefs.getString(O_SHA, "").orEmpty()}" in refused()
    }

    val phase: Phase get() = runCatching { Phase.valueOf(prefs.getString(K_PHASE, Phase.IDLE.name).orEmpty()) }.getOrDefault(Phase.IDLE)
    val percent: Int? get() = if (prefs.contains(K_PERCENT)) prefs.getInt(K_PERCENT, 0) else null
    /** First thing after the process starts: did the last install go through? On the update thread (R9). */
    fun onStart() = io.execute { startUp() }

    private fun startUp() {
        noteUpdate()
        val installing = prefs.getInt(K_INSTALLING, 0)
        if (installing > 0) {
            val at = prefs.getLong(K_INSTALLING_AT, 0)
            if (running >= installing) {
                val route = prefs.getString(K_INSTALLING_ROUTE, ROUTE_PROMPT).orEmpty()
                report(MirzaUpdatePolicy.event(MirzaUpdatePolicy.INSTALLED, null, mapOf("from" to prefs.getInt(K_INSTALLING_FROM, 0), "to" to running, "route" to route)))
                clearInstalling(prefs.edit()).apply { if (route == ROUTE_SILENT) putInt(K_NOTICE, running) }.commit()
            } else if (clock() - at > LOST_MS || clock() < at) {
                report(MirzaUpdatePolicy.failed(offer, "install", "lost"))
                clearInstalling(prefs.edit()).commit()
            }
        }
        // Installed already, or no longer acceptable to this build (U-2): the kept offer and its files go.
        if (prefs.getInt(O_CODE, 0) > 0 && offer == null) clearOffer()
    }

    /**
     * «میرزا به‌روز شد» after any update, a store's or a file's too (31 Dec 2026). A version that ran before this note
     * was kept is known by its earlier look at the lists.
     */
    private fun noteUpdate() {
        val seen = prefs.getInt(K_SEEN, 0)
        if (seen == running) return
        val updated = if (seen > 0) running > seen else prefs.contains(K_LAST_TRY)
        prefs.edit().putInt(K_SEEN, running).apply { if (updated) putInt(K_NOTICE, running) }.commit()
    }

    /** At keyboard open: a background look when it is due (never before the first unlock: this object exists only then). */
    fun maybeCheck() {
        // The server can pause the background look (U3, update_check), for at most 7 days; the settings page's check
        // stays, and a forced update is still looked for once a day (review 1, finding 5).
        val now = clock()
        val last = prefs.getLong(K_LAST_TRY, 0)
        // The settings are not read yet (the app just started): the next open looks.
        val paused = MirzaPacks.updateLookPaused(now) ?: return
        if (!paused) {
            if (MirzaUpdatePolicy.checkDue(now, last, unlocked = true)) check(manual = false)
        } else if (last <= 0 || now < last || now - last >= MirzaPackPolicy.FORCED_LOOK_MS) {
            check(manual = false, forcedOnly = true)
        }
    }

    /**
     * Reads the lists ([manual]: «بررسی به‌روزرسانی»; [forcedOnly]: only a forced update is taken in; a kept offer
     * that is not forced stays as it is); [onAnswer] runs on the main thread.
     */
    fun check(manual: Boolean, forcedOnly: Boolean = false, onAnswer: (Answer, MirzaUpdateFeed?) -> Unit = { _, _ -> }) {
        prefs.edit().putLong(K_LAST_TRY, clock()).apply()
        io.execute {
            var reached = false
            var all = true
            var siteAnswered = false
            val problems = ArrayList<Map<String, Any?>>()
            val feeds = config.listsFor(config.selfUpdate && alphaUser(manual)).map { (url, channel) ->
                val list = fetchList(url, channel)
                if (list.answered) reached = true else all = false
                list.problem?.let { problem ->
                    siteAnswered = true
                    problems += mapOf("channel" to channel) + problem
                }
                list.feed
            }
            // Every time from the button; from the background at most once a day (review of alpha53, 1 Dec).
            if (problems.isNotEmpty()) {
                val now = clock()
                val lastReport = prefs.getLong(K_LIST_ERROR_AT, 0)
                if (manual || lastReport <= 0 || now < lastReport || now - lastReport >= LIST_ERROR_EVERY_MS) {
                    if (!manual) prefs.edit().putLong(K_LIST_ERROR_AT, now).apply()
                    problems.forEach { report(MirzaUpdatePolicy.LIST_ERROR to it) }
                }
            }
            // A build refused once (wrong digest, a redirect, not this app's newer version) is not taken in again.
            val refused = refused()
            // Only forced ones are looked at before the highest is chosen: a newer version that is not forced (a test
            // build's list) does not hide a forced one (PR #79, review 2, finding 4).
            val wanted = feeds.map { f -> f?.takeIf { key(it) !in refused && (!forcedOnly || it.forced) } }
            val found = MirzaUpdatePolicy.pick(wanted, running, device().sdk, config.debugOrigin)
            // Files and preferences are written here, on the update thread, never on the keyboard's (U-6).
            when {
                found != null -> adopt(found)
                // The site answered and offers nothing newer: a version taken back is not installed.
                !forcedOnly && reached && prefs.getInt(O_CODE, 0) > 0 -> { clearOffer(); changed() }
                // Every list answered and none forces a version any more: a kept forced offer was taken back.
                forcedOnly && all && prefs.getInt(O_CODE, 0) > 0 && prefs.getBoolean(O_FORCED, false) -> { clearOffer(); changed() }
            }
            main(0) { onAnswer(MirzaUpdatePolicy.answer(reached, found, siteAnswered, all), found) }
        }
    }

    /**
     * One list's answer. [answered]: a list was read. [problem]: the site answered, but not with a usable list (its
     * status, or why it was refused); null when the list was read, or when no answer came at all (the connection).
     */
    private class ListAnswer(val answered: Boolean, val feed: MirzaUpdateFeed?, val problem: Map<String, Any?>? = null)

    private fun fetchList(url: String, channel: String): ListAnswer = try {
        // The minute in the address keeps a cache from handing back an old list.
        val request = Request.Builder().url("$url${if ('?' in url) '&' else '?'}t=${clock() / 60_000}").build()
        feedHttp.newCall(request).execute().use { res ->
            val body = res.body
            when {
                !res.isSuccessful || body == null -> ListAnswer(false, null, mapOf("status" to res.code))
                // A list is small (U-2): a longer answer is not read to its end and counts as no list.
                body.contentLength() > MirzaUpdatePolicy.MAX_FEED_BYTES -> ListAnswer(false, null, mapOf("reason" to "too_big"))
                else -> {
                    val source = body.source()
                    if (source.request(MirzaUpdatePolicy.MAX_FEED_BYTES + 1L)) ListAnswer(false, null, mapOf("reason" to "too_big"))
                    else {
                        val text = source.buffer.readUtf8()
                        val json = runCatching { JSONObject(text) }.getOrNull()
                        val feed = json?.let { parse(it, channel) }
                        when {
                            json == null -> ListAnswer(false, null, mapOf("reason" to "bad_list"))
                            // A list with no version in it is not "nothing newer" (review of alpha53, 1 Dec).
                            feed == null -> ListAnswer(false, null, mapOf("reason" to "no_version"))
                            else -> ListAnswer(true, feed)
                        }
                    }
                }
            }
        }
    } catch (e: IOException) {
        ListAnswer(false, null) // no route, a timeout, a name that does not resolve: the connection
    } catch (e: RuntimeException) {
        ListAnswer(false, null, mapOf("reason" to "bad_list"))
    }

    /** One latest.json (keyboard/UPDATES.md). Forced when the list says so, or the running version is below its floor. */
    internal fun parse(json: JSONObject, channel: String): MirzaUpdateFeed? {
        val code = json.optInt("version_code", 0).takeIf { it > 0 } ?: return null
        return MirzaUpdateFeed(
            versionName = MirzaUpdatePolicy.clean(json.optString("latest_version"), MirzaUpdatePolicy.NAME_MAX, lines = false).ifEmpty { code.toString() },
            versionCode = code,
            url = json.optString("update_url"),
            sizeBytes = json.optLong("size_bytes", 0),
            sha256 = json.optString("sha256").trim().lowercase(),
            minSdk = json.optInt("min_sdk", 0),
            forced = json.optBoolean("forced", false) || running < json.optInt("min_version_code", 0),
            notes = MirzaUpdatePolicy.clean(json.optString("changelog"), MirzaUpdatePolicy.NOTES_MAX, lines = true),
            channel = channel,
        )
    }

    /** On the update thread (U-6). Another version or another digest is a new offer: nothing of the old one is ready. */
    private fun adopt(feed: MirzaUpdateFeed) {
        val fresh = synchronized(lock) {
            val old = offer
            val fresh = old == null || key(old) != key(feed)
            val edit = prefs.edit()
                .putString(O_NAME, feed.versionName).putInt(O_CODE, feed.versionCode).putString(O_URL, feed.url).putLong(O_SIZE, feed.sizeBytes)
                .putString(O_SHA, feed.sha256).putInt(O_MIN_SDK, feed.minSdk).putBoolean(O_FORCED, feed.forced).putString(O_NOTES, feed.notes)
                .putString(O_CHANNEL, feed.channel)
            if (fresh) {
                edit.putString(K_PHASE, Phase.IDLE.name).remove(K_READY).remove(K_PERCENT).remove(K_AUTO_TRIES).remove(K_USER_ASKED)
                dir().listFiles()?.filter { !it.name.startsWith(fileName(feed)) }?.forEach { it.delete() }
            }
            edit.commit()
            fresh
        }
        if (fresh) report(MirzaUpdatePolicy.event(MirzaUpdatePolicy.FOUND, feed))
        // A new offer's work replaces whatever was queued or running for the old one (R6).
        if (config.selfUpdate && readyFile() == null) startDownload(userAsked = false, replace = fresh)
        changed()
    }

    /** The one name of an offer: its version and its digest (U-1). */
    private fun key(f: MirzaUpdateFeed) = "${f.versionCode}:${f.sha256}"

    /** Queues the download: by itself on Wi-Fi only; the person's tap or a forced update on any network. */
    fun startDownload(userAsked: Boolean, replace: Boolean = false) {
        val o = offer ?: return
        if (!config.selfUpdate || readyFile() != null) return
        if (userAsked) {
            prefs.edit().putBoolean(K_USER_ASKED, true).apply()
            // Show download progress right away on the same page, without waiting for WorkManager to start the worker.
            if (phase != Phase.DOWNLOADING) setPhaseFor(o, Phase.DOWNLOADING, percent)
        }
        scheduleDownload(MirzaUpdatePolicy.anyNetwork(userAsked || prefs.getBoolean(K_USER_ASKED, false), o.forced), replace)
    }

    /** The download itself, from [MirzaUpdateWorker] (a background thread). */
    fun downloadNow(isStopped: () -> Boolean = { false }): Download {
        val o = offer ?: return Download.NOTHING
        if (!config.selfUpdate) return Download.NOTHING
        if (readyFile() != null) return Download.DONE
        attemptKey = key(o)
        setPhaseFor(o, Phase.DOWNLOADING, percent ?: 0)
        val started = clock()
        val resumed = File(dir(), "${fileName(o)}.part").length() > 0
        return try {
            var last = -1
            // The file's name holds the digest, so a file is only ever the bytes of that digest (U-1).
            val file = UpdateFetcher(apkHttp, dir(), isStopped) { p -> if (p != null && p != last) { last = p; setPhaseFor(o, Phase.DOWNLOADING, p) } }
                .fetch(fetchName(o), o.url, o.sha256, o.sizeBytes)
            // Android reads the APK before it is ever offered for install: this app, exactly the listed version (U-1).
            if (!archiveOk(file, MirzaUpdateInstaller.Expected(app.packageName, o.versionCode, running, o.sha256, o.sizeBytes))) {
                val wasCurrent = isCurrent(o)
                refuse(o, "archive")
                return if (wasCurrent) Download.BAD else Download.NOTHING
            }
            // Ready only for the offer it was checked against: a list refresh meanwhile made another offer (U-1).
            val ready = synchronized(lock) {
                if (!isCurrent(o)) return@synchronized false
                prefs.edit().putString(K_READY, key(o)).putString(K_PHASE, Phase.READY.name).putInt(K_PERCENT, 100).commit()
                true
            }
            if (!ready) return Download.NOTHING
            changed()
            report(MirzaUpdatePolicy.event(MirzaUpdatePolicy.DOWNLOADED, o, mapOf("ms" to (clock() - started), "resumed" to resumed)))
            // Installed now when the keyboard is known to be away (U-3), else when it closes, or at the person's tap.
            if (showing == false) commitWhenHidden()
            Download.DONE
        } catch (e: UpdateFetcher.BadFile) {
            val wasCurrent = isCurrent(o)
            val message = e.message.orEmpty()
            // Not what the list promised (another digest, a redirect, more bytes than listed): never offered again.
            // A file that came short may be a cut connection: it can be tried again.
            if ("sha256" in message || "redirect" in message || " > " in message) {
                refuse(o, message)
            } else if (setPhaseFor(o, Phase.FAILED, null)) {
                report(MirzaUpdatePolicy.failed(o, "download", message))
            }
            if (wasCurrent) Download.BAD else Download.NOTHING
        } catch (e: IOException) {
            Download.RETRY
        }
    }

    /** The worker stopped trying (the connection kept breaking): only for the offer that worker was downloading (R6). */
    fun downloadGaveUp() {
        val o = offer ?: return
        if (attemptKey != key(o)) return
        if (setPhaseFor(o, Phase.FAILED, null)) report(MirzaUpdatePolicy.failed(o, "download", "network"))
    }

    /** The builds refused for good, newest last (a few: R6). */
    private fun refused(): List<String> = prefs.getString(K_REFUSED_LIST, null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty() +
        listOfNotNull(prefs.getString(K_REFUSED, null))

    /**
     * [o]'s build is refused for good (U-1, U-2): only its own files go; the state changes only when it is the offer
     * now, so another build's download and readiness are left alone (R6).
     */
    private fun refuse(o: MirzaUpdateFeed, reason: String) {
        synchronized(lock) {
            val list = (refused().filter { it != key(o) } + key(o)).takeLast(MAX_REFUSED)
            val edit = prefs.edit().putString(K_REFUSED_LIST, list.joinToString("\n")).remove(K_REFUSED)
            if (isCurrentRaw(o)) edit.remove(K_READY).putString(K_PHASE, Phase.FAILED.name).remove(K_PERCENT)
            edit.commit()
            filesOf(o).forEach { it.delete() }
        }
        report(MirzaUpdatePolicy.failed(o, "download", reason))
        changed()
    }

    /** [o]'s files: the checked file and its part. */
    private fun filesOf(o: MirzaUpdateFeed): List<File> = dir().listFiles()?.filter { it.name.startsWith(fileName(o)) }.orEmpty()

    /** [o] is the stored offer (before the refusal of it is written). */
    private fun isCurrentRaw(o: MirzaUpdateFeed) = prefs.getInt(O_CODE, 0) == o.versionCode && prefs.getString(O_SHA, "") == o.sha256

    private fun isCurrent(o: MirzaUpdateFeed) = offer?.let { key(it) == key(o) } == true

    /** The checked file of the version on offer now (its digest's own file, its size), or null. */
    fun readyFile(): File? {
        val o = offer ?: return null
        if (prefs.getString(K_READY, null) != key(o)) return null
        return File(dir(), fileName(o)).takeIf { it.isFile && it.length() == o.sizeBytes }
    }

    fun route(): Route = MirzaUpdatePolicy.route(config.store, config.selfUpdate, device().copy(silentRefused = prefs.getBoolean(K_SILENT_REFUSED, false)))

    /** The keyboard came on screen or went away. Hidden: a silent install may go ahead after a short wait. */
    fun onKeyboardShown(showing: Boolean) {
        this.showing = showing
        if (!showing) commitWhenHidden()
    }

    /** The readiness check and the copy run on [io], never on the keyboard's thread (R9). */
    private fun commitWhenHidden() = io.execute {
        if (readyFile() == null) return@execute
        // A field change closes and opens the keyboard at once: wait, then only if it stayed hidden. A tap that found
        // the keyboard back on screen is kept and applied here (R5).
        main(HIDDEN_GRACE_MS) {
            if (!keyboardShowing) io.execute {
                val o = offer
                if (!keyboardShowing) installNow(userTapped = o != null && prefs.getString(K_TAP_WAITING, null) == key(o))
            }
        }
    }

    /** The person tapped «به‌روزرسانی» and the install waits for the keyboard to close (R5). */
    val tapWaiting: Boolean get() = offer?.let { prefs.getString(K_TAP_WAITING, null) == key(it) } == true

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
        if (!MirzaUpdatePolicy.commitNow(route, keyboardShowing, userTapped)) {
            // Silent route, keyboard on screen: the tap is kept for the next close (R5).
            if (userTapped && route == Route.SILENT) prefs.edit().putString(K_TAP_WAITING, key(o)).commit()
            return false
        }
        if (!userTapped && prefs.getInt(K_AUTO_TRIES, 0) >= MAX_AUTO_TRIES) return false
        // A silent install is on its way: closing the keyboard again must not replace its session.
        val since = clock() - prefs.getLong(K_INSTALLING_AT, 0)
        if (!userTapped && prefs.getInt(K_INSTALLING, 0) == o.versionCode && since in 0 until IN_FLIGHT_MS) return false
        val routeName = if (route == Route.SILENT) ROUTE_SILENT else ROUTE_PROMPT
        if (!userTapped) prefs.edit().putInt(K_AUTO_TRIES, prefs.getInt(K_AUTO_TRIES, 0) + 1).commit()
        // No session is current while the new one is made: the answer of the one it replaces is ignored (U-3).
        synchronized(installLock) {
            prefs.edit().putInt(K_INSTALLING, o.versionCode).putInt(K_INSTALLING_FROM, running).putLong(K_INSTALLING_AT, clock())
                .putString(K_INSTALLING_ROUTE, routeName).putString(K_INSTALLING_NOTES, o.notes).remove(K_SESSION).remove(K_SESSION_TAPPED).commit()
        }
        val expected = MirzaUpdateInstaller.Expected(app.packageName, o.versionCode, running, o.sha256, o.sizeBytes)
        // Checked again right before Android gets the session (U-3, R5): the same offer, and for a session that may
        // install without Android's screen, the keyboard still away (the person may have come back meanwhile).
        val stillWanted = { isCurrent(o) && MirzaUpdatePolicy.commitNow(route, keyboardShowing, userTapped) }
        // The session is known before its commit, so an answer that comes at once is matched (R7).
        var registered = false
        val register = { id: Int ->
            synchronized(installLock) { prefs.edit().putInt(K_SESSION, id).putBoolean(K_SESSION_TAPPED, userTapped).commit() }
            registered = true
        }
        val session = installer.commit(file, expected, stillWanted, register)
        // An installer that did not say its session before the commit: known from here on.
        if (session != null && !registered) register(session)
        if (session == null) {
            synchronized(installLock) { clearInstalling(prefs.edit()).remove(K_SESSION).remove(K_SESSION_TAPPED).commit() }
            if (userTapped && route == Route.SILENT && keyboardShowing && isCurrent(o)) {
                prefs.edit().putString(K_TAP_WAITING, key(o)).commit() // the keyboard came back during the copy (R5)
            } else if (!archiveOk(file, expected)) {
                refuse(o, "archive") // the file is not what was checked: refused for good, not tried again (R6)
            } else {
                report(MirzaUpdatePolicy.failed(o, "install", "session"))
            }
            return false
        }
        prefs.edit().remove(K_TAP_WAITING).commit()
        report(MirzaUpdatePolicy.event(MirzaUpdatePolicy.INSTALL_STARTED, o, mapOf("route" to routeName, "tapped" to userTapped)))
        return true
    }

    /**
     * Android's installer answered for [sessionId] ([MirzaUpdateReceiver]); answers of an earlier session are ignored.
     * Handled one at a time with session creation (R7); preferences are written off the main thread (R9).
     */
    fun onInstallResult(status: Int, message: String?, confirm: Intent?, sessionId: Int = prefs.getInt(K_SESSION, -1)) =
        io.execute { synchronized(installLock) { handleInstallResult(status, message, confirm, sessionId) } }

    private fun handleInstallResult(status: Int, message: String?, confirm: Intent?, sessionId: Int) {
        if (sessionId < 0 || sessionId != prefs.getInt(K_SESSION, -1)) return
        val o = offer
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                prefs.edit().putString(K_INSTALLING_ROUTE, ROUTE_PROMPT).apply()
                if (prefs.getBoolean(K_SESSION_TAPPED, false)) {
                    confirm?.let { runCatching { app.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                } else {
                    // The phone wants a tap after all: no screen pops up by itself; the chip waits for the person.
                    prefs.edit().putBoolean(K_SILENT_REFUSED, true).apply()
                    report(MirzaUpdatePolicy.failed(o, "install", "needs_tap"))
                }
            }
            // The new version's first start reports it ([onStart]); the session is over.
            PackageInstaller.STATUS_SUCCESS -> prefs.edit().remove(K_SESSION).remove(K_SESSION_TAPPED).commit()
            else -> {
                clearInstalling(prefs.edit()).remove(K_SESSION).remove(K_SESSION_TAPPED).commit()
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

    /** «بستن» on the chip: this version's chip stays away until the next version (ر۷; a forced one cannot be closed). */
    fun dismiss() {
        val o = offer ?: return
        if (o.forced) return
        prefs.edit().putInt(K_DISMISSED_CODE, o.versionCode).putLong(K_DISMISSED_UNTIL, MirzaUpdatePolicy.dismissedUntil(clock())).apply()
        changed()
    }

    /** «میرزا به‌روز شد» was shown (or closed): it does not come back. */
    fun noticeDone() {
        if (!prefs.contains(K_NOTICE)) return
        prefs.edit().remove(K_NOTICE).apply()
        changed()
    }

    /** [o]'s phase, written only while [o] is the offer (R6). True when written. */
    private fun setPhaseFor(o: MirzaUpdateFeed, phase: Phase, percent: Int?): Boolean {
        synchronized(lock) {
            if (!isCurrent(o)) return false
            prefs.edit().putString(K_PHASE, phase.name).apply { if (percent != null) putInt(K_PERCENT, percent) else remove(K_PERCENT) }.commit()
        }
        changed()
        return true
    }

    private fun clearOffer() = synchronized(lock) {
        val edit = prefs.edit()
        listOf(O_NAME, O_CODE, O_URL, O_SIZE, O_SHA, O_MIN_SDK, O_FORCED, O_NOTES, O_CHANNEL, K_PHASE, K_READY, K_PERCENT, K_AUTO_TRIES, K_USER_ASKED).forEach { edit.remove(it) }
        edit.commit()
        dir().listFiles()?.forEach { it.delete() }
    }

    private fun clearInstalling(edit: android.content.SharedPreferences.Editor) =
        edit.remove(K_INSTALLING).remove(K_INSTALLING_FROM).remove(K_INSTALLING_AT).remove(K_INSTALLING_ROUTE).remove(K_INSTALLING_NOTES)

    private fun dir() = File(app.cacheDir, DIR).apply { mkdirs() }

    /** [UpdateFetcher]'s "version" for an offer, so its file is `qalam-<code>-<sha256>.apk` ([fileName]). */
    private fun fetchName(o: MirzaUpdateFeed) = "${o.versionCode}-${o.sha256}"
    private fun fileName(o: MirzaUpdateFeed) = "qalam-${fetchName(o)}.apk"

    /** Usage events (spec ر۶): none while private mode is on (spec ا۱, U-5). */
    private fun report(event: Pair<String, Map<String, Any?>>) {
        if (!isPrivate()) Monitoring.event(event.first, event.second)
    }

    companion object {
        private const val PREFS = "mirza_full_update"
        private const val DIR = "full-update"
        private const val HIDDEN_GRACE_MS = 10_000L
        private const val FEED_TIMEOUT_MS = 30_000L
        private const val APK_TIMEOUT_MS = 15 * 60 * 1000L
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
        /** The offer ([key]) whose file was checked; the file is ready only for that offer (U-1). */
        private const val K_READY = "ready_key"
        private const val K_SESSION = "session_id"
        /** The offer ([key]) refused for good after its download. */
        private const val K_REFUSED = "refused_key"
        /** The builds refused for good (R6), newest last, at most [MAX_REFUSED]. */
        private const val K_REFUSED_LIST = "refused_keys"
        private const val MAX_REFUSED = 8
        /** The offer the person tapped while the keyboard was on screen: installed at the next close (R5). */
        private const val K_TAP_WAITING = "tap_waiting"
        private const val K_SESSION_TAPPED = "session_tapped"
        private const val K_PERCENT = "percent"
        private const val K_LAST_TRY = "last_try"
        /** When a list error was last reported from a background check (review of alpha53, 1 Dec). */
        private const val K_LIST_ERROR_AT = "list_error_at"
        private const val LIST_ERROR_EVERY_MS = 24 * 60 * 60 * 1000L
        private const val K_USER_ASKED = "user_asked"
        private const val K_AUTO_TRIES = "auto_tries"
        private const val K_SILENT_REFUSED = "silent_refused"
        private const val K_DISMISSED_CODE = "dismissed_code"
        private const val K_DISMISSED_UNTIL = "dismissed_until"
        private const val K_SEEN = "seen_code"
        private const val K_NOTICE = "notice_code"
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

/**
 * The install session: Android 12+ is asked to update without a tap (it decides; see [MirzaUpdatePolicy.silentPossible]).
 * Before anything reaches Android (U-1): Android's own reading of the APK must name this app and exactly the listed
 * version, above the running one; then the bytes are hashed as they are written into the session, and a size or
 * SHA-256 that is not the list's abandons the session. Android's signature check stays the last word.
 */
object MirzaUpdateInstaller {
    const val EXTRA_CODE = "version_code"

    /** What the session must receive: this app's [versionCode] (above [running]), [size] bytes with [sha256]. */
    data class Expected(val packageName: String, val versionCode: Int, val running: Int, val sha256: String, val size: Long)

    /** Android's reading of an APK file: its package and version code. */
    data class Archive(val packageName: String, val versionCode: Long)

    fun params(packageName: String, size: Long): PackageInstaller.SessionParams =
        PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            setSize(size)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }

    /** Android's own reading of the APK at [file] (PackageManager.getPackageArchiveInfo); null when it cannot read it. */
    fun readArchive(context: Context, file: File): Archive? = runCatching {
        @Suppress("DEPRECATION")
        val info = context.packageManager.getPackageArchiveInfo(file.path, 0) ?: return null
        Archive(info.packageName, if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong())
    }.getOrNull()

    /** The APK is this app's listed version and newer than the running one (Android also accepts an equal code). */
    fun archiveOk(archive: Archive?, expected: Expected): Boolean =
        archive != null && archive.packageName == expected.packageName && archive.versionCode == expected.versionCode.toLong() &&
            archive.versionCode > expected.running && expected.versionCode > expected.running

    /**
     * Hands [file] to Android when it is [expected]'s APK, byte for byte, and [stillWanted] holds right before the
     * commit. Returns the session id, or null (nothing is left behind: a session that was opened is abandoned).
     */
    fun commit(
        context: Context,
        file: File,
        expected: Expected,
        stillWanted: () -> Boolean,
        register: (Int) -> Unit = {},
        archive: (File) -> Archive? = { readArchive(context, it) },
    ): Int? {
        val app = context.applicationContext
        if (!archiveOk(archive(file), expected)) {
            Report.problem("full_update_session", "archive")
            return null
        }
        var installer: PackageInstaller? = null
        var id = -1
        return runCatching {
            // Inside the error handling (R7): the installer lookup and the session list can throw too.
            val pi = app.packageManager.packageInstaller.also { installer = it }
            // An earlier session of ours that waited for a tap is replaced by this one; its answer is ignored (U-3).
            pi.mySessions.forEach { runCatching { pi.abandonSession(it.sessionId) } }
            id = pi.createSession(params(app.packageName, expected.size))
            register(id)
            pi.openSession(id).use { session ->
                val digest = MessageDigest.getInstance("SHA-256")
                var written = 0L
                file.inputStream().use { input ->
                    session.openWrite("mirza-keyboard-full.apk", 0, expected.size).use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            written += n
                            if (written > expected.size) throw IOException("size")
                            digest.update(buf, 0, n)
                            out.write(buf, 0, n)
                        }
                        session.fsync(out)
                    }
                }
                val sha = digest.digest().joinToString("") { "%02x".format(it) }
                if (written != expected.size) throw IOException("size")
                if (sha != expected.sha256) throw IOException("sha256")
                if (!stillWanted()) throw IOException("not wanted")
                val intent = Intent(app, MirzaUpdateReceiver::class.java).putExtra(EXTRA_CODE, expected.versionCode)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(app, id, intent, flags).intentSender)
            }
            id
        }.getOrElse { e ->
            if (id >= 0) runCatching { installer?.abandonSession(id) }
            Report.problem("full_update_session", e.message ?: e::class.java.simpleName)
            null
        }
    }
}

/** Android's installer answers here: done, it needs the person's «نصب», or it failed. */
class MirzaUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        @Suppress("DEPRECATION")
        val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
        val session = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        MirzaUpdates.instance?.onInstallResult(status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), confirm, session)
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
    /**
     * The keyboard's private mode as it applies now (spec ا۱), set by the keyboard service: no update events then, and
     * the speed meter measures nothing (C2 review 2, finding 7).
     */
    @Volatile var keyboardPrivate = false
        set(value) {
            field = value
            com.anysoftkeyboard.mirza.MirzaSpeed.sPaused = value
        }

    private const val WORK = "full_update_download"
    /** Debug builds only: a file holding a test list's address (emulator test, keyboard/UPDATES.md). */
    const val TEST_URL_FILE = "update_test_url"
    private const val SILENT_PERMISSION = "android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION"

    /** A usage event of the update's screens: none while private mode is on (spec ا۱, review R9). */
    fun event(name: String, props: Map<String, Any?> = emptyMap()) {
        if (!keyboardPrivate) Monitoring.event(name, props)
    }

    /** After the first unlock ([MirzaFullKeyboardApp]). */
    fun start(app: Application) {
        val testUrl = if (BuildConfig.DEBUG) runCatching { File(app.filesDir, TEST_URL_FILE).takeIf { it.isFile }?.readText() }.getOrNull() else null
        val config = MirzaUpdateConfig.build(BuildConfig.DEBUG, BuildConfig.UPDATE_CHANNEL, BuildConfig.STORE, BuildConfig.IN_APP_UPDATE, testUrl)
        val handler = Handler(Looper.getMainLooper())
        val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-update").apply { priority = Thread.MIN_PRIORITY } }
        val http = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
        instance = MirzaUpdater(
            context = app,
            config = config,
            running = BuildConfig.VERSION_CODE,
            runningName = BuildConfig.VERSION_NAME,
            http = http,
            io = io,
            main = { delay, block -> handler.postDelayed(block, delay) },
            scheduleDownload = { any, replace -> enqueue(app, any, replace) },
            device = { device(app) },
            installer = { file, expected, stillWanted, register -> MirzaUpdateInstaller.commit(app, file, expected, stillWanted, register) },
            isPrivate = { keyboardPrivate },
            archiveOk = { file, expected -> MirzaUpdateInstaller.archiveOk(MirzaUpdateInstaller.readArchive(app, file), expected) },
            alphaUser = { manual ->
                val prefs = Prefs(app)
                if (manual) DevReport.refresh(MirzaApi(prefs), prefs)
                prefs.alphaUpdates
            },
        ).also { it.onStart() }
        installSettingsHook()
    }

    /** «بررسی به‌روزرسانی» in the settings page uses this app's own lists, not the voice keyboard's [app.getmirza.qalam.AppUpdater]. */
    fun installSettingsHook() {
        KeyboardUpdates.manualCheck = { activity, done -> manualCheck(activity, done) }
        // Settings shows the found version's download under its version line (owner, 3 Dec).
        KeyboardUpdates.progress = { instance?.let(::progressOf) ?: KeyboardUpdates.Progress(KeyboardUpdates.Phase.NONE) }
        KeyboardUpdates.watch = { l -> val u = instance; u?.addListener(l); { u?.removeListener(l) } }
        KeyboardUpdates.install = { activity -> activity.startActivity(MirzaUpdateActivity.intent(activity, MirzaUpdateActivity.MODE_INSTALL)) }
        KeyboardUpdates.retry = { _ -> instance?.startDownload(userAsked = true, replace = true) }
    }

    /** The updater's state as Settings' footer reads it: nothing while no version is on offer. */
    fun progressOf(u: MirzaUpdater): KeyboardUpdates.Progress {
        // A refused build is no offer any more, but its failure is still said (review of alpha72).
        if (u.offer == null) return KeyboardUpdates.Progress(if (u.phase == Phase.FAILED && u.refusedOffer) KeyboardUpdates.Phase.REFUSED else KeyboardUpdates.Phase.NONE)
        return when (u.phase) {
            Phase.DOWNLOADING -> KeyboardUpdates.Progress(KeyboardUpdates.Phase.DOWNLOADING, u.percent)
            Phase.READY -> KeyboardUpdates.Progress(KeyboardUpdates.Phase.READY)
            Phase.FAILED -> KeyboardUpdates.Progress(KeyboardUpdates.Phase.FAILED)
            Phase.IDLE -> KeyboardUpdates.Progress(KeyboardUpdates.Phase.NONE)
        }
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

    private fun enqueue(context: Context, anyNetwork: Boolean, replace: Boolean) {
        val request = OneTimeWorkRequestBuilder<MirzaUpdateWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (anyNetwork) NetworkType.CONNECTED else NetworkType.UNMETERED).build())
            .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
            .build()
        // The person's tap replaces a download that waited for Wi-Fi; a background look keeps a running one.
        // A new offer replaces the old offer's work (R6); otherwise a background look keeps a running one.
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, if (anyNetwork || replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP, request)
    }

    fun manualCheck(activity: Activity, done: () -> Unit) {
        val updater = instance ?: run {
            done()
            Snack.show(activity, MirzaUpdateText.answer(Answer.NOT_REACHED, BuildConfig.VERSION_NAME), long = true)
            return
        }
        updater.check(manual = true) { answer, offer ->
            done()
            event("full_update_check_manual", mapOf("answer" to answer.name.lowercase()))
            if (activity.isFinishing || activity.isDestroyed) return@check
            if (answer == Answer.FOUND && offer != null) offerDialog(activity, updater, offer)
            else Snack.show(activity, MirzaUpdateText.answer(answer, updater.runningName), long = answer == Answer.NOT_REACHED)
        }
    }

    private fun offerDialog(activity: Activity, updater: MirzaUpdater, offer: MirzaUpdateFeed) {
        val name = AppIdentity.displayName
        val message = tr("نسخه‌ی ${MirzaUpdateText.version(offer.versionName)} آماده است.", "Version ${offer.versionName} is ready.") +
            (if (offer.notes.isNotEmpty()) "\n\n${offer.notes}" else "") +
            (if (offer.forced) tr("\n\nاین نسخه برای ادامه‌ی کار لازم است.", "\n\nThis version is needed to keep using the app.") else "")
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
