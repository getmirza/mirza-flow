package app.getmirza.qalam

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit

/**
 * «پشتیبان بدون اینترنت» (owner, 12 Dec): the speech model and the picture-reading model as one thing to download, so
 * that without internet the phone writes the text of recordings and reads pictures by itself. One card in Settings and
 * the same offer once on the library page ([BackupCard]) show what [decide] and [look] say.
 *
 * Nothing is downloaded here: the speech model goes through [OfflineFallbackDownloads] (its Wi-Fi queue and its rules:
 * an account, a phone that can run it) and the picture model through [OcrModel], queued by [OcrBackupWorker] so it
 * also waits for Wi-Fi and survives a closed app. Online stays the default; [Prefs.useOfflineModel] is never touched.
 */
object OfflineBackup {
    /** One of the two models, as the backup sees it. [ABSENT]: not part of it on this phone or for this account. */
    enum class Part { ABSENT, MISSING, QUEUED, DOWNLOADING, FAILED, READY }

    enum class Phase { HIDDEN, OFFER, QUEUED, DOWNLOADING, FAILED, READY }

    enum class Action { WIFI, NOW, STOP, DELETE, DISMISS }

    data class Input(
        val speech: Part,
        /** Megabytes of the speech model: still to download, or on the phone once it is [Part.READY]. */
        val speechMb: Int,
        val speechFraction: Float? = null,
        val ocr: Part,
        val ocrMb: Int,
        val ocrFraction: Float? = null,
        /** A queued download waits for Wi-Fi. */
        val wifiOnly: Boolean = true,
        val online: Boolean = true,
        val error: String? = null,
        /** The library's offer: the server has made a text for this user at least once, and the offer was not closed. */
        val hadOnlineResult: Boolean = false,
        val dismissed: Boolean = false,
        /** The spoken language the speech model is for ("fa", "en"): the language recordings are written in on the phone. */
        val language: String? = null,
        /** Dictation is set to offline: the speech model is the user's main way to dictate, not only a backup. */
        val speechInUse: Boolean = false,
    )

    data class State(
        val phase: Phase,
        /** Megabytes the phase is about: still to download, or on the phone when [Phase.READY]. */
        val mb: Int,
        /** While downloading: 0..100 of everything, or null when no size is known yet. */
        val percent: Int? = null,
        val speech: Boolean = false,
        val ocr: Boolean = false,
        val wifiOnly: Boolean = true,
        val online: Boolean = true,
        val error: String? = null,
        /** The library page shows it too. */
        val offered: Boolean = false,
        val language: String? = null,
        /**
         * «حذف» also removes the speech model. Not when dictation is set to offline: that model is then what the
         * user dictates with, and only the picture model goes.
         */
        val deletesSpeech: Boolean = false,
    )

    /**
     * The one place that says where the backup stands, from its two parts. A part that is downloading wins, then a
     * queued one; only when every part of it is on the phone is it ready. What is on the phone already is never
     * counted in the size still to download.
     */
    fun decide(input: Input): State {
        val parts = listOf(Triple(input.speech, input.speechMb, input.speechFraction), Triple(input.ocr, input.ocrMb, input.ocrFraction))
            .filter { it.first != Part.ABSENT }
        fun any(part: Part) = parts.any { it.first == part }
        val phase = when {
            parts.isEmpty() -> Phase.HIDDEN
            any(Part.DOWNLOADING) -> Phase.DOWNLOADING
            any(Part.QUEUED) -> Phase.QUEUED
            parts.all { it.first == Part.READY } -> Phase.READY
            any(Part.FAILED) -> Phase.FAILED
            else -> Phase.OFFER
        }
        val all = parts.sumOf { it.second }
        val missing = parts.filter { it.first != Part.READY }.sumOf { it.second }
        val percent = if (phase != Phase.DOWNLOADING || parts.none { it.first == Part.DOWNLOADING && it.third != null } || all <= 0) null else {
            val got = parts.sumOf { (part, mb, fraction) ->
                when (part) {
                    Part.READY -> mb.toDouble()
                    Part.DOWNLOADING -> mb * (fraction ?: 0f).coerceIn(0f, 1f).toDouble()
                    else -> 0.0
                }
            }
            (got * 100 / all).toInt().coerceIn(0, 100)
        }
        return State(
            phase = phase,
            mb = if (phase == Phase.READY) all else missing,
            percent = percent,
            speech = input.speech != Part.ABSENT,
            ocr = input.ocr != Part.ABSENT,
            wifiOnly = input.wifiOnly,
            online = input.online,
            error = input.error,
            offered = input.hadOnlineResult && !input.dismissed && phase != Phase.HIDDEN && phase != Phase.READY,
            language = input.language.takeIf { input.speech != Part.ABSENT },
            deletesSpeech = input.speech == Part.READY && !input.speechInUse,
        )
    }

    data class Button(val label: String, val action: Action)

    data class Look(
        val body: String,
        val primary: Button? = null,
        val link: Button? = null,
        val secondary: Button? = null,
        /** -1: a bar that only moves; 0..100: the percent; null: no bar. */
        val percent: Int? = null,
        val errorTone: Boolean = false,
    )

    val TITLE get() = tr("پشتیبان بدون اینترنت", "Backup without internet")

    /**
     * What the card shows; null hides it. In Settings ([library] false) it is always there while the phone can hold
     * a backup, with «حذف» once it does. On the library page it is the offer after the first online text, with
     * «فعلاً نه», and it goes away for good when closed or when the backup is on the phone.
     */
    fun look(state: State, library: Boolean): Look? {
        if (state.phase == Phase.HIDDEN || (library && !state.offered)) return null
        val size = Dates.persianDigits(tr("${state.mb} مگابایت", "${state.mb} MB"))
        val notNow = if (library) Button(tr("فعلاً نه", "Not now"), Action.DISMISS) else null
        val wifi = Button(tr("با وای‌فای دانلود کن ($size)", "Download on Wi-Fi ($size)"), Action.WIFI)
        val now = Button(tr("همین حالا دانلود کن", "Download right now"), Action.NOW).takeIf { state.online }
        return when (state.phase) {
            Phase.HIDDEN -> null
            Phase.OFFER -> Look(what(state) + " " + tr("با اینترنت، مثل همیشه آنلاین و دقیق‌تر است.", "With internet it stays online and more accurate, as always.") + spoken(state), wifi, now, notNow)
            Phase.FAILED -> Look(state.error ?: tr("دانلود کامل نشد.", "The download didn't finish."), wifi, now, notNow, errorTone = true)
            Phase.QUEUED -> Look(
                body = if (state.wifiOnly) tr("با وصل شدن به وای‌فای خودکار دانلود می‌شود ($size).", "It downloads by itself on Wi-Fi ($size).")
                else tr("با وصل شدن اینترنت خودکار دانلود می‌شود ($size).", "It downloads by itself once online ($size)."),
                link = now.takeIf { state.wifiOnly },
                secondary = Button(tr("لغو", "Cancel"), Action.STOP),
            )
            Phase.DOWNLOADING -> Look(
                body = tr("در حال دانلود ($size). می‌توانید به کارتان برسید.", "Downloading ($size). You can carry on."),
                secondary = Button(tr("توقف", "Stop"), Action.STOP),
                percent = state.percent ?: -1,
            )
            Phase.READY -> Look(
                body = what(state) + " " + tr("روی گوشی است ($size).", "It is on the phone ($size).") + spoken(state),
                // Nothing of its own to delete when the only part is the speech model dictation runs on.
                link = if (state.deletesSpeech || state.ocr) Button(tr("حذف از گوشی", "Delete from the phone"), Action.DELETE) else null,
            )
        }
    }

    /** What the backup does, for the parts this phone and account have. */
    private fun what(state: State): String = when {
        state.speech && state.ocr -> tr("وقتی اینترنت نیست، متن ضبط‌ها و عکس‌ها روی خود گوشی نوشته می‌شود.", "Without internet, the text of recordings and photos is written on the phone itself.")
        state.speech -> tr("وقتی اینترنت نیست، متن ضبط‌ها روی خود گوشی نوشته می‌شود.", "Without internet, the text of recordings is written on the phone itself.")
        else -> tr("وقتی اینترنت نیست، متن عکس‌ها روی خود گوشی خوانده می‌شود. مدل گفتار در «انتخاب مدل‌ها» است.", "Without internet, the text of photos is read on the phone itself. The speech model is under «Choose models».")
    }

    /**
     * The language recordings are written in on the phone, said on the card: the phone has one speech model, for the
     * spoken language chosen in Settings, and a recording in another language would come out wrong.
     */
    private fun spoken(state: State): String {
        val name = when (state.language) { "fa" -> "فارسی"; "en" -> "English"; else -> return "" }
        return " " + tr("زبان گفتار: $name (از «انتخاب مدل‌ها» عوض می‌شود).", "Spoken language: $name (change it under «Choose models»).")
    }

    /** What «حذف» says before it deletes: exactly what goes, and what stays. */
    fun deleteWarning(state: State): String =
        if (state.deletesSpeech) tr("مدل گفتار این پشتیبان و مدل خواندن عکس از گوشی پاک می‌شوند. مدل‌های دیگری که خودتان گرفته‌اید و «صدای من» می‌مانند.", "This backup's speech model and the photo-reading model are removed from the phone. Other models you downloaded yourself and «My voice» stay.")
        else tr("مدل خواندن عکس از گوشی پاک می‌شود. مدل گفتار می‌ماند، چون دیکته با آن انجام می‌شود.", "The photo-reading model is removed from the phone. The speech model stays, because dictation uses it.")

    // ---- The phone's side ------------------------------------------------------------------------------

    private const val PREFS = "offline_backup"
    private const val KEY_DISMISSED = "dismissed"
    private const val KEY_ONLINE_RESULT = "online_result"
    private const val KEY_OCR_QUEUED = "ocr_queued"
    private const val KEY_OCR_WIFI = "ocr_wifi"
    private const val OCR_WORK = "offline_backup_ocr"

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Told on the main thread when the queue or the offer changed. The downloads themselves tell through their own listeners. */
    fun listen(l: () -> Unit) = listeners.add(l)
    fun unlisten(l: () -> Unit) = listeners.remove(l)
    private fun changed() = main.post { listeners.forEach { it() } }

    private fun store(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The server made a text (a recording's, a picture's, a link's): from now on the library page may offer the backup. */
    fun noteOnlineResult(context: Context) {
        if (hadOnlineResult(context)) return
        store(context).edit().putBoolean(KEY_ONLINE_RESULT, true).apply()
        changed()
    }

    fun hadOnlineResult(context: Context) = store(context).getBoolean(KEY_ONLINE_RESULT, false)
    fun isDismissed(context: Context) = store(context).getBoolean(KEY_DISMISSED, false)
    internal fun ocrQueued(context: Context) = store(context).getBoolean(KEY_OCR_QUEUED, false)

    /** The picture model's turn in the queue is over (it came, was cancelled, or failed for good). */
    internal fun ocrSettled(context: Context) {
        store(context).edit().putBoolean(KEY_OCR_QUEUED, false).apply()
        changed()
    }

    fun read(context: Context, prefs: Prefs, api: MirzaApi): Input {
        val app = context.applicationContext
        val fallback = OfflineFallbackDownloads.readInput(app, prefs, api)
        val model = OfflineFallbackDownloads.targetModel(app)
        val busy = ModelDownloads.state?.takeIf { it.modelId == model.id }
        // Asked for in Settings, the speech backup needs no first dictation and is never «closed».
        val phase = OfflineFallback.decide(fallback.copy(hadFirstDictation = true, dismissed = false)).phase
        val speech = when {
            fallback.modelReady || phase == OfflineFallback.Phase.READY -> Part.READY
            busy != null || phase == OfflineFallback.Phase.DOWNLOADING -> Part.DOWNLOADING
            phase == OfflineFallback.Phase.QUEUED_WIFI || phase == OfflineFallback.Phase.QUEUED_ANY -> Part.QUEUED
            phase == OfflineFallback.Phase.FAILED -> Part.FAILED
            // No account, a phone that cannot run it, or dictation set to offline (then its own card has the models).
            phase == OfflineFallback.Phase.NOT_APPLICABLE -> Part.ABSENT
            else -> Part.MISSING
        }
        val ocr = when {
            !OcrModel.isSupported() -> Part.ABSENT
            OcrModel.isReady(app) -> Part.READY
            OcrModel.state != null -> Part.DOWNLOADING
            ocrQueued(app) -> Part.QUEUED
            OcrModel.error != null -> Part.FAILED
            else -> Part.MISSING
        }
        return Input(
            speech = speech,
            speechMb = if (speech == Part.READY) OfflineModels.downloadMb(model, packInstalled = false) else fallback.totalMb,
            speechFraction = busy?.fraction,
            ocr = ocr,
            ocrMb = OcrModel.megabytes,
            ocrFraction = OcrModel.state?.fraction,
            wifiOnly = if (speech == Part.QUEUED) fallback.wifiOnly else store(app).getBoolean(KEY_OCR_WIFI, true),
            online = fallback.online,
            error = fallback.error ?: OcrModel.error,
            hadOnlineResult = hadOnlineResult(app),
            dismissed = isDismissed(app),
            language = model.language,
            speechInUse = prefs.useOfflineModel,
        )
    }

    fun state(context: Context, prefs: Prefs, api: MirzaApi): State = decide(read(context, prefs, api))

    /** Queues what is missing: for Wi-Fi ([wifiOnly]), or for any internet, starting now when there is some. */
    fun download(context: Context, prefs: Prefs, api: MirzaApi, wifiOnly: Boolean, surface: String) {
        val app = context.applicationContext
        val input = read(app, prefs, api)
        val wanted = setOf(Part.MISSING, Part.QUEUED, Part.FAILED)
        if (input.speech in wanted) {
            if (wifiOnly) OfflineFallbackDownloads.enqueue(app, wifiOnly = true, surface = surface) else OfflineFallbackDownloads.startNow(app, surface)
        }
        if (input.ocr in wanted) {
            store(app).edit().putBoolean(KEY_OCR_QUEUED, true).putBoolean(KEY_OCR_WIFI, wifiOnly).apply()
            val request = OneTimeWorkRequest.Builder(OcrBackupWorker::class.java)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            runCatching { WorkManager.getInstance(app).enqueueUniqueWork(OCR_WORK, ExistingWorkPolicy.REPLACE, request) }
        }
        Monitoring.event("offline_backup_asked", mapOf("wifi_only" to wifiOnly, "surface" to surface, "speech" to input.speech.name.lowercase(), "ocr" to input.ocr.name.lowercase()))
        changed()
    }

    /** Stops the download and empties the queue; what came stays on the phone for the next try. */
    fun stop(context: Context) {
        val app = context.applicationContext
        OfflineFallbackDownloads.stop(app)
        // The same model started from «انتخاب مدل‌ها» is the same download to the user.
        if (ModelDownloads.state?.let { it.modelId == OfflineFallbackDownloads.targetModel(app).id && !it.fallback } == true) ModelDownloads.stop()
        runCatching { WorkManager.getInstance(app).cancelUniqueWork(OCR_WORK) }
        if (OcrModel.state != null) OcrModel.stop()
        ocrSettled(app)
    }

    /**
     * Removes what the card downloads: the picture model, and with [speech] the speech model of the spoken language.
     * The engine, other speech models the user chose and «صدای من» are not touched (they go with «حذف همه‌ی فایل‌های
     * آفلاین» on the detailed card). Blocks (files, and the model in use is let go first).
     */
    fun delete(context: Context, speech: Boolean) {
        val app = context.applicationContext
        stop(app)
        var kept = false
        if (speech) {
            OfflineEngine.get(app).release()
            val model = OfflineFallbackDownloads.targetModel(app)
            kept = OfflineModels.holders(app, model).isNotEmpty() // another language the person downloaded runs on it
            if (!kept) OfflineModel.delete(app, model)
        }
        OcrModel.delete(app)
        Monitoring.event("offline_backup_deleted", mapOf("speech" to (speech && !kept), "speech_kept" to kept))
        changed()
    }

    /** «فعلاً نه» on the library page: the offer does not come back there. Settings keeps the card. */
    fun dismiss(context: Context) {
        store(context).edit().putBoolean(KEY_DISMISSED, true).apply()
        Monitoring.event("offline_backup_dismissed")
        changed()
    }
}

/** Downloads the picture-reading model for the backup once the network it was queued for is there (Wi-Fi by default). */
class OcrBackupWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        if (!OfflineBackup.ocrQueued(app)) return Result.success()
        // The same files are coming through Settings' own button: look again when that has ended.
        if (OcrModel.state != null) return Result.retry()
        val ready = OcrModel.fetch(app) { isStopped || !OfflineBackup.ocrQueued(app) }
        return when {
            ready -> { OfflineBackup.ocrSettled(app); Result.success() }
            // Cancelled by the user (the queue is empty), or the network went: Android starts it again when it is back.
            isStopped || !OfflineBackup.ocrQueued(app) -> Result.retry()
            runAttemptCount < MAX_RETRIES -> Result.retry()
            // [OcrModel.error] says why; the card shows it with a button to try again.
            else -> { OfflineBackup.ocrSettled(app); Result.failure() }
        }
    }

    private companion object {
        const val MAX_RETRIES = 3
    }
}
