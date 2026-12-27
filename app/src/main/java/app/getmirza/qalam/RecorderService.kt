package app.getmirza.qalam

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.util.concurrent.CopyOnWriteArraySet

/** What the recorder screen shows; the recording itself lives in [RecorderService], not in any screen. */
object RecorderHub {
    enum class Phase { IDLE, RECORDING, PAUSED }

    data class State(
        val phase: Phase = Phase.IDLE,
        val item: LibraryItem? = null,
        val elapsedMs: Long = 0,
        val level: Float = 0f,
        /** Set once when a recording ended by itself (microphone lost, disk error). */
        val notice: String? = null,
        /** The file saved by the last stop, so the screen can highlight it. */
        val lastSaved: LibraryItem? = null,
        /** Set while the recording is a clip to be joined into an existing one. */
        val edit: EditPlan? = null,
        /** The draft of what is being said (the end of it), or empty while there is none. */
        val liveText: String = "",
        /** Why the draft is missing or stopped, for the page to show; null when all is well. */
        val liveNote: String? = null,
        /** True for an online meeting: the meeting's sound is recorded together with the microphone. */
        val online: Boolean = false,
        /** How loud each source is right now, 0..1; for the two meters on the recording page. */
        val micMeter: Float = 0f,
        val systemMeter: Float = 0f,
        /** Why the meeting's sound is missing, for the page to show; null when all is well. */
        val systemNote: String? = null,
        /** Android gave the microphone to a meeting or call app: this recording gets silence until it is back. */
        val micSilenced: Boolean = false,
    )

    @Volatile var state = State()
        private set
    internal var session: RecorderSession? = null
    /** The live-text connection of the recording in progress. */
    internal var liveFeed: LiveTextFeed? = null

    /** Loudness of the recording in progress, so a screen opened late still draws the whole timeline. */
    val live = LivePeaks()
    /** The same in decibels every 50 ms (peak and RMS), for the live timeline (plan §5.3). */
    val levels = LiveLevels()

    private val listeners = CopyOnWriteArraySet<(State) -> Unit>()

    fun addListener(l: (State) -> Unit) = listeners.add(l)
    fun removeListener(l: (State) -> Unit) = listeners.remove(l)

    internal fun publish(change: (State) -> State) {
        synchronized(this) { state = change(state) }
        listeners.forEach { it(state) }
    }

    /** The notice of a recording that ended by itself, once: the screen that shows it takes it away. */
    fun takeNotice(): String? = synchronized(this) {
        val notice = state.notice?.takeIf { state.phase == Phase.IDLE }
        if (notice != null) state = state.copy(notice = null)
        notice
    }
}

/**
 * Owns the recording. A foreground microphone service plus a partial wake lock keep it running when
 * the screen turns off, the user switches apps or the recorder screen is destroyed.
 */
class RecorderService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    // Online meeting: the source of the meeting's sound, and what the page should say about it.
    private var onlineSource: OnlineSource? = null
    private var onlineRun = false
    private val sourceWatch = SourceWatch()
    @Volatile private var micNow = 0f
    @Volatile private var systemNow = 0f
    @Volatile private var silentWarning = false
    @Volatile private var shareEnded = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start(intent)
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stop()
            // The user swiped the notification away (Android 14+ allows it): a recording must stay visible, so it comes back.
            ACTION_SHOW -> if (RecorderHub.session != null) updateNotification()
            else -> if (RecorderHub.session == null) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        if (RecorderHub.session != null) return
        // Set first, so that even a failed start lets go of the screen-share permission.
        onlineRun = intent.getBooleanExtra(EXTRA_ONLINE, false)
        createChannel()
        enterForeground()
        acquire()
        RecorderHub.live.clear()
        RecorderHub.levels.clear()
        val library = RecordingLibrary(this)
        val session = RecorderSession(
            library,
            onProgress = { ms, level ->
                RecorderHub.live.add(ms, level)
                RecorderHub.publish { it.copy(elapsedMs = ms, level = level, micMeter = micNow, systemMeter = systemNow, systemNote = onlineNote(it.online, it.systemNote)) }
            },
            onFailed = { message -> finishWith(message) },
        )
        // Every 50 ms in decibels, for the live timeline of the recording page.
        session.onLevels = { startMs, levels -> levels.forEachIndexed { i, l -> RecorderHub.levels.add(startMs + i * Loudness.SLICE_MS, l) } }
        // A meeting or call took the microphone: the page says so at once, instead of a silent file at the end.
        session.onMicSilenced = { silenced ->
            RecorderHub.publish { it.copy(micSilenced = silenced) }
            // What Android itself says, next to what we heard: the answer to «why is the other side missing» (5 Nov).
            Monitoring.event(
                if (silenced) "mic_silenced" else "mic_back",
                mapOf(
                    "call" to CallState.active(this), "online" to RecorderHub.state.online,
                    "android_silenced" to MicSilence.androidSilenced(this, session.micSessionId),
                    "importance" to MicSilence.importance(),
                ),
            )
        }
        val plan = if (intent.hasExtra(EXTRA_TARGET)) EditPlan(intent.getLongExtra(EXTRA_TARGET, 0), intent.getLongExtra(EXTRA_AT_MS, 0), intent.getBooleanExtra(EXTRA_OVERWRITE, false)) else null
        val item = try {
            val item = session.start()
            RecorderHub.session = session
            RecorderHub.publish { RecorderHub.State(RecorderHub.Phase.RECORDING, item, lastSaved = it.lastSaved, edit = plan) }
            item
        } catch (e: Exception) {
            RecorderHub.publish { it.copy(notice = tr("ضبط شروع نشد؛ شاید برنامه‌ی دیگری میکروفون را گرفته است.", "The recording didn't start; another app may have the microphone.")) }
            shutDown()
            return
        }
        // The recording is running. Whatever goes wrong in the extras below must never end it.
        if (intent.getBooleanExtra(EXTRA_ONLINE, false) && plan == null) {
            runCatching { startOnline(session) }.onFailure {
                RecorderHub.publish { s -> s.copy(online = true, systemNote = NOTE_NO_SHARE) }
            }
        }
        runCatching { startLiveText(session, plan, item) }.onFailure {
            RecorderHub.publish { s -> s.copy(liveNote = tr("متن زنده شروع نشد؛ ضبط ادامه دارد.", "Live text didn't start; the recording continues.")) }
        }
    }

    /**
     * Starts the draft of the words for the recording page. It is skipped, with a note the page shows,
     * when it is switched off or the user is signed out, and for a clip that will be joined to another recording.
     * Nothing in here can stop or slow the recording: the draft only reads copies of the audio.
     */
    private fun startLiveText(session: RecorderSession, plan: EditPlan?, item: LibraryItem) {
        if (plan != null) return
        val prefs = Prefs(this)
        if (!prefs.liveTextWhileRecording) {
            RecorderHub.publish { it.copy(liveNote = tr("متن زنده خاموش است؛ از صفحه‌ی حساب روشنش کنید.", "Live text is off; turn it on in Settings.")) }
            return
        }
        val api = MirzaApi(prefs)
        if (!api.auth.isSignedIn) {
            RecorderHub.publish { it.copy(liveNote = tr("برای متن زنده وارد حساب میرزا شوید.", "Sign in to Mirza for live text.")) }
            return
        }
        // One recording is one attempt (owner, 13 Nov): its live text and its file transcription are charged once.
        val attemptId = runCatching { LibraryTranscriber.get(this).attemptFor(item) }.getOrNull()
        val links = LibraryTranscriber.get(this)
        val journal = { linkId: String, startMs: Long -> links.addLiveLink(item, linkId, startMs) }
        val feed = LiveTextFeed(api, detectDeviceLanguageHints(this), attemptId, journal) { text, note ->
            // A late message after the recording ended must not touch the next one.
            if (RecorderHub.session === session) RecorderHub.publish { it.copy(liveText = text, liveNote = note) }
        }
        RecorderHub.liveFeed = feed
        session.onAudio = feed::feed
        feed.start()
    }

    /**
     * Adds the meeting's sound to the recording. If it cannot start, the recording carries on with the microphone
     * alone and the page says so. Nothing here can stop the recording.
     */
    private fun startOnline(session: RecorderSession) {
        onlineRun = true
        micNow = 0f; systemNow = 0f; silentWarning = false; shareEnded = false
        val projection = SystemAudioHub.projection
        val source = projection?.let { p -> OnlineSource(p) { shareEnded = true } }
        if (source != null && source.start()) {
            onlineSource = source
            session.system = source
            session.onSources = { mic, system ->
                micNow = mic; systemNow = system
                silentWarning = sourceWatch.update(session.elapsedMs, mic, system)
            }
            RecorderHub.publish { it.copy(online = true) }
        } else {
            shareEnded = true
            RecorderHub.publish { it.copy(online = true, systemNote = NOTE_NO_SHARE) }
        }
    }

    private fun onlineNote(online: Boolean, previous: String?): String? = when {
        !online -> null
        shareEnded -> if (onlineSource == null) previous ?: NOTE_NO_SHARE else NOTE_SHARE_ENDED
        silentWarning -> NOTE_SILENT
        else -> null
    }

    /** Stops the meeting's sound and lets go of the screen-share permission; safe to call twice. */
    private fun stopOnline() {
        val source = onlineSource
        onlineSource = null
        runCatching { source?.stop() }
        if (onlineRun) {
            onlineRun = false
            runCatching { MeetingRecordingService.stop(this) }
        }
    }

    private fun stopLiveText() {
        RecorderHub.liveFeed?.stop()
        RecorderHub.liveFeed = null
    }

    private fun pause() {
        val s = RecorderHub.session ?: return
        s.pause()
        RecorderHub.publish { it.copy(phase = RecorderHub.Phase.PAUSED, level = 0f) }
        Monitoring.event("record_pause")
        updateNotification()
    }

    private fun resume() {
        val s = RecorderHub.session ?: return
        if (s.resume()) {
            onlineSource?.flush()
            RecorderHub.publish { it.copy(phase = RecorderHub.Phase.RECORDING) }
            Monitoring.event("record_resume")
            updateNotification()
        } else {
            RecorderHub.publish { it.copy(notice = tr("میکروفون در دسترس نیست؛ ضبط متوقف مانده است.", "The microphone isn't available; the recording has stopped.")) }
        }
    }

    private fun stop() = finishWith(null)

    /** Saves what was recorded and shuts the service down; [notice] explains an unplanned end. */
    private fun finishWith(notice: String?) {
        val s = RecorderHub.session ?: return
        val plan = RecorderHub.state.edit
        val started = RecorderHub.state.item
        if (notice != null) Report.problem("recorder_ended_early", notice)
        Monitoring.event(
            if (notice == null) "record_stop" else "record_interrupted",
            mapOf("minutes" to RecorderHub.state.elapsedMs / 60_000, "online" to RecorderHub.state.online, "clip" to (plan != null)),
        )
        RecorderHub.session = null // a second stop (button + failure at once) finds nothing to do
        stopLiveText()
        // Off the caller's thread: stopping waits for the disk thread, which may be the one calling.
        Thread({
            var saved = runCatching { s.stop() }.getOrNull()
            var message = notice
            if (plan != null && saved != null) {
                try {
                    saved = RecordingEditor(this, RecordingLibrary(this)).apply(plan, saved)
                } catch (e: Exception) {
                    message = tr("افزودن به ضبط اصلی ناموفق بود؛ ضبط جدید جدا ذخیره شد و ضبط اصلی دست‌نخورده است.", "Adding to the original recording failed; the new recording was saved separately and the original is untouched.")
                }
            }
            // Nothing was recorded, so the file was dropped: its job (only the attempt id) goes too.
            if (plan == null && saved == null) started?.let { runCatching { LibraryTranscriber.get(this).discardEmpty(it) } }
            if (plan == null) saved?.let { done ->
                runCatching { RecordingLibrary(this).get(done.id)?.let { PeakExtractor.store(this, it, RecorderHub.live.snapshot()) } }
                // A new recording: its text comes by itself (step 2). An edited one keeps its text as it was.
                runCatching { LibraryTranscriber.get(this).auto(done) }
            }
            stopOnline()
            val result = saved
            RecorderHub.publish { RecorderHub.State(lastSaved = result ?: it.lastSaved, notice = message) }
            shutDown()
        }, "mirza-recorder-stop").start()
    }

    private fun shutDown() {
        RecorderHub.session = null
        stopLiveText()
        stopOnline()
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        // Android took the service away: keep the file that is already on disk.
        stopLiveText()
        stopOnline()
        RecorderHub.session?.let { s ->
            runCatching { s.stop() }
            RecorderHub.session = null
            RecorderHub.publish { RecorderHub.State(notice = tr("ضبط به‌خاطر بسته‌شدن سرویس پایان یافت؛ فایل ذخیره است.", "The recording ended because the service was closed; the file is saved.")) }
        }
        release()
        super.onDestroy()
    }

    private fun enterForeground() {
        val n = notification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
    }

    /**
     * The recording's notification. It cannot be swiped away (and comes back if Android lets the user swipe it),
     * shows a running timer, has "مکث/ادامه" and tr("پایان", "Stop"), and shows on the lock screen too (without any text
     * of the meeting). A tap opens the recording page.
     */
    private fun notification(): Notification {
        val state = RecorderHub.state
        val paused = state.phase == RecorderHub.Phase.PAUSED
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, RecordActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), flags)
        fun action(code: Int, name: String) = PendingIntent.getService(this, code, Intent(this, RecorderService::class.java).setAction(name), flags)
        val kind = if (state.online) tr("صدای ویدیو", "Video audio") else tr("جلسه", "Meeting")
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.sol_mic)
            .setColor(MirzaTokens.record)
            .setContentTitle(if (paused) tr("ضبط $kind · مکث", "$kind recording · paused") else tr("در حال ضبط $kind", "Recording · $kind"))
            .setContentText(if (paused) tr("مکث در ${Dates.clock(state.elapsedMs)} · برای ادامه «ادامه» را بزنید", "Paused at ${Dates.clock(state.elapsedMs)} · tap “Resume” to continue") else tr("ضبط روی گوشی ذخیره می‌شود", "The recording is saved on the phone"))
            // A live timer while recording; Android counts it on its own from the start time.
            .setUsesChronometer(!paused)
            .setWhen(System.currentTimeMillis() - state.elapsedMs)
            .setShowWhen(!paused)
            .setContentIntent(open)
            .setDeleteIntent(action(3, ACTION_SHOW))
            .addAction(Notification.Action.Builder(null, if (paused) tr("ادامه", "Resume") else tr("مکث", "Pause"), action(2, if (paused) ACTION_RESUME else ACTION_PAUSE)).build())
            .addAction(Notification.Action.Builder(null, tr("پایان", "Stop"), action(1, ACTION_STOP)).build())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        // A channel's settings cannot change after it is made, so each change gets a new id. The first two were
        // "silent" (IMPORTANCE_LOW), which many phones keep out of the status bar: a running recording had no icon.
        OLD_CHANNEL_IDS.forEach { id -> runCatching { manager.deleteNotificationChannel(id) } }
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, tr("ضبط", "Recording"), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = tr("تا وقتی ضبطی در جریان است دیده می‌شود، حتی روی صفحه‌ی قفل", "Shown while a recording is running, even on the lock screen")
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(false)
                // Seen, never heard: no sound and no buzz when a recording starts.
                setSound(null, null)
                enableVibration(false)
            },
        )
    }

    private fun acquire() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "mirza-flow:recorder").apply {
            setReferenceCounted(false)
            acquire(MAX_HOLD_MS) // safety net so a leaked lock cannot drain the battery forever
        }
    }

    private fun release() {
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
    }

    companion object {
        const val ACTION_START = "app.getmirza.qalam.RECORDER_START"
        const val ACTION_PAUSE = "app.getmirza.qalam.RECORDER_PAUSE"
        const val ACTION_RESUME = "app.getmirza.qalam.RECORDER_RESUME"
        const val ACTION_STOP = "app.getmirza.qalam.RECORDER_STOP"
        const val ACTION_SHOW = "app.getmirza.qalam.RECORDER_SHOW"
        private const val EXTRA_TARGET = "edit_target"
        private const val EXTRA_AT_MS = "edit_at_ms"
        private const val EXTRA_OVERWRITE = "edit_overwrite"
        private const val EXTRA_ONLINE = "online"
        private val NOTE_NO_SHARE: String get() = tr("صدای برنامه گرفته نشد؛ ضبط فقط با میکروفون ادامه دارد.", "The app's sound wasn't captured; recording continues with the microphone only.")
        private val NOTE_SHARE_ENDED: String get() = tr("اشتراک صفحه قطع شد؛ ضبط با میکروفون ادامه دارد.", "Screen sharing stopped; recording continues with the microphone.")
        private val NOTE_SILENT: String get() = tr("صدای برنامه نمی‌آید؛ شاید آن برنامه اجازه‌ی ضبط صدایش را نمی‌دهد. ضبط با میکروفون ادامه دارد.", "No sound is coming from the app; it may not allow its sound to be recorded. Recording continues with the microphone.")
        private const val CHANNEL_ID = "recording_visible"
        private val OLD_CHANNEL_IDS = listOf("voice_recorder", "recording")
        private const val NOTIFICATION_ID = 2051
        private const val MAX_HOLD_MS = 12 * 60 * 60 * 1000L

        fun start(context: Context, edit: EditPlan? = null, online: Boolean = false) = send(context, ACTION_START, foreground = true) {
            if (online) putExtra(EXTRA_ONLINE, true)
            edit?.let { putExtra(EXTRA_TARGET, it.targetId); putExtra(EXTRA_AT_MS, it.atMs); putExtra(EXTRA_OVERWRITE, it.overwrite) }
        }
        fun pause(context: Context) = send(context, ACTION_PAUSE)
        fun resume(context: Context) = send(context, ACTION_RESUME)
        fun stop(context: Context) = send(context, ACTION_STOP)

        private fun send(context: Context, action: String, foreground: Boolean = false, extras: Intent.() -> Unit = {}) {
            val i = Intent(context, RecorderService::class.java).setAction(action).apply(extras)
            if (foreground) context.startForegroundService(i) else context.startService(i)
        }
    }
}
