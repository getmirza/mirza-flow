package app.getmirza.qalam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import java.util.concurrent.Executors

/**
 * Dictation into one of the app's own text fields, at the cursor: hold the microphone, speak, let go; the text
 * (cleaned, when cleanup is on) goes where the cursor is. The «امتحان کنید» box and the editor's microphone both use
 * it, with the same rules as the bubble and the keyboard.
 *
 * [from] names the place in the events; [onState] hears every state (to colour the button and show the status);
 * [onCommitted] hears every text written in.
 */
class FieldDictation(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val field: EditText,
    private val from: String,
    private val askMicrophone: () -> Unit,
    private val onState: (DictationState) -> Unit = {},
    private val onCommitted: (String) -> Unit = {},
) {
    private val main = Handler(Looper.getMainLooper())
    // Parallel: an upload given up at its deadline must not hold up the next dictation.
    private val io = Executors.newCachedThreadPool { Thread(it, "mirza-dictation-$from") }
    private var mic: MicRecorder? = null
    private val controller: DictationController = buildController()

    val state: DictationState get() = controller.state

    fun cancel() = controller.cancel()

    fun destroy() {
        controller.cancel()
        io.shutdownNow()
    }

    /**
     * Hold to talk, release to insert. A short tap keeps listening until the next tap
     * (the same rule as the bubble and the keyboard).
     */
    @SuppressLint("ClickableViewAccessibility")
    fun holdToTalk(): View.OnTouchListener = object : View.OnTouchListener {
        private var downAt = 0L
        private var wasListening = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    downAt = System.currentTimeMillis()
                    controller.fingerHeld = true // a held button is never ended by silence (card 141)
                    wasListening = controller.state.let { it is DictationState.Recording || it is DictationState.Connecting || it is DictationState.AsyncRecording }
                    if (!wasListening) start()
                }
                MotionEvent.ACTION_UP -> {
                    controller.fingerHeld = false
                    val held = System.currentTimeMillis() - downAt >= HOLD_MS
                    if (wasListening || held) controller.release()
                    v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> { controller.fingerHeld = false; controller.release() }
            }
            return true
        }
    }

    private fun start() {
        if (!api.auth.isSignedIn && !prefs.isOfflineModelDownloaded()) {
            Snack.show(activity, tr("برای دیکته وارد حساب میرزا شوید", "Sign in to Mirza to dictate"))
            return
        }
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMicrophone()
            return
        }
        Monitoring.event("dictation_start", mapOf("from" to from))
        controller.press()
    }

    private fun buildController() = DictationController(
        ports = object : DictationPorts {
            override fun openSession(listener: RealtimeListener, attemptId: String) =
                DictationEngines.open(activity, prefs, api, listener, MicRecorder.SAMPLE_RATE, detectDeviceLanguageHints(activity), attemptId)

            override fun startMic(onFrame: (ByteArray, Int) -> Unit, onError: (Throwable) -> Unit): Boolean {
                val recorder = MicRecorder(onError = onError, onFrame = onFrame)
                mic = recorder
                return recorder.start()
            }

            override fun stopMic() {
                mic?.stop()
                mic = null
            }

            override fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit) {
                io.execute { done(runCatching { api.cleanup(raw, taskUid, prefs.cleanupMode).first }) }
            }

            override fun timing(data: Map<String, Any?>) = api.logTelemetry("dictation_timing", data)
            override fun notice(message: String) = Snack.show(activity, message, long = true)

            override fun commit(text: String) {
                RecentDictations.add(activity, text)
                // Same joining rule as in other apps: one space between dictations, none before punctuation.
                val s = spliceDictation(field.text.toString(), field.selectionStart, field.selectionEnd, text)
                field.setText(s.text)
                field.setSelection(s.cursor.coerceIn(0, s.text.length))
                runCatching { onCommitted(text) }
            }

            override fun post(block: () -> Unit) {
                main.post(block)
            }

            override fun postDelayed(delayMs: Long, block: () -> Unit) {
                main.postDelayed(block, delayMs)
            }

            override fun onPhoneByChoice() = prefs.useOfflineModel

            override fun linkPoor(why: String) = api.livePoor(why)
            override fun linkWays() = api.wayCount

            override fun transcribeAsync(audio: ByteArray, attemptId: String, warmMs: Long, done: (Result<String>) -> Unit) {
                io.execute { done(runCatching { api.transcribeWhole(audio, maxWaitMs = BATCH_WAIT_MS, attemptId = attemptId, warmMs = warmMs) { own -> DictationEngines.phoneText(activity, own)?.first } }) }
            }
        },
        cleanupEnabled = { prefs.cleanupEnabled && !DictationEngines.lastWasOffline },
        onState = { s -> onState(s) },
    )

    companion object {
        private const val HOLD_MS = 400L
    }
}
