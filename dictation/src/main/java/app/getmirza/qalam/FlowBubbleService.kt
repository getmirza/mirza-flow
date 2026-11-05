package app.getmirza.qalam

import app.getmirza.dictation.R
import android.Manifest
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * Floating mic bubble drawn over other apps (Wispr Flow style).
 *
 * Shown while [FlowAccessibilityService] reports a focused editable field.
 * Tap to start, tap to stop; or hold to talk and release. Drag to move;
 * drop on the bottom edge to hide it until the next field gets focus.
 *
 * Plain started service, not a foreground service: it only runs while the
 * accessibility service is bound, and that binding keeps this process
 * perceptible and lets it record (the system binds accessibility services
 * with BIND_INCLUDE_CAPABILITIES). A microphone-type foreground service
 * cannot be started from the background on Android 14+, so it would fail in
 * exactly the case this service exists for.
 */
class FlowBubbleService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var prefs: Prefs
    private lateinit var api: MirzaApi
    private lateinit var controller: DictationController
    private lateinit var windowManager: WindowManager
    private var mic: MicRecorder? = null

    private lateinit var root: LinearLayout
    private lateinit var bubble: FrameLayout
    /** Inner disc; the only view that is coloured and animated. */
    private lateinit var core: FrameLayout
    private lateinit var waveIcon: ImageView
    private lateinit var label: TextView
    private lateinit var labelScroll: ScrollView
    private lateinit var params: WindowManager.LayoutParams

    /** Screen-on is a window flag: set only while connecting/recording, cleared on every other path. */
    private lateinit var keepAwake: KeepAwakeFlags
    private var attached = false
    /** Bubble's top-left corner in screen pixels; -1 means default placement. */
    private var posX = -1
    private var posY = -1
    private var pulse: ValueAnimator? = null

    private var editableFocused = false
    private var dismissed = false
    private var flashUntil = 0L
    private var lastState: DictationState = DictationState.Idle

    private val hideIfIdle = Runnable { updateVisibility() }
    private val clearFlash = Runnable { render(controller.state) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        current = java.lang.ref.WeakReference(this)
        prefs = Prefs(this)
        api = MirzaApi(prefs)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        controller = DictationController(
            ports = object : DictationPorts {
                override fun openSession(listener: RealtimeListener) =
                    DictationEngines.open(this@FlowBubbleService, prefs, api, listener, MicRecorder.SAMPLE_RATE, detectDeviceLanguageHints(this@FlowBubbleService))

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
                    api.logTelemetry("dictation_success", mapOf("text_length" to text.length))
                    FirstDictation.count(prefs, "bubble")
                    if (FlowAccessibilityService.instance?.insertText(text) != true) {
                        FlowAccessibilityService.copyToClipboard(this@FlowBubbleService, text)
                        flash("متن کپی شد؛ آن را در کادر جای‌گذاری کنید", error = false)
                    }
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
            spoolStore = DictationRecovery.spoolStore(this),
            // Speech that did not become text now: sent again by itself once there is internet.
            onAudioKept = { DictationRecoveryWorker.enqueue(this) },
        )
        buildViews()
        api.logTelemetry("bubble_started")
        FlowAccessibilityService.focusListener = ::onEditableFocus
        editableFocused = FlowAccessibilityService.instance?.editableFocused == true
        updateVisibility()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The accessibility service restarts us on reconnect; no sticky restart
        // from the background.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        FlowAccessibilityService.focusListener = null
        if (current.get() === this) current = java.lang.ref.WeakReference(null)
        main.removeCallbacksAndMessages(null)
        controller.cancel()
        pulse?.cancel()
        keepAwake.release()
        detachWindow()
        io.shutdownNow()
        super.onDestroy()
    }

    private fun onEditableFocus(focused: Boolean) {
        editableFocused = focused
        if (!focused) dismissed = false
        main.removeCallbacks(hideIfIdle)
        // Focus flickers while windows change; wait briefly before hiding.
        if (focused) updateVisibility() else main.postDelayed(hideIfIdle, HIDE_DELAY_MS)
    }

    /** Keep the bubble while dictation is in flight, even if focus moved. */
    private fun updateVisibility() {
        if (callRecording) { attachWindow(); showRecordingLook(); return }
        val busy = controller.state !is DictationState.Idle && controller.state !is DictationState.Failed
        if (busy || (editableFocused && !dismissed)) attachWindow() else detachWindow()
    }

    private fun attachWindow() {
        if (attached || !Settings.canDrawOverlays(this)) return
        clampToScreen()
        keepAwake.update(controller.state)
        params.flags = keepAwake.flags
        applyPosition()
        runCatching { windowManager.addView(root, params) }.onSuccess { attached = true }
    }

    private fun detachWindow() {
        if (!attached) return
        runCatching { windowManager.removeView(root) }
        attached = false
        keepAwake.release()
        params.flags = keepAwake.flags
    }

    private fun buildViews() {
        // Saturn style: the outer ring is fixed and never scales; only the core moves.
        core = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_IDLE)
            }
            // Ready: the five colours of the app icon on the dark core. While working the wave is white on the state colour.
            waveIcon = ImageView(context).apply { setImageResource(R.drawable.ic_bubble_wave_color) }
            addView(waveIcon, FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        }
        bubble = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), COLOR_RING)
            }
            elevation = dp(8).toFloat()
            contentDescription = "دیکته‌ی میرزا؛ برای شروع و پایان ضربه بزنید"
            addView(core, FrameLayout.LayoutParams(dp(CORE_DP), dp(CORE_DP), Gravity.CENTER))
            setOnClickListener { toggle() }
            setOnTouchListener(BubbleTouch())
        }
        label = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            maxLines = LABEL_MAX_LINES
            maxWidth = dp(LABEL_MAX_WIDTH_DP)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(MirzaTokens.alpha(MirzaTokens.grey800, 0.92f))
                cornerRadius = dp(MirzaTokens.Radius.SHAPE).toFloat()
            }
            visibility = View.GONE
        }
        // Long sentences scroll inside a capped box; showLabel jumps to the newest words.
        labelScroll = object : ScrollView(this) {
            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                super.onMeasure(
                    widthSpec,
                    MeasureSpec.makeMeasureSpec(dp(LABEL_MAX_HEIGHT_DP), MeasureSpec.AT_MOST),
                )
            }
        }.apply {
            isVerticalScrollBarEnabled = false
            visibility = View.GONE
            addView(label)
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            // Zero horizontal padding so the bubble circle physically touches the screen edge
            setPadding(0, dp(4), 0, dp(4))
            addView(bubble, LinearLayout.LayoutParams(dp(BUBBLE_DP), dp(BUBBLE_DP)))
            addView(labelScroll, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) })
        }
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Never take focus: the target field and its keyboard must stay active.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        )
        keepAwake = KeepAwakeFlags(params.flags) { flags ->
            params.flags = flags
            if (attached) runCatching { windowManager.updateViewLayout(root, params) }
        }
        posX = prefs.bubbleX
        posY = prefs.bubbleY
    }

    /**
     * Anchors the window to the side the bubble sits on, so a wide status
     * label grows toward the screen centre instead of pushing the bubble.
     * While dragging, always anchor LEFT so the bubble follows the finger.
     */
    @SuppressLint("RtlHardcoded") // Positions are physical screen pixels.
    private fun applyPosition(dragging: Boolean = false) {
        val (w, _) = screenSize()
        val size = dp(BUBBLE_DP)
        val right = !dragging && posX + size / 2 >= w / 2
        val side = if (dragging) Gravity.LEFT else (if (right) Gravity.RIGHT else Gravity.LEFT)
        params.gravity = Gravity.TOP or side
        // While dragging: follow finger exactly (posX).
        // When docked: a comfortable 8dp margin from the screen edge so it's neither far nor clipped.
        params.x = if (dragging) posX else dp(8)
        params.y = posY
        root.gravity = side
        if (attached) windowManager.updateViewLayout(root, params)
    }

    private fun clampToScreen() {
        val (w, h) = screenSize()
        val size = dp(BUBBLE_DP)
        // Default: right edge, a bit above the middle, where keyboards rarely reach.
        if (posX < 0 || posY < 0) {
            posX = w - size
            posY = (h * 0.4f).toInt()
        }
        posX = posX.coerceIn(0, maxOf(0, w - size))
        posY = posY.coerceIn(0, maxOf(0, h - size))
    }

    private fun screenSize(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.currentWindowMetrics.bounds.let { it.width() to it.height() }
        } else {
            resources.displayMetrics.let { it.widthPixels to it.heightPixels }
        }

    private fun toggle() {
        when (controller.state) {
            DictationState.Idle, is DictationState.Failed -> startDictation()
            DictationState.Connecting -> controller.cancel() // Immediate cancel when connecting
            is DictationState.Recording -> controller.release()
            is DictationState.AsyncRecording -> controller.release()
            else -> Unit
        }
    }

    private fun startDictation() {
        if (!api.auth.isSignedIn) {
            flash("ابتدا اپ «میرزا قلم» را باز کنید و وارد حساب میرزا شوید")
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            flash("اجازه‌ی میکروفون را در اپ «میرزا قلم» بدهید")
            return
        }
        controller.press()
    }

    private fun flashing() = SystemClock.uptimeMillis() < flashUntil

    /** Shows [message] for a few seconds, over the live state label. */
    private fun flash(message: String, error: Boolean = true) {
        if (error) {
            api.logTelemetry("dictation_error", mapOf("error_message" to message))
        }
        flashUntil = SystemClock.uptimeMillis() + FLASH_MS
        showLabel(message, error)
        main.removeCallbacks(clearFlash)
        main.postDelayed(clearFlash, FLASH_MS)
    }

    private fun render(state: DictationState) {
        if (callRecording) return showRecordingLook()
        hapticOnTransition(lastState, state)
        val phaseChanged = state::class != lastState::class
        // Failed stays in the controller until the next press: flash it once,
        // then look idle again.
        if (state is DictationState.Failed && lastState !is DictationState.Failed) flash(state.message)
        lastState = state
        val color = when (state) {
            DictationState.Idle -> COLOR_IDLE
            DictationState.Connecting, is DictationState.Recording -> COLOR_LISTENING
            is DictationState.AsyncRecording -> COLOR_LISTENING
            is DictationState.Finishing, DictationState.Cleaning -> COLOR_PROCESSING
            is DictationState.Failed -> if (flashing()) COLOR_ERROR else COLOR_IDLE
        }
        (core.background as GradientDrawable).setColor(color)
        waveIcon.setImageResource(if (color == COLOR_IDLE) R.drawable.ic_bubble_wave_color else R.drawable.ic_bubble_wave)
        keepAwake.update(state)
        // Live transcript updates must not restart the pulse.
        if (phaseChanged) animateFor(state)
        if (!flashing()) showLabel(labelFor(state), error = false)
        updateVisibility()
    }

    /**
     * A recording is running while a call or online meeting is on (owner, 5 Nov): the bubble stays on screen in red
     * with «در حال ضبط». Android lets an app with an accessibility service share the microphone with the call only
     * while that app has something on screen; the bubble is that something, and it shows the recording is running.
     */
    private fun showRecordingLook() {
        (core.background as GradientDrawable).setColor(COLOR_RECORDING)
        waveIcon.setImageResource(R.drawable.ic_bubble_wave)
        showLabel("در حال ضبط", error = false)
    }

    private fun labelFor(state: DictationState) = when (state) {
        DictationState.Idle, is DictationState.Failed -> ""
        DictationState.Connecting -> "در حال اتصال…"
        is DictationState.Recording -> state.live.ifEmpty { "در حال شنیدن…" }
        is DictationState.AsyncRecording -> state.message
        is DictationState.Finishing -> state.live.ifEmpty { "در حال تکمیل…" }
        DictationState.Cleaning -> "در حال پاک‌نویس…"
    }

    private fun showLabel(text: String, error: Boolean) {
        label.text = text
        label.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
        labelScroll.visibility = label.visibility
        labelScroll.post { labelScroll.fullScroll(View.FOCUS_DOWN) }
        (label.background as GradientDrawable).setColor(
            if (error) MirzaTokens.alpha(MirzaTokens.error.main, 0.94f) else MirzaTokens.alpha(MirzaTokens.grey800, 0.92f),
        )
    }

    /** Listening: breathing scale. Processing: slow fade. Idle: still. */
    private fun animateFor(state: DictationState) {
        pulse?.cancel()
        pulse = null
        core.scaleX = 1f
        core.scaleY = 1f
        core.alpha = 1f
        val holder = when (state) {
            DictationState.Connecting, is DictationState.Recording, is DictationState.AsyncRecording -> arrayOf(
                PropertyValuesHolder.ofFloat(View.SCALE_X, 0.92f, 1.04f),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, 0.92f, 1.04f),
            )
            is DictationState.Finishing, DictationState.Cleaning -> arrayOf(
                PropertyValuesHolder.ofFloat(View.ALPHA, 1f, 0.55f),
            )
            else -> return
        }
        pulse = ObjectAnimator.ofPropertyValuesHolder(core, *holder).apply {
            duration = 650
            interpolator = AccelerateDecelerateInterpolator()
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
    }

    private fun hapticOnTransition(from: DictationState, to: DictationState) {
        val started = to is DictationState.Recording && from !is DictationState.Recording
        val stopped = to is DictationState.Finishing && from is DictationState.Recording
        if (!started && !stopped) return
        val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (started) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        bubble.performHapticFeedback(effect)
    }

    /** Forwards touch events and the hold timer to [BubbleTouchDriver]; all decisions live there. */
    private inner class BubbleTouch : View.OnTouchListener, BubbleHost {
        private val driver = BubbleTouchDriver(
            ViewConfiguration.get(this@FlowBubbleService).scaledTouchSlop.toFloat(), this, HOLD_MS,
        )
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private val holdStart = Runnable { driver.holdFired() }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            // During a recording in a call the bubble only leads back to the recording: dictating would take the microphone.
            if (callRecording) {
                if (e.actionMasked == MotionEvent.ACTION_UP) onCallRecordingTap?.invoke()
                return true
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    downX = e.rawX
                    downY = e.rawY
                    startX = posX
                    startY = posY
                    driver.down()
                }
                MotionEvent.ACTION_MOVE -> driver.move(e.rawX - downX, e.rawY - downY)
                MotionEvent.ACTION_UP -> driver.up()
                // Cancel keeps the speech: it ends a hold like a release and never counts as a tap.
                MotionEvent.ACTION_CANCEL -> driver.cancel()
            }
            return true
        }

        override fun isIdle() = controller.state is DictationState.Idle || controller.state is DictationState.Failed
        override fun startDictation() = this@FlowBubbleService.startDictation()
        override fun stopDictation() = controller.release()
        override fun toggle() { bubble.performClick() }
        override fun scheduleHold(delayMs: Long) { main.postDelayed(holdStart, delayMs) }
        override fun cancelHold() { main.removeCallbacks(holdStart) }

        override fun dragBy(dx: Float, dy: Float) {
            posX = startX + dx.toInt()
            posY = startY + dy.toInt()
            applyPosition(dragging = true)
            if (inDismissZone()) showLabel("رها کنید تا پنهان شود", error = false)
            else if (!flashing()) showLabel(labelFor(controller.state), error = false)
        }

        private fun inDismissZone() = posY > screenSize().second - dp(BUBBLE_DP + 40)

        override fun endDrag(allowDismiss: Boolean) {
            if (allowDismiss && inDismissZone() && lastState is DictationState.Idle) {
                dismissed = true
                posY = startY
                posX = startX
                showLabel("", error = false)
                updateVisibility()
                return
            }
            // Snap to the nearest side edge, like system chat heads.
            val (w, _) = screenSize()
            val size = dp(BUBBLE_DP)
            posX = if (posX + size / 2 < w / 2) 0 else w - size
            clampToScreen()
            applyPosition()
            prefs.bubbleX = posX
            prefs.bubbleY = posY
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    companion object {
        private const val BUBBLE_DP = 60
        private const val CORE_DP = 50
        private const val LABEL_MAX_LINES = 8
        private const val LABEL_MAX_WIDTH_DP = 280
        private const val LABEL_MAX_HEIGHT_DP = 170
        /** Room around the bubble so the pulse and elevation never clip at the window edge. */
        private const val ROOT_PAD_DP = 20
        private const val HOLD_MS = 350L
        private const val HIDE_DELAY_MS = 400L
        private const val FLASH_MS = 4000L
        // Mirza official design system palette
        // Mirza web dashboard tokens (see MirzaTokens).
        private val COLOR_IDLE = MirzaTokens.grey900
        private val COLOR_LISTENING = MirzaTokens.primary.main
        private val COLOR_PROCESSING = MirzaTokens.primary.dark
        private val COLOR_RING = MirzaTokens.grey700
        private val COLOR_ERROR = MirzaTokens.error.main
        private val COLOR_RECORDING = MirzaTokens.record

        private var current = java.lang.ref.WeakReference<FlowBubbleService>(null)

        /** A recording is running during a call or online meeting: the bubble stays up in its recording look. */
        @Volatile var callRecording = false
            private set

        /** The recording bubble was tapped: the app opens its recording page. */
        @Volatile var onCallRecordingTap: (() -> Unit)? = null

        /**
         * Turns the recording bubble on or off. Returns whether it can show: it needs «نمایش روی برنامه‌ها» and the
         * accessibility service (the dictation bubble setting itself does not matter here).
         */
        fun setCallRecording(context: Context, on: Boolean): Boolean {
            if (callRecording == on) return !on || canRun(context)
            callRecording = on
            sync(context)
            current.get()?.let { s ->
                s.main.post {
                    if (current.get() !== s) return@post // stopped meanwhile
                    s.updateVisibility()
                    if (!on) s.render(s.controller.state)
                }
            }
            return !on || canRun(context)
        }

        /** True when every permission the bubble needs is in place. */
        fun canRun(context: Context) =
            (Prefs(context).bubbleEnabled || callRecording) &&
                Settings.canDrawOverlays(context) &&
                FlowAccessibilityService.instance != null

        /** Start or stop the bubble to match settings and permissions. */
        fun sync(context: Context) {
            val intent = Intent(context, FlowBubbleService::class.java)
            if (canRun(context)) {
                // Background start limits can still apply on some OEM builds.
                runCatching { context.startService(intent) }
            } else {
                context.stopService(intent)
            }
        }
    }
}
