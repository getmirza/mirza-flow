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
    )

    @Volatile var state = State()
        private set
    internal var session: RecorderSession? = null
    /** The live-text connection of the recording in progress. */
    internal var liveFeed: LiveTextFeed? = null

    /** Loudness of the recording in progress, so a screen opened late still draws the whole timeline. */
    val live = LivePeaks()

    private val listeners = CopyOnWriteArraySet<(State) -> Unit>()

    fun addListener(l: (State) -> Unit) = listeners.add(l)
    fun removeListener(l: (State) -> Unit) = listeners.remove(l)

    internal fun publish(change: (State) -> State) {
        synchronized(this) { state = change(state) }
        listeners.forEach { it(state) }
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
        val library = RecordingLibrary(this)
        val session = RecorderSession(
            library,
            onProgress = { ms, level ->
                RecorderHub.live.add(ms, level)
                RecorderHub.publish { it.copy(elapsedMs = ms, level = level, micMeter = micNow, systemMeter = systemNow, systemNote = onlineNote(it.online, it.systemNote)) }
            },
            onFailed = { message -> finishWith(message) },
        )
        val plan = if (intent.hasExtra(EXTRA_TARGET)) EditPlan(intent.getLongExtra(EXTRA_TARGET, 0), intent.getLongExtra(EXTRA_AT_MS, 0), intent.getBooleanExtra(EXTRA_OVERWRITE, false)) else null
        try {
            val item = session.start()
            RecorderHub.session = session
            RecorderHub.publish { RecorderHub.State(RecorderHub.Phase.RECORDING, item, lastSaved = it.lastSaved, edit = plan) }
        } catch (e: Exception) {
            RecorderHub.publish { it.copy(notice = "ضبط شروع نشد؛ شاید برنامهٔ دیگری میکروفون را گرفته است.") }
            shutDown()
            return
        }
        // The recording is running. Whatever goes wrong in the extras below must never end it.
        if (intent.getBooleanExtra(EXTRA_ONLINE, false) && plan == null) {
            runCatching { startOnline(session) }.onFailure {
                RecorderHub.publish { s -> s.copy(online = true, systemNote = NOTE_NO_SHARE) }
            }
        }
        runCatching { startLiveText(session, plan) }.onFailure {
            RecorderHub.publish { s -> s.copy(liveNote = "متن زنده شروع نشد؛ ضبط ادامه دارد.") }
        }
    }

    /**
     * Starts the draft of the words for the recording page. It is skipped, with a note the page shows,
     * when it is switched off or the user is signed out, and for a clip that will be joined to another recording.
     * Nothing in here can stop or slow the recording: the draft only reads copies of the audio.
     */
    private fun startLiveText(session: RecorderSession, plan: EditPlan?) {
        if (plan != null) return
        val prefs = Prefs(this)
        if (!prefs.liveTextWhileRecording) {
            RecorderHub.publish { it.copy(liveNote = "متن زنده خاموش است؛ از صفحهٔ حساب روشنش کنید.") }
            return
        }
        val api = MirzaApi(prefs)
        if (!api.auth.isSignedIn) {
            RecorderHub.publish { it.copy(liveNote = "برای متن زنده وارد حساب میرزا شوید.") }
            return
        }
        val feed = LiveTextFeed(api, detectDeviceLanguageHints(this)) { text, note ->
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
        updateNotification()
    }

    private fun resume() {
        val s = RecorderHub.session ?: return
        if (s.resume()) {
            onlineSource?.flush()
            RecorderHub.publish { it.copy(phase = RecorderHub.Phase.RECORDING) }
            updateNotification()
        } else {
            RecorderHub.publish { it.copy(notice = "میکروفون در دسترس نیست؛ ضبط متوقف مانده است.") }
        }
    }

    private fun stop() = finishWith(null)

    /** Saves what was recorded and shuts the service down; [notice] explains an unplanned end. */
    private fun finishWith(notice: String?) {
        val s = RecorderHub.session ?: return
        val plan = RecorderHub.state.edit
        if (notice != null) Report.problem("recorder_ended_early", notice)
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
                    message = "افزودن به ضبط اصلی ناموفق بود؛ ضبط جدید جدا ذخیره شد و ضبط اصلی دست‌نخورده است."
                }
            }
            if (plan == null) saved?.let { done -> runCatching { RecordingLibrary(this).get(done.id)?.let { PeakExtractor.store(this, it, RecorderHub.live.snapshot()) } } }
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
            RecorderHub.publish { RecorderHub.State(notice = "ضبط به‌خاطر بسته‌شدن سرویس پایان یافت؛ فایل ذخیره است.") }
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

    private fun notification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, RecorderActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val paused = RecorderHub.state.phase == RecorderHub.Phase.PAUSED
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RecorderService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(if (paused) "⏸ ضبط متوقف است" else "🔴 در حال ضبط…")
            .setContentText("برای بازکردن ضبط‌کننده ضربه بزنید")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "پایان و ذخیره", stop).build())
            .setOngoing(true)
            .build()
    }

    private fun createChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "ضبط صدا", NotificationManager.IMPORTANCE_LOW),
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
        private const val EXTRA_TARGET = "edit_target"
        private const val EXTRA_AT_MS = "edit_at_ms"
        private const val EXTRA_OVERWRITE = "edit_overwrite"
        private const val EXTRA_ONLINE = "online"
        private const val NOTE_NO_SHARE = "صدای جلسه گرفته نشد؛ ضبط فقط با میکروفون ادامه دارد."
        private const val NOTE_SHARE_ENDED = "اشتراک صفحه قطع شد؛ ضبط با میکروفون ادامه دارد."
        private const val NOTE_SILENT = "صدای جلسه نمی‌آید. بلندگوی تماس را روشن کنید تا میرزا صدای طرف مقابل را از میکروفون بگیرد؛ ضبط ادامه دارد."
        private const val CHANNEL_ID = "voice_recorder"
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
