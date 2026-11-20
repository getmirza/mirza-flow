package app.getmirza.qalam

import app.getmirza.dictation.R
import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.util.concurrent.Executors

/** Persian keyboard with a tap-to-toggle dictation key. */
class FlowKeyboardService : InputMethodService() {
    private val main = Handler(Looper.getMainLooper())
    // Parallel: an upload given up at its deadline must not hold up the next dictation.
    private val io = Executors.newCachedThreadPool()
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private lateinit var controller: DictationController
    private var mic: MicRecorder? = null

    private var statusView: TextView? = null
    private var micButton: ImageView? = null
    private var theme = KeyboardTheme.LIGHT
    private var keyboardRoot: View? = null

    override fun onCreate() {
        super.onCreate()
        AppLanguage.applyTo(this)
        prefs = Prefs(this)
        api = MirzaApi(prefs)
        controller = DictationController(
            ports = object : DictationPorts {
                override fun openSession(listener: RealtimeListener, attemptId: String) =
                    DictationEngines.open(this@FlowKeyboardService, prefs, api, listener, MicRecorder.SAMPLE_RATE, detectDeviceLanguageHints(this@FlowKeyboardService), attemptId)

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
                override fun notice(message: String) = Snack.show(this@FlowKeyboardService, message, long = true)

                override fun commit(text: String) {
                    val field = currentInputEditorInfo
                    if (field == null || !RecentDictations.isPrivateField(field.inputType, field.imeOptions)) {
                        RecentDictations.add(this@FlowKeyboardService, text)
                    }
                    currentInputConnection?.commitText(text, 1)
                    FirstDictation.count(prefs, "keyboard")
                }

                override fun post(block: () -> Unit) {
                    main.post(block)
                }

                override fun postDelayed(delayMs: Long, block: () -> Unit) {
                    main.postDelayed(block, delayMs)
                }

                override fun transcribeAsync(audio: ByteArray, attemptId: String, done: (Result<String>) -> Unit) {
                    io.execute { done(runCatching { api.transcribeBatch(audio, maxWaitMs = BATCH_WAIT_MS, attemptId = attemptId) }) }
                }
            },
            cleanupEnabled = { prefs.cleanupEnabled && !DictationEngines.lastWasOffline },
            onState = ::render,
            spoolStore = DictationRecovery.spoolStore(this),
            // Speech that did not become text now: sent again by itself once there is internet.
            onAudioKept = { DictationRecoveryWorker.enqueue(this) },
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

    override fun onConfigureWindow(win: Window, isFullscreen: Boolean, isCandidatesOnly: Boolean) {
        super.onConfigureWindow(win, isFullscreen, isCandidatesOnly)
        // Keep the window inside the system bounds so the system navigation bar
        // (hide-keyboard arrow, IME switcher) renders below the input view, not under it.
        win.clearFlags(WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
        win.navigationBarColor = resolveTheme().background
    }

    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        keyboardRoot?.let { root ->
            val loc = IntArray(2)
            root.getLocationInWindow(loc)
            outInsets.contentTopInsets = loc[1]
            outInsets.visibleTopInsets = loc[1]
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Day/night flipped while the keyboard exists: rebuild with the new palette.
        setInputView(onCreateInputView())
    }

    private fun resolveTheme() = if (
        (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    ) KeyboardTheme.DARK else KeyboardTheme.LIGHT

    override fun onCreateInputView(): View {
        theme = resolveTheme()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = appLayoutDirection
            background = GradientDrawable().apply {
                setColor(theme.background)
                val r = dp(24).toFloat()
                cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            }
            setPadding(dp(20), dp(16), dp(20), dp(BOTTOM_PAD_DP))
        }
        // The system draws its navigation bar below this view; pad by exactly its inset, once.
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val nav = insets.getInsets(
                WindowInsetsCompat.Type.navigationBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            v.setPadding(dp(20) + nav.left, dp(16), dp(20) + nav.right, dp(BOTTOM_PAD_DP) + nav.bottom)
            insets
        }

        // 1. Subtle status / live transcript line.
        val status = TextView(this).apply {
            textSize = 14f
            setTextColor(theme.statusText)
            gravity = Gravity.CENTER
            minLines = STATUS_LINES
            maxLines = STATUS_LINES
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        root.addView(status, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(12) })
        statusView = status

        // 2. Hero row. Forced LTR so the globe is physically left and backspace right;
        // three equal-weight cells keep the FAB at the exact horizontal center.
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
        }
        val fab = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setColorFilter(android.graphics.Color.WHITE) // the Solar icons are drawn black; the microphone sits on a coloured circle
            isClickable = true
            isFocusable = true
            elevation = dp(4).toFloat()
            layoutParams = ViewGroup.LayoutParams(dp(FAB_DP), dp(FAB_DP))
            // Hold to talk, let go to write; a short tap keeps listening until the next tap (as the bubble and the
            // app's own microphones do). The first run teaches the hold (owner, 3 Nov).
            setOnTouchListener(holdToTalk())
            // TalkBack's double tap comes here: it toggles, as a tap always did.
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                when (controller.state) {
                    DictationState.Connecting, is DictationState.Recording, is DictationState.AsyncRecording -> controller.release()
                    DictationState.Idle, is DictationState.Failed -> startDictation()
                    else -> controller.cancelProcessing() // finishing / cleaning: the button is "cancel"
                }
            }
        }
        val comma = textKey("،", tr("ویرگول", "Comma"), dp(SIDE_DP), dp(SIDE_DP)).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                commit("،")
            }
        }
        val backspace = sideButton(R.drawable.sol_backspace, tr("پاک کردن", "Delete")).also(::attachRepeatDelete)
        hero.addView(cell(comma, Gravity.CENTER_VERTICAL or Gravity.START), cellParams())
        hero.addView(cell(fab, Gravity.CENTER), cellParams())
        hero.addView(cell(backspace, Gravity.CENTER_VERTICAL or Gravity.END), cellParams())
        root.addView(hero, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(FAB_DP + 8),
        ))
        micButton = fab

        // 3. Bottom row (forced LTR): switch keyboard | wide space | enter.
        val globe = sideButton(R.drawable.sol_globe, tr("تغییر کیبورد", "Switch keyboard")).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                switchKeyboard()
            }
        }
        val space = textKey(tr("فاصله", "Space"), tr("فاصله", "Space"), 0, dp(KEY_H_DP), dp(22).toFloat()).apply {
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                commit(" ")
            }
        }
        val enter = sideButton(R.drawable.sol_enter, tr("اینتر", "Enter")).apply {
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                enter()
            }
        }
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            gravity = Gravity.CENTER_VERTICAL
            addView(globe)
            addView(space, LinearLayout.LayoutParams(0, dp(KEY_H_DP), 1f).apply {
                leftMargin = dp(12)
                rightMargin = dp(12)
            })
            addView(enter)
        }
        root.addView(bottom, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(16) })

        render(controller.state)
        keyboardRoot = root
        return root
    }

    private fun cell(child: View, gravity: Int) = FrameLayout(this).apply {
        addView(child, FrameLayout.LayoutParams(child.layoutParams).apply { this.gravity = gravity })
    }

    private fun cellParams() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)

    private fun sideButton(icon: Int, description: String) = ImageView(this).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.CENTER
        background = keyBackground(dp(SIDE_DP) / 2f)
        contentDescription = description
        isClickable = true
        isFocusable = true
        layoutParams = ViewGroup.LayoutParams(dp(SIDE_DP), dp(SIDE_DP))
        setColorFilter(theme.keyText)
    }

    private fun textKey(label: String, description: String, width: Int, height: Int, radius: Float = height / 2f) =
        TextView(this).apply {
            text = label
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(theme.keyText)
            background = keyBackground(radius)
            contentDescription = description
            isClickable = true
            isFocusable = true
            layoutParams = ViewGroup.LayoutParams(width, height)
        }

    private fun keyBackground(radius: Float) = GradientDrawable().apply {
        setColor(theme.key)
        setStroke(dp(1), theme.keyBorder)
        cornerRadius = radius
    }

    /** Delete once on press; held: characters at a growing pace, then word by word ([DeleteHold]). */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachRepeatDelete(view: View) {
        var hold = DeleteHold()
        val repeater = object : Runnable {
            override fun run() {
                val step = hold.next()
                if (step.unit == DeleteHold.Unit.WORD) deleteWord() else deleteBack()
                main.postDelayed(this, step.delayMs)
            }
        }
        view.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    hold = DeleteHold()
                    deleteBack()
                    main.postDelayed(repeater, DeleteHold.FIRST_REPEAT_MS)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(repeater)
                    if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                }
            }
            true
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun holdToTalk() = object : View.OnTouchListener {
        private var downAt = 0L
        private var wasListening = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    downAt = e.eventTime
                    wasListening = controller.state.let { it is DictationState.Recording || it is DictationState.Connecting || it is DictationState.AsyncRecording }
                    when {
                        wasListening -> Unit
                        controller.state == DictationState.Idle || controller.state is DictationState.Failed -> startDictation()
                        else -> { wasListening = true; controller.cancelProcessing() } // finishing or cleaning: cancel
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val held = e.eventTime - downAt >= HOLD_MS
                    val listening = controller.state.let { it is DictationState.Recording || it is DictationState.Connecting || it is DictationState.AsyncRecording }
                    if (listening && (wasListening || held)) controller.release()
                }
                MotionEvent.ACTION_CANCEL -> if (!wasListening) controller.release()
            }
            return true
        }
    }

    private fun startDictation() {
        // Offline needs no account: the engine on the phone is enough (card #43).
        if (!api.auth.isSignedIn && !prefs.isOfflineModelDownloaded()) {
            render(DictationState.Failed(tr("ابتدا اپ «میرزا قلم» را باز کنید و وارد حساب میرزا شوید", "First open the Mirza app and sign in to Mirza")))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            render(DictationState.Failed(tr("اجازه‌ی میکروفون را در اپ «میرزا قلم» بدهید", "Allow the microphone in the Mirza app")))
            return
        }
        controller.press()
    }

    private fun render(state: DictationState) {
        val (label, recording) = when (state) {
            DictationState.Idle -> "" to false
            DictationState.Connecting -> tr("در حال اتصال…", "Connecting…") to true
            is DictationState.Recording -> state.live.ifEmpty { tr("در حال شنیدن…", "Listening…") } to true
            is DictationState.AsyncRecording -> state.message to true
            is DictationState.Finishing -> state.live.ifEmpty { tr("در حال تکمیل…", "Finishing…") } to false
            DictationState.Cleaning -> tr("در حال پاک‌نویس…", "Cleaning up…") to false
            is DictationState.Failed -> state.message to false
        }
        statusView?.showTail(label, STATUS_LINES)
        statusView?.setTextColor(
            if (state is DictationState.Failed) theme.error else theme.statusText,
        )
        // While the text is being prepared the button cancels it: grey, a cross, "cancel" (owner, 2026-11-20).
        val processing = state is DictationState.Finishing || state == DictationState.Cleaning
        micButton?.apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(when { processing -> PROCESSING_GREY; recording -> RECORDING_RED; else -> MIRZA_CYAN })
            }
            setImageResource(when { processing -> R.drawable.sol_close; recording -> R.drawable.sol_stop; else -> R.drawable.sol_mic })
            contentDescription = when { processing -> CANCEL_LABEL; recording -> RECORDING_LABEL; else -> IDLE_LABEL }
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

    /** The word before the cursor, with the spaces after it; a selection goes first, as with one character. */
    private fun deleteWord() {
        val ic = currentInputConnection ?: return
        if (!ic.getSelectedText(0).isNullOrEmpty()) { ic.commitText("", 1); return }
        val n = DeleteHold.wordLength(ic.getTextBeforeCursor(WORD_LOOKBACK, 0) ?: return)
        if (n > 0) ic.deleteSurroundingText(n, 0)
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
        val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        // Open the native system keyboard picker so user can explicitly pick Samsung / Gboard / etc.
        imm.showInputMethodPicker()
    }

    private fun rounded(color: Int, radiusDp: Int = 8) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private enum class KeyboardTheme(
        val background: Int,
        val key: Int,
        val keyBorder: Int,
        val keyText: Int,
        val statusText: Int,
        val error: Int,
    ) {
        LIGHT(
            MirzaTokens.grey100, MirzaTokens.white, MirzaTokens.grey300, MirzaTokens.grey800,
            MirzaTokens.grey600, MirzaTokens.error.dark,
        ),
        DARK(
            MirzaTokens.grey900, MirzaTokens.grey800, MirzaTokens.grey700, MirzaTokens.white,
            MirzaTokens.grey50, MirzaTokens.error.light,
        ),
    }

    companion object {
        private val MIRZA_CYAN = MirzaTokens.primary.main // idle dictate button (name kept; colour is the web primary)
        private val RECORDING_RED = MirzaTokens.error.main
        private val PROCESSING_GREY = MirzaTokens.grey500
        /** Live text shows this many lines; earlier ones scroll up and out as the sentence grows. */
        private const val STATUS_LINES = 3
        private const val FAB_DP = 68
        private const val HOLD_MS = 400L
        /** How much text before the cursor is read to find where the word before it starts. */
        private const val WORD_LOOKBACK = 200
        private const val SIDE_DP = 48
        // Set generous bottom padding (56dp) so the keys are completely elevated
        // and never overlap or touch the Samsung keyboard navigation bar.
        private const val BOTTOM_PAD_DP = 56
        private const val KEY_H_DP = 48
        private val IDLE_LABEL: String get() = tr("شروع دیکته", "Start dictation")
        private val RECORDING_LABEL: String get() = tr("پایان دیکته", "Stop dictation")
        private val CANCEL_LABEL: String get() = tr("لغو؛ چیزی نوشته نمی‌شود", "Cancel; nothing is written")
        private const val ZWNJ = "‌"
        private val LETTER_ROWS = listOf(
            "ض ص ث ق ف غ ع ه خ ح ج چ".split(" "),
            "ش س ی ب ل ا ت ن م ک گ".split(" "),
            "ظ ط ز ر ذ د پ و ژ ، ؟".split(" "),
        )
    }
}
