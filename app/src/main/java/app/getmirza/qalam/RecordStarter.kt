package app.getmirza.qalam

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build

/** What is recorded: people in the room (microphone), an online meeting (its sound + microphone), or a phone call. */
enum class RecordKind(val event: String) { IN_PERSON("in_person"), ONLINE("online"), CALL("call") }

/**
 * Starts recordings, from the record button in the menu, its "what to record?" sheet, or the call offer next to the bubble.
 * It asks for what is missing on the way (the microphone; the screen-share permission for an online meeting),
 * then opens the recording page, which starts the recording. The Activity forwards its permission and activity results.
 */
class RecordStarter(private val activity: Activity) {
    private val prefs = Prefs(activity)
    private val shareSteps = SystemAudioFlow()
    private var pending: RecordKind? = null
    private var from = "menu"

    /** A recording can be made only on Android 10 or newer (the Opus encoder and the recordings folder). */
    val supported get() = Recorder.isSupported

    /** The record button: a tap starts an in-person recording, or goes back to the one running. */
    fun tap() {
        if (Recorder.isActive) return openRecordingPage(start = false)
        start(RecordKind.IN_PERSON, "menu")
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
                message = "۱. اندروید یک پنجره نشان می‌دهد. «یک اپ» را بزنید و اپ جلسه (میت، بله، اسکای‌روم…) را انتخاب کنید.\n\n" +
                    "۲. میرزا فقط صدا را برمی‌دارد، نه تصویر صفحه را.\n\n" +
                    "۳. صدای خودتان همیشه از میکروفون ضبط می‌شود.\n\n" +
                    "بعضی اپ‌ها صدای تماس را قفل می‌کنند. اگر صدا نیامد، میرزا خودش می‌گوید بلندگو را روشن کنید.",
            ) { beginShare() }
        }
    }

    // ---- In person and phone call: the microphone is all that is needed ------------------------------

    private fun withMicrophone(kind: RecordKind) {
        if (hasMicrophone()) return open(kind)
        pending = kind
        activity.requestPermissions(permissionsToAsk(), REQ_MIC)
    }

    private fun open(kind: RecordKind) {
        Monitoring.event("record_start", mapOf("kind" to kind.event, "from" to from))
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

    /** The microphone, and on Android 13+ also notifications (so the recording notification with its stop button shows). */
    private fun permissionsToAsk(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
        else arrayOf(Manifest.permission.RECORD_AUDIO)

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
    }
}

/** Facts about recording that any screen may ask. */
object Recorder {
    val isSupported get() = OpusEncoder.isSupported
    val isActive get() = RecorderHub.state.phase != RecorderHub.Phase.IDLE
}
