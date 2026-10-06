package ir.getmirza.flow

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/** Persian keyboard with a hold-to-talk dictation key. */
class FlowKeyboardService : InputMethodService() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private lateinit var controller: DictationController
    private var mic: MicRecorder? = null

    private var statusView: TextView? = null
    private var micButton: Button? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        api = MirzaApi(prefs)
        controller = DictationController(
            ports = object : DictationPorts {
                override fun openSession(listener: RealtimeListener) =
                    api.openRealtime(MicRecorder.SAMPLE_RATE, listener)

                override fun startMic(onFrame: (ByteArray, Int) -> Unit): Boolean {
                    val recorder = MicRecorder(onFrame)
                    mic = recorder
                    return recorder.start()
                }

                override fun stopMic() {
                    mic?.stop()
                    mic = null
                }

                override fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit) {
                    io.execute { done(runCatching { api.cleanup(raw, taskUid).first }) }
                }

                override fun commit(text: String) {
                    currentInputConnection?.commitText(text, 1)
                }

                override fun post(block: () -> Unit) {
                    main.post(block)
                }
            },
            cleanupEnabled = { prefs.cleanupEnabled },
            onState = ::render,
        )
    }

    override fun onDestroy() {
        controller.cancel()
        io.shutdownNow()
        super.onDestroy()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        controller.cancel()
        super.onFinishInputView(finishingInput)
    }

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        return true
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onCreateInputView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.rgb(236, 239, 243))
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }

        root.addView(buildDictationBar())
        for (row in LETTER_ROWS) {
            root.addView(row(row.map { letterKey(it) }))
        }
        root.addView(
            row(
                listOf(
                    actionKey("🌐", 1.2f, "کیبورد بعدی") { switchKeyboard() },
                    actionKey("نیم‌فاصله", 1.6f, "نیم‌فاصله") { commit(ZWNJ) },
                    actionKey("فاصله", 4f, "فاصله") { commit(" ") },
                    actionKey("⌫", 1.4f, "پاک کردن", repeat = true) { deleteBack() },
                    actionKey("⏎", 1.4f, "ورود") { enter() },
                ),
            ),
        )
        render(controller.state)
        return root
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildDictationBar(): View {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(6))
        }
        val status = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.rgb(60, 64, 72))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.START
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val button = Button(this).apply {
            text = "🎙  نگه دارید و حرف بزنید"
            textSize = 15f
            isAllCaps = false
            contentDescription = "دیکته؛ نگه دارید و حرف بزنید"
            setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        startDictation()
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        controller.release()
                        v.performClick()
                        true
                    }
                    else -> false
                }
            }
            // TalkBack: double-tap toggles start/stop.
            setOnClickListener {
                if (controller.state is DictationState.Recording) controller.release()
            }
        }
        bar.addView(button, LinearLayout.LayoutParams(0, dp(52), 1.3f))
        bar.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(8)
        })
        statusView = status
        micButton = button
        return bar
    }

    private fun startDictation() {
        if (!api.auth.isSignedIn) {
            render(DictationState.Failed("ابتدا اپ «میرزا فلو» را باز کنید و وارد حساب میرزا شوید"))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            render(DictationState.Failed("اجازه‌ی میکروفون را در اپ «میرزا فلو» بدهید"))
            return
        }
        controller.press()
    }

    private fun render(state: DictationState) {
        val (label, recording) = when (state) {
            DictationState.Idle -> "" to false
            DictationState.Connecting -> "در حال اتصال…" to true
            is DictationState.Recording -> state.live.ifEmpty { "در حال شنیدن…" } to true
            is DictationState.Finishing -> state.live.ifEmpty { "در حال تکمیل…" } to false
            DictationState.Cleaning -> "در حال پاک‌نویس…" to false
            is DictationState.Failed -> state.message to false
        }
        statusView?.text = label
        statusView?.setTextColor(
            if (state is DictationState.Failed) Color.rgb(180, 35, 24) else Color.rgb(60, 64, 72),
        )
        micButton?.background = rounded(if (recording) Color.rgb(220, 53, 69) else Color.rgb(31, 111, 235))
        micButton?.setTextColor(Color.WHITE)
        micButton?.text = if (recording) "● در حال ضبط… رها کنید" else "🎙  نگه دارید و حرف بزنید"
    }

    private fun row(keys: List<View>) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        keys.forEach { addView(it) }
    }

    private fun letterKey(ch: String) = actionKey(ch, 1f, ch) { commit(ch) }

    @SuppressLint("ClickableViewAccessibility")
    private fun actionKey(
        label: String,
        weight: Float,
        description: String,
        repeat: Boolean = false,
        onPress: () -> Unit,
    ): View = TextView(this).apply {
        text = label
        textSize = if (label.length > 2) 13f else 20f
        gravity = Gravity.CENTER
        setTextColor(Color.rgb(28, 30, 34))
        background = rounded(Color.WHITE)
        contentDescription = description
        isClickable = true
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(0, dp(46), weight).apply {
            setMargins(dp(2), dp(3), dp(2), dp(3))
        }
        if (repeat) {
            val repeater = object : Runnable {
                override fun run() {
                    onPress()
                    main.postDelayed(this, 60)
                }
            }
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        onPress()
                        main.postDelayed(repeater, 400)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        main.removeCallbacks(repeater)
                        v.performClick()
                    }
                }
                true
            }
        } else {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onPress()
            }
        }
    }

    private fun commit(text: String) {
        currentInputConnection?.commitText(text, 1)
    }

    private fun deleteBack() {
        val ic = currentInputConnection ?: return
        if (ic.getSelectedText(0).isNullOrEmpty()) ic.deleteSurroundingText(1, 0)
        else ic.commitText("", 1)
    }

    private fun enter() {
        val ic = currentInputConnection ?: return
        val info = currentInputEditorInfo
        val action = info?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
        val noEnterAction = (info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0
        if (!noEnterAction && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED) {
            ic.performEditorAction(action)
        } else {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    private fun switchKeyboard() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (!switchToNextInputMethod(false)) switchToPreviousInputMethod()
        } else {
            @Suppress("DEPRECATION")
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                .showInputMethodPicker()
        }
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(8).toFloat()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val ZWNJ = "‌"
        private val LETTER_ROWS = listOf(
            "ض ص ث ق ف غ ع ه خ ح ج چ".split(" "),
            "ش س ی ب ل ا ت ن م ک گ".split(" "),
            "ظ ط ز ر ذ د پ و ژ ، ؟".split(" "),
        )
    }
}
