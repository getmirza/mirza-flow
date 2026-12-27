package app.getmirza.qalam

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.provider.Settings
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build

/** What is recorded: people in the room (microphone), an online meeting (its sound + microphone), or a phone call. */
enum class RecordKind(val event: String) { IN_PERSON("in_person"), ONLINE("online"), CALL("call") }

/**
 * Starts recordings, from the record button in the menu or its "what to record?" sheet.
 * It asks for what is missing on the way (the microphone; the screen-share permission for an online meeting),
 * then opens the recording page, which starts the recording. The Activity forwards its permission and activity results.
 */
class RecordStarter(private val activity: Activity) {
    private val prefs = Prefs(activity)
    private val shareSteps = SystemAudioFlow()
    private var pending: RecordKind? = null
    private var pendingNotify: RecordKind? = null
    private var from = "menu"

    /** A recording can be made only on Android 10 or newer (the Opus encoder and the recordings folder). */
    val supported get() = Recorder.isSupported

    /** The record button: a tap starts an in-person recording, or goes back to the one running. */
    fun tap() {
        if (Recorder.isActive) return openRecordingPage(start = false)
        // A meeting or a call is going on: that is what the user wants to record, without holding the button
        // to find «جلسهٔ آنلاین» (owner, 1 Nov: it took long to find out the button must be held).
        when (CallState.kind(activity)) {
            // An internet call gives only the user's own voice, like a phone call: no screen-share question (5 Nov).
            CallState.Kind.MEETING -> start(RecordKind.CALL, "menu_meeting_running")
            CallState.Kind.PHONE_CALL -> start(RecordKind.CALL, "menu_call_running")
            CallState.Kind.NONE -> start(RecordKind.IN_PERSON, "menu")
        }
    }

    /** Holding the record button: choose what to record. While a recording runs, it just goes back to it. */
    fun hold() {
        if (Recorder.isActive) return openRecordingPage(start = false)
        prefs.recordHoldHints = HOLD_HINTS
        RecordChoices.show(
            activity,
            onInPerson = { start(RecordKind.IN_PERSON, "menu_hold") },
            onOnline = { start(RecordKind.ONLINE, "menu_hold") },
        )
    }

    /**
     * Holding the button shows nothing on screen (owner, 18 Nov: it was like a hidden trick), so the first few times
     * the app opens it says so above the button, until the user has held it once.
     */
    fun hintHold() {
        if (!supported || Recorder.isActive || prefs.recordHoldHints >= HOLD_HINTS) return
        prefs.recordHoldHints += 1
        Snack.show(activity, tr("برای ضبط صدای ویدیو یا وبینار، دکمه‌ی قرمز را نگه دارید", "To record a video's or webinar's sound, hold the red button"), long = true)
    }

    fun start(kind: RecordKind, from: String) {
        if (Recorder.isActive) return openRecordingPage(start = false)
        if (!supported) {
            MirzaDialog.show(activity, tr("ضبط در این گوشی", "Recording on this phone"), tr("ضبط جلسه به اندروید ۱۰ یا بالاتر نیاز دارد.", "Recording meetings needs Android 10 or later."), listOf(DialogButton(tr("باشه", "OK"), DialogButton.Style.PRIMARY)))
            return
        }
        this.from = from
        withNotifications(kind) { startChecked(kind) }
    }

    private fun startChecked(kind: RecordKind) {
        when (kind) {
            RecordKind.IN_PERSON -> withMicrophone(kind)
            // Without an accessibility service (owner, 26 Nov) Android gives a recorder only silence while a call or a
            // meeting app holds the microphone, so a recording here would be an empty file. Said instead of recording.
            RecordKind.CALL -> {
                Monitoring.event("record_blocked_call", mapOf("from" to from, "call" to CallState.kind(activity).name.lowercase()))
                MirzaDialog.show(
                    activity, tr("ضبط کنار تماس ممکن نیست", "Can't record next to a call"),
                    tr("وقتی تماس یا جلسه‌ی آنلاین در جریان است، اندروید میکروفون را فقط به برنامه‌ی تماس می‌دهد و ضبط میرزا قلم خالی می‌ماند. بعد از تماس ضبط کنید.", "While a call or online meeting is on, Android gives the microphone only to the call app and Mirza Qalam's recording stays empty. Record after the call."),
                    listOf(DialogButton(tr("باشه", "OK"), DialogButton.Style.PRIMARY)),
                )
            }
            RecordKind.ONLINE -> explainOnce(
                shown = prefs.onlineMeetingExplained, markShown = { prefs.onlineMeetingExplained = true },
                title = tr("ضبط صدای ویدیو", "Recording video audio"),
                message = tr("۱. اندروید یک پنجره نشان می‌دهد. «یک اپ» را بزنید و برنامه‌ای را که صدا پخش می‌کند (یوتیوب، وبینار…) انتخاب کنید.\n\n", "1. Android shows a window. Tap “A single app” and choose the app that plays the sound (YouTube, a webinar…).\n\n") +
                    tr("۲. میرزا فقط صدا را برمی‌دارد، نه تصویر صفحه را. صدای خود شما هم از میکروفون ضبط می‌شود.\n\n", "2. Mirza takes only the sound, not the picture on the screen. Your own voice is recorded from the microphone too.\n\n") +
                    tr("صدای طرف مقابل در تماس‌ها (میت، بله، واتس‌اپ) از این راه نمی‌آید؛ اندروید آن را به برنامه‌ها نمی‌دهد.", "The other side of calls (Meet, Bale, WhatsApp) doesn't come this way; Android doesn't give it to apps."),
            ) { beginShare() }
        }
    }

    // ---- The recording's notification ---------------------------------------------------------------

    /**
     * The notification is how a running recording is seen (and ended) from outside the app, so it is checked
     * before every recording, not only together with the microphone: a phone that gave the microphone to an
     * older version was never asked about notifications. A recording still starts without them.
     */
    private fun withNotifications(kind: RecordKind, go: () -> Unit) {
        if (notificationsOn()) return go()
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            pendingNotify = kind
            activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFY)
            return
        }
        explainNotifications(go)
    }

    /** Notifications are off in the phone's settings (or were refused): say what that means, once a day at most. */
    private fun explainNotifications(go: () -> Unit) {
        val now = System.currentTimeMillis()
        if (now - prefs.notificationsExplainedAt < DAY_MS) return go()
        prefs.notificationsExplainedAt = now
        Monitoring.event("notifications_off_explained")
        MirzaDialog.show(
            activity, tr("اعلان ضبط خاموش است", "Recording notifications are off"),
            tr("ضبط کار می‌کند، ولی وقتی از برنامه بیرون بروید در نوار اعلان گوشی دیده نمی‌شود و دکمه‌ی «پایان» آن‌جا نیست. برای دیدنش اعلان‌های میرزا قلم را روشن کنید.", "Recording works, but when you leave the app it isn't shown in the phone's notifications and the “Stop” button isn't there. To see it, turn on Mirza Qalam's notifications."),
            listOf(
                DialogButton(tr("بدون اعلان ضبط کن", "Record without notifications")) { go() },
                DialogButton(tr("روشن کردن", "Turn on"), DialogButton.Style.PRIMARY) { openNotificationSettings() },
            ),
        )
    }

    private fun openNotificationSettings() {
        runCatching {
            activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
        }.onFailure { Snack.show(activity, tr("صفحه‌ی تنظیمات باز نشد.", "The settings page didn't open.")) }
    }

    private fun notificationsOn() = activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    // ---- In person and phone call: the microphone is all that is needed ------------------------------

    private fun withMicrophone(kind: RecordKind) {
        if (hasMicrophone()) return open(kind)
        pending = kind
        activity.requestPermissions(permissionsToAsk(), REQ_MIC)
    }

    private fun open(kind: RecordKind) {
        Monitoring.event("record_start", mapOf("kind" to kind.event, "from" to from, "notifications" to notificationsOn(), "call" to CallState.kind(activity).name.lowercase()))
        openRecordingPage(start = true, online = kind == RecordKind.ONLINE, kind = kind)
    }

    private fun openRecordingPage(start: Boolean, online: Boolean = false, kind: RecordKind = RecordKind.IN_PERSON) {
        activity.startActivity(
            Intent(activity, RecordActivity::class.java)
                .putExtra(RecordActivity.EXTRA_START_NOW, start)
                .putExtra(RecordActivity.EXTRA_ONLINE, online)
                .putExtra(RecordActivity.EXTRA_KIND, kind.name),
        )
    }

    // ---- Online meeting: microphone, then Android's screen-share window (sound only) -----------------

    private fun beginShare() {
        SystemAudioHub.listener = shareListener
        perform(shareSteps.begin(hasMicrophone()))
    }

    /** Carries out the step [SystemAudioFlow] asked for; every refusal or failure ends with letting go of the share. */
    private fun perform(action: SystemAudioFlow.Action) {
        when (action) {
            SystemAudioFlow.Action.NONE, SystemAudioFlow.Action.START_SERVICE -> Unit
            SystemAudioFlow.Action.REQUEST_MIC -> {
                pending = RecordKind.ONLINE
                activity.requestPermissions(permissionsToAsk(), REQ_MIC)
            }
            SystemAudioFlow.Action.REQUEST_CONSENT -> {
                val manager = activity.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                runCatching { activity.startActivityForResult(manager!!.createScreenCaptureIntent(), REQ_SHARE) }
                    .onFailure { perform(shareSteps.onConsentResult(granted = false)) }
            }
            SystemAudioFlow.Action.START_RECORDING -> {
                shareSteps.reset()
                open(RecordKind.ONLINE)
            }
            SystemAudioFlow.Action.ABORT_MIC_DENIED -> {
                release()
                Snack.show(activity, tr("برای ضبط، اجازه‌ی میکروفون لازم است", "Recording needs microphone permission"))
            }
            SystemAudioFlow.Action.ABORT_CONSENT_DENIED -> {
                release()
                Snack.show(activity, tr("اجازه‌ی صدای گوشی داده نشد؛ برای ضبط فقط با میکروفون «جلسه‌ی حضوری» را بزنید", "Phone audio wasn't allowed; to record with the microphone only, choose “In-person meeting”"))
            }
            SystemAudioFlow.Action.ABORT_SERVICE_FAILED -> {
                release()
                Snack.show(activity, tr("گرفتن صدای جلسه شروع نشد؛ دوباره امتحان کنید", "Capturing the app's sound didn't start; try again"))
            }
            SystemAudioFlow.Action.NOTIFY_STOPPED -> Unit // the recording page says it itself
        }
    }

    private val shareListener = object : SystemAudioHub.Listener {
        override fun onServiceReady(ok: Boolean) = perform(shareSteps.onServiceReady(ok))
        override fun onProjectionStopped() = perform(shareSteps.onProjectionStopped())
    }

    private fun release() {
        shareSteps.reset()
        if (!Recorder.isActive) MeetingRecordingService.stop(activity)
    }

    // ---- Results forwarded by the Activity ----------------------------------------------------------

    fun onPermissionResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        if (requestCode == REQ_NOTIFY) {
            val kind = pendingNotify ?: return
            pendingNotify = null
            val on = notificationsOn()
            Monitoring.event(if (on) "permission_granted" else "permission_denied", mapOf("which" to "notifications"))
            if (on) startChecked(kind) else explainNotifications { startChecked(kind) }
            return
        }
        if (requestCode != REQ_MIC) return
        val i = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
        val granted = i >= 0 && results.getOrNull(i) == PackageManager.PERMISSION_GRANTED
        Monitoring.event(if (granted) "permission_granted" else "permission_denied", mapOf("which" to "microphone"))
        val kind = pending ?: return
        pending = null
        if (kind == RecordKind.ONLINE) return perform(shareSteps.onMicResult(granted))
        if (granted) open(kind) else Snack.show(activity, tr("برای ضبط، اجازه‌ی میکروفون لازم است", "Recording needs microphone permission"))
    }

    /** True when the result was ours. */
    fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_SHARE) return false
        val grant = data?.takeIf { resultCode == Activity.RESULT_OK }
        val action = shareSteps.onConsentResult(granted = grant != null)
        if (action == SystemAudioFlow.Action.START_SERVICE && grant != null) {
            runCatching { MeetingRecordingService.startWithProjection(activity, resultCode, grant) }
                .onFailure { perform(shareSteps.onServiceReady(ok = false)) }
        } else {
            perform(action)
        }
        return true
    }

    fun destroy() {
        if (SystemAudioHub.listener === shareListener) SystemAudioHub.listener = null
        if (shareSteps.phase != SystemAudioFlow.Phase.OFF && !Recorder.isActive) release()
    }

    // ---- Small helpers ------------------------------------------------------------------------------

    private fun hasMicrophone() = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The microphone; notifications were asked just before ([withNotifications]). */
    private fun permissionsToAsk(): Array<String> = arrayOf(Manifest.permission.RECORD_AUDIO)

    /** A short explanation the first time only, then [go]. */
    private fun explainOnce(shown: Boolean, markShown: () -> Unit, title: String, message: String, go: () -> Unit) {
        if (shown) return go()
        MirzaDialog.show(activity, title, message, listOf(
            DialogButton(tr("لغو", "Cancel")),
            DialogButton(tr("ادامه", "Continue"), DialogButton.Style.PRIMARY) { markShown(); go() },
        ))
    }

    companion object {
        const val HOLD_HINTS = 3
        const val REQ_MIC = 21
        const val REQ_SHARE = 22
        const val REQ_NOTIFY = 23
        private const val DAY_MS = 24 * 60 * 60 * 1000L
    }
}

/** Facts about recording that any screen may ask. */
object Recorder {
    val isSupported get() = OpusEncoder.isSupported
    val isActive get() = RecorderHub.state.phase != RecorderHub.Phase.IDLE
}
