package app.getmirza.qalam

import android.app.Activity
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/**
 * Updates the app from inside the app: finds a newer version ([UpdateCheck]), downloads it with a progress bar,
 * checks the file against the published size and SHA-256, and hands it to Android's installer. Android shows its
 * own «نصب» screen; the very first time it also asks to allow installs from میرزا قلم.
 *
 * Test builds ([AppIdentity.updateChannel] = "beta") also look at the app's own test address ([AppIdentity.betaUpdateUrl]), where test versions are
 * published; ordinary installs only see the public release. An account the server names ([MirzaApi.switches]; owner,
 * 28 Dec 2026) also sees the nightly versions ([AppIdentity.alphaUpdateUrl]), whatever build it runs.
 */
class AppUpdater(
    private val activity: Activity,
    private val io: Executor,
    private val api: MirzaApi,
    /** The newer version, or null: Home shows a card «نسخه‌ی تازه آماده است» while there is one. */
    private val onOffer: (UpdateCheck.Offer?) -> Unit = {},
    /** The background download's state (bar, ready, failed), on the main thread; also once right away on resume. */
    private val onState: (UpdateDownloads.State) -> Unit = {},
) {
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()
    private val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    /** Waiting for the user to allow installs from this app (they went to the settings screen). */
    private var waitingForPermission: UpdateCheck.Offer? = null
    /** The update window on screen, if any; a second one never opens over it. */
    private var dialog: Dialog? = null
    private var offer: UpdateCheck.Offer? = null
    private var lastCheck = 0L
    private val kept = Prefs(activity)
    /** The account the nightly [offer] was made to. */
    private var nightlyFor = ""

    /**
     * At app start and when the app comes back ([manual] false: quiet when there is nothing, and no window while
     * the user has said «بعداً» in the last hours), or from «بررسی به‌روزرسانی» ([manual] true: always answers).
     */
    fun check(manual: Boolean, onDone: () -> Unit = {}) {
        reportFinishedUpdate()
        lastCheck = System.currentTimeMillis()
        io.execute {
            val current = AppIdentity.versionName
            // The public release is announced by the server for the full app only; the keyboard app has test builds so far.
            val stableConfig = if (AppIdentity.hasPublicRelease) api.fetchAppConfig() else null
            val betaConfig = if (UpdateCheck.readsTestList(AppIdentity.updateChannel, AppIdentity.hasPublicRelease)) fetchList(AppIdentity.betaUpdateUrl) else null
            val account = kept.userId
            val nightly = nightlyAccount(account)
            val nightlyConfig = if (nightly) fetchList(AppIdentity.alphaUpdateUrl) else null
            val stable = stableConfig?.let { offerFrom(it, current, UpdateCheck.STABLE) }
            val beta = betaConfig?.let { offerFrom(it, current, UpdateCheck.BETA) }
            // A version the public list calls too old stays too old, whichever newer one is offered.
            val best = UpdateCheck.newest(stable, beta, nightlyConfig?.let { offerFrom(it, current, UpdateCheck.ALPHA) })
                ?.let { if (stable?.required == true) it.copy(required = true) else it }
            // Nothing answered (no internet, server down): "you have the latest" would be a guess, so it is not said.
            val reached = (stableConfig != null || betaConfig != null)
            main.post {
                onDone()
                if (activity.isDestroyed || activity.isFinishing) return@post
                // Signed out, or another account, while it was looking: the nightly version was not for them.
                val found = best?.takeIf { it.channel != UpdateCheck.ALPHA || kept.userId == account }
                nightlyFor = account
                offer = found
                onOffer(found)
                if (manual) Monitoring.event("update_check_manual", mapOf("found" to (found != null), "reached" to reached, "nightly" to nightly))
                when {
                    found != null && prefs.getString(KEY_INSTALL_ASKED, null) == found.version && !manual -> Unit // already on its way
                    found != null && (manual || found.required || !snoozed(found)) -> offerDialog(found)
                    found == null && manual && !reached -> Snack.show(activity, tr("بررسی نشد؛ اتصال اینترنت را ببینید و دوباره بزنید.", "Couldn't check; check your connection and try again."), long = true)
                    found == null && manual && nightly && nightlyConfig == null -> Snack.show(activity, tr("نسخه‌های شبانه بررسی نشد؛ کمی بعد دوباره بزنید.", "Couldn't check the nightly versions; try again in a while."), long = true)
                    found == null && manual -> Snack.show(activity, tr("نسخه‌ی شما (${Dates.persianDigits(current)}) تازه‌ترین است", "Your version (${Dates.persianDigits(current)}) is the latest") +
                        (if (nightly) tr("؛ نسخه‌های شبانه هم بررسی شد.", "; nightly versions were checked too.") else "."), long = nightly)
                }
            }
        }
    }

    /** The «به‌روزرسانی» button of Home's card: straight to the download (or the install, if already downloaded). */
    fun updateNow() {
        val o = offer ?: return check(manual = true)
        if (dialog?.isShowing == true) return
        val state = UpdateDownloads.state(activity)
        when {
            state.version == o.version && state.phase == UpdateDownloads.Phase.READY -> installNow()
            state.version == o.version && state.phase == UpdateDownloads.Phase.DOWNLOADING -> Unit
            else -> start(o)
        }
    }

    /**
     * The activity came back: continue an update that waited for «اجازه‌ی نصب» in the settings, or look again
     * when the last look is old (an app left open in the background never starts again, so a check only at
     * start would miss new versions for days).
     */
    private val stateListener: (UpdateDownloads.State) -> Unit = { s ->
        if (!activity.isDestroyed) {
            onState(s)
            installIfAsked(s)
        }
    }

    /**
     * The user pressed «به‌روزرسانی» for this version: once its file is ready, Android's install screen opens by
     * itself (owner, 21 Nov: the window's button only downloaded, and pressing it again downloaded again; the
     * install lived on a Home card the user never saw). Kept in prefs, so it holds after the app was closed.
     */
    private fun installIfAsked(s: UpdateDownloads.State) {
        val asked = prefs.getString(KEY_INSTALL_ASKED, null) ?: return
        if (s.phase != UpdateDownloads.Phase.READY || s.version != asked) return
        prefs.edit().remove(KEY_INSTALL_ASKED).apply()
        if (!UpdateDownloads.install(activity, asked)) Snack.show(activity, tr("نصب شروع نشد؛ دوباره امتحان کنید.", "The installation didn't start; try again."), long = true)
    }

    fun onPause() {
        UpdateDownloads.removeListener(stateListener)
    }

    fun onResume() {
        accountChanged()
        UpdateDownloads.addListener(stateListener)
        val now = UpdateDownloads.state(activity)
        onState(now)
        installIfAsked(now)
        val waiting = waitingForPermission
        if (waiting != null) {
            if (!canInstall()) return
            waitingForPermission = null
            download(waiting)
            return
        }
        if (System.currentTimeMillis() - lastCheck >= RECHECK_MS) check(manual = false)
    }

    private fun snoozed(o: UpdateCheck.Offer) =
        prefs.getString(KEY_SNOOZED_VERSION, null) == o.version && System.currentTimeMillis() < prefs.getLong(KEY_SNOOZED_UNTIL, 0)

    private fun snooze(o: UpdateCheck.Offer) {
        prefs.edit().putString(KEY_SNOOZED_VERSION, o.version).putLong(KEY_SNOOZED_UNTIL, System.currentTimeMillis() + SNOOZE_MS).apply()
    }

    private fun offerFrom(o: JSONObject, current: String, channel: String) = UpdateCheck.offer(
        latest = o.optString("latest_version"),
        minVersion = o.optString("min_version"),
        url = o.optString("update_url").ifEmpty { null },
        changelog = o.optString("changelog"),
        current = current,
        sha256 = o.optString("sha256").ifEmpty { null },
        sizeBytes = o.optLong("size_bytes", 0),
        channel = channel,
    )

    /** Whether [account] is offered nightly versions: the server's answer now, else its last one. Blocking. */
    private fun nightlyAccount(account: String): Boolean {
        if (AppIdentity.alphaUpdateUrl.isEmpty() || AppIdentity.storeBuild || !api.auth.isSignedIn) return false
        val now = api.switches()?.alphaUpdates ?: return kept.alphaUpdates
        kept.alphaUpdatesFor = if (now) account else ""
        return now
    }

    /** The account changed or left: a nightly version offered to the one before is not offered (or installed) any more. */
    fun accountChanged() {
        val o = offer ?: return
        if (o.channel != UpdateCheck.ALPHA || kept.userId == nightlyFor) return
        offer = null
        prefs.edit().remove(KEY_INSTALL_ASKED).apply()
        waitingForPermission = null
        dialog?.dismiss()
        if (UpdateDownloads.state(activity).version == o.version) UpdateDownloads.cancel(activity)
        onOffer(null)
    }

    private fun fetchList(url: String): JSONObject? = runCatching {
        // The time in the address keeps a cache from handing back an old list.
        val req = Request.Builder().url("$url?t=${System.currentTimeMillis() / 60_000}").build()
        http.newCall(req).execute().use { if (it.isSuccessful) JSONObject(it.body?.string().orEmpty()) else null }
    }.getOrNull()

    private fun offerDialog(offer: UpdateCheck.Offer) {
        if (dialog?.isShowing == true) return
        Monitoring.event("update_offered", mapOf("version" to offer.version, "channel" to offer.channel, "required" to offer.required))
        val message = tr("نسخه‌ی ${Dates.persianDigits(offer.version)} ${AppIdentity.displayName.fa} آماده است.", "${AppIdentity.displayName.en} ${Dates.persianDigits(offer.version)} is ready.") +
            UpdateCheck.label(offer.channel) +
            (if (offer.changelog.isNotEmpty()) "\n\n${offer.changelog}" else "") +
            (if (offer.required) tr("\n\nاین نسخه برای ادامه‌ی کار لازم است.", "\n\nThis version is needed to keep using the app.") else "")
        val update = DialogButton(tr("به‌روزرسانی", "Update"), DialogButton.Style.PRIMARY) { start(offer) }
        val buttons = if (offer.required) listOf(update) else listOf(DialogButton(tr("بعداً", "Later")) { snooze(offer) }, update)
        dialog = MirzaDialog.show(activity, tr("به‌روزرسانی ${AppIdentity.displayName.fa}", "Update ${AppIdentity.displayName.en}"), message, buttons, cancelable = !offer.required)
    }

    private fun start(offer: UpdateCheck.Offer) {
        prefs.edit().putString(KEY_INSTALL_ASKED, offer.version).apply()
        val now = UpdateDownloads.state(activity)
        if (now.version == offer.version && now.phase == UpdateDownloads.Phase.READY) { installIfAsked(now); return }
        if (now.version == offer.version && now.phase == UpdateDownloads.Phase.DOWNLOADING) {
            Snack.show(activity, tr("در حال دریافت است؛ وقتی تمام شد، صفحه‌ی نصب باز می‌شود.", "Downloading; the install screen opens when it's done."))
            return
        }
        if (canInstall()) { download(offer); return }
        // Android asks once per app: «اجازه‌ی نصب از این منبع».
        dialog = MirzaDialog.show(
            activity, tr("یک اجازه لازم است", "One permission needed"),
            tr("برای نصب نسخه‌ی تازه، اندروید یک‌بار می‌پرسد که ${AppIdentity.displayName.fa} اجازه‌ی نصب داشته باشد. در صفحه‌ی بعد آن را روشن کنید و برگردید؛ دریافت خودش ادامه پیدا می‌کند.", "To install the new version, Android asks once whether ${AppIdentity.displayName.en} may install apps. Turn it on on the next screen and come back; the download carries on by itself."),
            listOf(
                DialogButton(tr("بعداً", "Later")),
                DialogButton(tr("رفتن به تنظیمات", "Open settings"), DialogButton.Style.PRIMARY) {
                    waitingForPermission = offer
                    Monitoring.event("update_permission_asked", mapOf("version" to offer.version))
                    runCatching {
                        activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
                    }.onFailure { waitingForPermission = null; Snack.show(activity, tr("صفحه‌ی تنظیمات باز نشد.", "The settings screen didn't open.")) }
                },
            ),
        )
    }

    private fun canInstall() = activity.packageManager.canRequestPackageInstalls()

    /** Starts the background download (see [UpdateDownloads]); the app stays usable and shows the progress on its card. */
    private fun download(offer: UpdateCheck.Offer) {
        UpdateDownloads.start(activity, offer)
        Snack.show(activity, tr("دریافت شروع شد؛ وقتی تمام شد، صفحه‌ی نصب باز می‌شود.", "The download started; the install screen opens when it's done."))
    }

    /** «نصب»: hands the downloaded, checked file to Android's installer. */
    fun installNow() {
        val o = offer ?: return
        if (!UpdateDownloads.install(activity, o.version)) Snack.show(activity, tr("نصب شروع نشد؛ دوباره امتحان کنید.", "The installation didn't start; try again."), long = true)
    }

    /** The Home card's «لغو». */
    fun cancelDownload() = UpdateDownloads.cancel(activity)

        /** First start after an update: say so once, for the update log. */
    private fun reportFinishedUpdate() {
        val from = prefs.getString(KEY_FROM, null) ?: return
        val to = prefs.getString(KEY_TO, null)
        if (to != AppIdentity.versionName) return
        prefs.edit().remove(KEY_FROM).remove(KEY_TO).apply()
        Monitoring.event("app_updated", mapOf("from" to from, "to" to to))
    }

    companion object {
        private const val PREFS = "mirza_update"
        private const val KEY_FROM = "from"
        private const val KEY_TO = "to"
        private const val KEY_SNOOZED_VERSION = "snoozed_version"
        private const val KEY_SNOOZED_UNTIL = "snoozed_until"
        /** The version the user asked to update to; its install opens as soon as the file is ready. */
        private const val KEY_INSTALL_ASKED = "install_asked"
        /** «بعداً» keeps the window away for this long; Home's card stays. */
        private const val SNOOZE_MS = 6 * 60 * 60 * 1000L
        /** Coming back to the app looks again when the last look is older than this. */
        private const val RECHECK_MS = 30 * 60 * 1000L
    }
}

/** Android's installer answers here: it may need the user's «نصب», or say that it failed. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Monitoring.event("update_installed", mapOf("version" to version))
            else -> {
                val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                Monitoring.event("update_install_failed", mapOf("version" to version, "status" to status, "message" to message.take(200)))
                // Aborted is the user's «لغو» on Android's screen: nothing to explain.
                if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
                    Toast.makeText(context, tr("نصب نسخه‌ی تازه نشد. دوباره از «به‌روزرسانی» امتحان کنید.", "The new version wasn't installed. Try again from “Update”."), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    companion object {
        const val EXTRA_VERSION = "version"
    }
}
