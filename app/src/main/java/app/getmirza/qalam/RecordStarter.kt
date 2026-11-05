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
            CallState.Kind.MEETING -> start(RecordKind.ONLINE, "menu_meeting_running")
            CallState.Kind.PHONE_CALL -> start(RecordKind.CALL, "menu_call_running")
            CallState.Kind.NONE -> start(RecordKind.IN_PERSON, "menu")
        }
    }

    /** Holding the record button: choose what to record. While a recording runs, it just goes back to it. */
    fun hold() {
        if (Recorder.isActive) return openRecordingPage(start = false)
        RecordChoices.show(
            activity,
            onInPerson = { start(RecordKind.IN_PERSON, "menu_hold") },
            onOnline = { start(RecordKind.ONLINE, "menu_hold") },
            onCall = { start(RecordKind.CALL, "menu_hold") },
        )
    }

    fun start(kind: RecordKind, from: String) {
        if (Recorder.isActive) return openRecordingPage(start = false)
        if (!supported) {
            MirzaDialog.show(activity, "ضبط در این گوشی", "ضبط جلسه به اندروید ۱۰ یا بالاتر نیاز دارد. دیکته با حباب و کیبرد در این گوشی کار می‌کند.", listOf(DialogButton("باشه", DialogButton.Style.PRIMARY)))
            return
        }
        this.from = from
        withNotifications(kind) { startKind(kind) }
    }

    private fun startKind(kind: RecordKind) {
        if (kind != RecordKind.IN_PERSON && !FlowAccessibilityService.isEnabled(activity)) return explainAccessibility(kind)
        startChecked(kind)
    }

    /**
     * Android gives the microphone to the meeting or call app and silence to everyone else, except apps whose
     * accessibility service is on ([CallState]). Without it, a meeting recording would be an empty file, so this is
     * said before every such recording until it is on; the user may still go on without it.
     */
    private fun explainAccessibility(kind: RecordKind) {
        Monitoring.event("accessibility_needed", mapOf("kind" to kind.event, "call" to CallState.active(activity)))
        MirzaDialog.show(
            activity, "یک کار برای ضبط کنار جلسه",
            "وقتی جلسهٔ آنلاین یا تماس در جریان است، اندروید میکروفون را فقط به برنامهٔ جلسه می‌دهد و ضبط بقیهٔ برنامه‌ها بی‌صدا می‌شود؛ مگر برنامه‌ای که «دسترس‌پذیری» آن روشن باشد.\n\n" +
                "در صفحهٔ بعد «میرزا قلم» را روشن کنید و برگردید. همین دسترسی حباب دیکته را هم کار می‌اندازد. محتوای صفحه با آن ذخیره یا فرستاده نمی‌شود.\n\n" +
                "صدای طرف مقابل از بلندگوی گوشی به میکروفون می‌رسد؛ بلندگو را روشن بگذارید.",
            listOf(
                DialogButton("بدون آن ضبط کن") { startChecked(kind) },
                DialogButton("روشن کردن", DialogButton.Style.PRIMARY) { CallState.openAccessibilitySettings(activity) },
            ),
        )
    }

    private fun startChecked(kind: RecordKind) {
        when (kind) {
            RecordKind.IN_PERSON -> withMicrophone(kind)
            RecordKind.CALL -> explainOnce(
                shown = prefs.callExplained, markShown = { prefs.callExplained = true },
                title = "ضبط تماس تلفنی",
                message = "اندروید صدای تماس را به برنامه‌ها نمی‌دهد. بلندگوی گوشی را روشن کنید تا صدای طرف مقابل هم از میکروفون ضبط شود.",
            ) { withMicrophone(kind) }
            RecordKind.ONLINE -> explainOnce(
                shown = prefs.onlineMeetingExplained, markShown = { prefs.onlineMeetingExplained = true },
                title = "ضبط جلسهٔ آنلاین",
                // Honest since 0.15.1 (owner, 4–5 Nov; docs/MEETING_RECORDING_FINDINGS_2026-11.md): Android never gives
                // an app the other side of an internet call; it reaches us only from the loudspeaker.
                message = "صدای خود شما همیشه ضبط می‌شود.\n\n" +
                    "صدای طرف مقابل در تماس‌های اینترنتی (میت، بله، واتس‌اپ): اندروید آن را مستقیم به هیچ برنامه‌ای نمی‌دهد. " +
                    "بلندگوی گوشی را روشن کنید تا از میکروفون ضبط شود؛ ممکن است کم‌صداتر باشد.\n\n" +
                    "در طول تماس حباب قرمز «در حال ضبط» روی صفحه می‌ماند تا اندروید میکروفون را از میرزا نگیرد.\n\n" +
                    "برای ویدیو و وبینار (مثل یوتیوب): در پنجرهٔ بعد «یک اپ» را بزنید و همان اپ را انتخاب کنید تا صدایش مستقیم ضبط شود. میرزا فقط صدا را برمی‌دارد، نه تصویر را.",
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
            activity, "اعلان ضبط خاموش است",
            "ضبط کار می‌کند، ولی وقتی از برنامه بیرون بروید در نوار اعلان گوشی دیده نمی‌شود و دکمهٔ «پایان» آن‌جا نیست. برای دیدنش اعلان‌های میرزا قلم را روشن کنید.",
            listOf(
                DialogButton("بدون اعلان ضبط کن") { go() },
                DialogButton("روشن کردن", DialogButton.Style.PRIMARY) { openNotificationSettings() },
            ),
        )
    }

    private fun openNotificationSettings() {
        runCatching {
            activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
        }.onFailure { Snack.show(activity, "صفحهٔ تنظیمات باز نشد.") }
    }

    private fun notificationsOn() = activity.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    // ---- In person and phone call: the microphone is all that is needed ------------------------------

    private fun withMicrophone(kind: RecordKind) {
        if (hasMicrophone()) return open(kind)
        pending = kind
        activity.requestPermissions(permissionsToAsk(), REQ_MIC)
    }

    private fun open(kind: RecordKind) {
        Monitoring.event("record_start", mapOf("kind" to kind.event, "from" to from, "notifications" to notificationsOn(), "call" to CallState.kind(activity).name.lowercase(), "accessibility" to FlowAccessibilityService.isEnabled(activity)))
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
                Snack.show(activity, "برای ضبط، اجازهٔ میکروفون لازم است")
            }
            SystemAudioFlow.Action.ABORT_CONSENT_DENIED -> {
                release()
                Snack.show(activity, "اجازهٔ صدای گوشی داده نشد؛ برای ضبط فقط با میکروفون «جلسهٔ حضوری» را بزنید")
            }
            SystemAudioFlow.Action.ABORT_SERVICE_FAILED -> {
                release()
                Snack.show(activity, "گرفتن صدای جلسه شروع نشد؛ دوباره امتحان کنید")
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
            if (on) startKind(kind) else explainNotifications { startKind(kind) }
            return
        }
        if (requestCode != REQ_MIC) return
        val i = permissions.indexOf(Manifest.permission.RECORD_AUDIO)
        val granted = i >= 0 && results.getOrNull(i) == PackageManager.PERMISSION_GRANTED
        Monitoring.event(if (granted) "permission_granted" else "permission_denied", mapOf("which" to "microphone"))
        val kind = pending ?: return
        pending = null
        if (kind == RecordKind.ONLINE) return perform(shareSteps.onMicResult(granted))
        if (granted) open(kind) else Snack.show(activity, "برای ضبط، اجازهٔ میکروفون لازم است")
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
            DialogButton("لغو"),
            DialogButton("ادامه", DialogButton.Style.PRIMARY) { markShown(); go() },
        ))
    }

    companion object {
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
