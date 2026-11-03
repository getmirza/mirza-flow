package app.getmirza.qalam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import app.getmirza.qalam.UiStyle.styleOutlined
import java.util.concurrent.Executors

/**
 * A field with the red microphone at its end: hold, speak, let go, and the text (cleaned, when cleanup is on) is
 * written into the field. The keyboard page uses it, and so does the first run (the «امتحان کنید» step), so a new
 * user sees dictation working before turning anything on.
 *
 * [from] names the place in the events. [onCommitted] hears every text that was written in.
 */
class TryDictation(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val from: String,
    private val askMicrophone: () -> Unit,
    private val hint: String = "میکروفون قرمز را نگه دارید و حرف بزنید…",
    /** The first run: one big microphone under the field (the thing to press), instead of a small one inside it. */
    private val bigMic: Boolean = false,
    private val onCommitted: (String) -> Unit = {},
) {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-try-$from") }
    val field = EditText(activity)
    private val status = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val micButton = FrameLayout(activity)
    private var mic: MicRecorder? = null
    private val controller: DictationController = buildController()

    val view: View = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        field.apply {
            styleOutlined()
            this.hint = this@TryDictation.hint
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            // Room at the end of the field for the small microphone.
            if (!bigMic) setPaddingRelative(paddingStart, paddingTop, activity.dp(56), paddingBottom)
        }
        val iconDp = if (bigMic) 36 else 22
        micButton.apply {
            background = UiStyle.oval(MirzaTokens.record)
            contentDescription = "نگه دارید و حرف بزنید"
            isClickable = true
            addView(IconView(activity, Icon.MIC, MirzaTokens.white).apply { isClickable = false }, FrameLayout.LayoutParams(activity.dp(iconDp), activity.dp(iconDp), Gravity.CENTER))
            setOnTouchListener(holdToTalk())
        }
        if (bigMic) {
            addView(field, LinearLayout.LayoutParams(MATCH, WRAP))
            addView(status.apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
            addView(micButton, LinearLayout.LayoutParams(activity.dp(BIG_MIC_DP), activity.dp(BIG_MIC_DP)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = activity.dp(16) })
            addView(activity.text("نگه دارید و حرف بزنید", MirzaTokens.Type.caption, MirzaTokens.textSecondary).apply { gravity = Gravity.CENTER },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        } else {
            addView(FrameLayout(activity).apply {
                addView(field, FrameLayout.LayoutParams(MATCH, WRAP))
                addView(micButton, FrameLayout.LayoutParams(activity.dp(40), activity.dp(40), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, activity.dp(8), activity.dp(8)) })
            })
            addView(status, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = activity.dp(8) })
        }
    }

    init {
        render(DictationState.Idle)
    }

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
    private fun holdToTalk() = object : View.OnTouchListener {
        private var downAt = 0L
        private var wasListening = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    downAt = System.currentTimeMillis()
                    wasListening = controller.state.let { it is DictationState.Recording || it is DictationState.Connecting || it is DictationState.AsyncRecording }
                    if (!wasListening) start()
                }
                MotionEvent.ACTION_UP -> {
                    val held = System.currentTimeMillis() - downAt >= HOLD_MS
                    if (wasListening || held) controller.release()
                    v.performClick()
                }
                MotionEvent.ACTION_CANCEL -> controller.release()
            }
            return true
        }
    }

    private fun start() {
        if (!api.auth.isSignedIn && !prefs.isOfflineModelDownloaded()) {
            Snack.show(activity, "برای دیکته وارد حساب میرزا شوید")
            return
        }
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            askMicrophone()
            return
        }
        Monitoring.event("dictation_start", mapOf("from" to from))
        controller.press()
    }

    private fun render(state: DictationState) {
        val s = studioStatus(state)
        status.text = if (state == DictationState.Idle) "" else s.label
        status.setTextColor(if (s.tone == Tone.ERROR) MirzaTokens.Accent.error else MirzaTokens.textSecondary)
        micButton.background = UiStyle.oval(if (s.recording) MirzaTokens.error.dark else MirzaTokens.record)
    }

    private fun buildController() = DictationController(
        ports = object : DictationPorts {
            override fun openSession(listener: RealtimeListener) =
                DictationEngines.open(activity, prefs, api, listener, MicRecorder.SAMPLE_RATE, detectDeviceLanguageHints(activity))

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

            override fun commit(text: String) {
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

            override fun transcribeAsync(audio: ByteArray, done: (Result<String>) -> Unit) {
                io.execute { done(runCatching { api.transcribeBatch(audio) }) }
            }
        },
        cleanupEnabled = { prefs.cleanupEnabled && !DictationEngines.lastWasOffline },
        onState = ::render,
    )

    companion object {
        private const val HOLD_MS = 400L
        private const val BIG_MIC_DP = 80
    }
}
