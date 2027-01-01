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
    // Parallel: an upload given up at its deadline must not hold up the next dictation.
    private val io = Executors.newCachedThreadPool()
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
        prefs = Prefs(this)
        api = MirzaApi(prefs)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        controller = DictationController(
            ports = object : DictationPorts {
                override fun openSession(listener: RealtimeListener, attemptId: String) =
                    DictationEngines.open(this@FlowBubbleService, prefs, api, listener, MicRecorder.SAMPLE_RATE, detectDeviceLanguageHints(this@FlowBubbleService), attemptId)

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
                override fun notice(message: String) = Snack.show(this@FlowBubbleService, message, long = true)

                override fun commit(text: String) {
                    api.logTelemetry("dictation_success", mapOf("text_length" to text.length))
                    FirstDictation.count(prefs, "bubble")
                    if (FlowAccessibilityService.instance?.focusedIsPrivate() != true) RecentDictations.add(this@FlowBubbleService, text)
                    if (FlowAccessibilityService.instance?.insertText(text) != true) {
                        FlowAccessibilityService.copyToClipboard(this@FlowBubbleService, text)
                        flash(tr("متن کپی شد؛ آن را در کادر جای‌گذاری کنید", "Text copied; paste it into the box"), error = false)
                    }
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
                    io.execute { done(runCatching { api.transcribeWhole(audio, maxWaitMs = BATCH_WAIT_MS, attemptId = attemptId, warmMs = warmMs) { own -> DictationEngines.phoneText(this@FlowBubbleService, own)?.first } }) }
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
        main.removeCallbacksAndMessages(null)
        controller.cancel()
        pulse?.cancel()
        keepAwake.release()
        closeMenu()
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
        closeMenu()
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
            contentDescription = tr("دیکته‌ی میرزا؛ برای شروع و پایان ضربه بزنید، برای دیکته‌های اخیر دو بار", "Mirza dictation; tap to start and stop, double tap for recent dictations")
            addView(core, FrameLayout.LayoutParams(dp(CORE_DP), dp(CORE_DP), Gravity.CENTER))
            setOnClickListener { toggle() }
            setOnTouchListener(BubbleTouch())
        }
        label = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            maxWidth = dp(LABEL_MAX_WIDTH_DP)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(MirzaTokens.alpha(MirzaTokens.grey800, 0.92f))
                cornerRadius = dp(MirzaTokens.Radius.SHAPE).toFloat()
            }
            visibility = View.GONE
            // No line limit: a limit would cut the newest words. The scroll box below caps the height instead.
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> labelScroll.post { labelScroll.fullScroll(View.FOCUS_DOWN) } }
        }
        // Long sentences scroll inside a capped box; the box jumps to the newest words after every layout.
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

    private fun toggle() = bubbleTap(controller) { startDictation() }

    private fun startDictation() {
        // Offline needs no account: the engine on the phone is enough (card #43).
        if (!api.auth.isSignedIn && !prefs.isOfflineModelDownloaded()) {
            flash(tr("ابتدا اپ «میرزا قلم» را باز کنید و وارد حساب میرزا شوید", "First open the Mirza app and sign in to Mirza"))
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            flash(tr("اجازه‌ی میکروفون را در اپ «میرزا قلم» بدهید", "Allow the microphone in the Mirza app"))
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
        if (controller.cancelPending) showLabel(tr("لغو شد. برای بازگرداندن، تا ۳ ثانیه دکمه را بزنید.", "Cancelled. Tap within 3 seconds to undo."), error = false)
        else if (!flashing()) showLabel(labelFor(state), error = false)
        updateVisibility()
    }

    private fun labelFor(state: DictationState) = when (state) {
        DictationState.Idle, is DictationState.Failed -> ""
        DictationState.Connecting -> tr("در حال اتصال…", "Connecting…")
        is DictationState.Recording -> state.live.ifEmpty { tr("در حال شنیدن…", "Listening…") }
        is DictationState.AsyncRecording -> state.message
        is DictationState.Finishing -> state.live.ifEmpty { tr("در حال تکمیل…", "Finishing…") }
        DictationState.Cleaning -> tr("در حال پاک‌نویس…", "Cleaning up…")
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
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    downX = e.rawX
                    downY = e.rawY
                    startX = posX
                    startY = posY
                    controller.fingerHeld = true // a held button is never ended by silence (card 141)
                    driver.down(e.eventTime)
                }
                MotionEvent.ACTION_MOVE -> driver.move(e.rawX - downX, e.rawY - downY)
                MotionEvent.ACTION_UP -> { controller.fingerHeld = false; driver.up(e.eventTime) }
                // Cancel keeps the speech: it ends a hold like a release and never counts as a tap.
                MotionEvent.ACTION_CANCEL -> { controller.fingerHeld = false; driver.cancel(e.eventTime) }
            }
            return true
        }

        override fun heardNothing() = controller.heardNothing()
        override fun isIdle() = !controller.cancelPending && (controller.state is DictationState.Idle || controller.state is DictationState.Failed)
        override fun startDictation() = this@FlowBubbleService.startDictation()
        override fun stopDictation() = controller.release()
        override fun toggle() { bubble.performClick() }
        override fun cancelDictation() = controller.cancel()
        // The real gap of a double tap, so a missed one can be read in the logs (owner, 21 Nov).
        override fun secondTap(gapMs: Long, pressMs: Long, menu: Boolean) =
            api.logTelemetry("bubble_second_tap", mapOf("gap_ms" to gapMs, "press_ms" to pressMs, "menu" to menu))
        override fun openMenu() = this@FlowBubbleService.openMenu()
        override fun scheduleHold(delayMs: Long) { main.postDelayed(holdStart, delayMs) }
        override fun cancelHold() { main.removeCallbacks(holdStart) }

        override fun dragBy(dx: Float, dy: Float) {
            posX = startX + dx.toInt()
            posY = startY + dy.toInt()
            applyPosition(dragging = true)
            if (inDismissZone()) showLabel(tr("رها کنید تا پنهان شود", "Release to hide"), error = false)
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

    /** The double-tap menu on screen, if any. */
    private var menu: View? = null

    /**
     * Double tap (owner, 16 Nov): the last dictations, each copied with one tap, and, when dictation runs offline,
     * the spoken language (each language has its own model on the phone). A tap outside closes it. Never takes the
     * focus, so the field and its keyboard stay as they were.
     */
    private fun openMenu() {
        closeMenu()
        val items = RecentDictations.list(this).take(MENU_ITEMS)
        api.logTelemetry("bubble_menu_opened", mapOf("items" to items.size))
        fun row(text: String, bold: Boolean = false, onClick: (() -> Unit)? = null) = TextView(this).apply {
            this.text = text
            textSize = if (bold) 14f else 15f
            setTextColor(if (bold) MirzaTokens.alpha(Color.WHITE, 0.7f) else Color.WHITE)
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(14), dp(10), dp(14), dp(10))
            if (onClick != null) {
                isClickable = true
                setOnClickListener { onClick() }
            }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(6), 0, dp(6))
            background = GradientDrawable().apply {
                setColor(MirzaTokens.alpha(MirzaTokens.grey800, 0.97f))
                cornerRadius = dp(MirzaTokens.Radius.SHAPE).toFloat()
            }
            elevation = dp(12).toFloat()
            isClickable = true // a tap on the panel itself is not "outside"
            addView(row(tr("دیکته‌های اخیر؛ برای نوشتن بزنید", "Recent dictations; tap to type"), bold = true))
            if (items.isEmpty()) addView(row(tr("هنوز دیکته‌ای نیست.", "No dictations yet.")))
            items.forEach { text ->
                // Owner, 21 Nov: type the chosen dictation into the field, not the clipboard. The menu never takes the
                // focus, so the field is still the one in use; only when it cannot take text is it copied instead.
                addView(row(text) {
                    closeMenu()
                    if (FlowAccessibilityService.instance?.insertText(text) == true) {
                        api.logTelemetry("bubble_menu_inserted")
                    } else {
                        FlowAccessibilityService.copyToClipboard(this@FlowBubbleService, text)
                        api.logTelemetry("bubble_menu_copied")
                        flash(tr("کادر نوشتن پیدا نشد؛ متن کپی شد", "No text box found; the text was copied"), error = false)
                    }
                })
            }
            if (prefs.useOfflineModel) addView(languageRow())
        }
        val frame = FrameLayout(this).apply {
            setOnClickListener { closeMenu() }
            addView(panel, FrameLayout.LayoutParams(dp(MENU_WIDTH_DP), WindowManager.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        )
        runCatching { windowManager.addView(frame, lp) }.onSuccess { menu = frame }
    }

    /** «زبان گفتار»: one button per language; a language whose model is not on the phone says where to get it. */
    private fun languageRow(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(6), dp(8), dp(4))
        val current = OfflineModels.language(this@FlowBubbleService)
        OfflineModels.languages(this@FlowBubbleService).chunked(3).forEach { some -> addView(LinearLayout(this@FlowBubbleService).apply { some.forEach { lang ->
            val name = OfflineModels.languageName(lang)
            addView(TextView(this@FlowBubbleService).apply {
                text = name
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = dp(MirzaTokens.Radius.SHAPE).toFloat()
                    if (lang == current) setColor(MirzaTokens.alpha(Color.WHITE, 0.22f)) else setStroke(dp(1), MirzaTokens.alpha(Color.WHITE, 0.35f))
                }
                setOnClickListener { switchLanguage(lang) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        } }) }
    }

    private fun switchLanguage(language: String) {
        closeMenu()
        if (language == OfflineModels.language(this)) return
        val model = OfflineModels.current(this, language)
        val name = OfflineModels.languageName(language)
        if (!OfflineModel.isReady(this, model)) {
            flash(tr("$name هنوز روی گوشی دانلود نشده؛ در تنظیمات ← ${OfflineCard.TITLE()} دانلودش کنید.", "$name isn't downloaded yet; download it in Settings → ${OfflineCard.TITLE()}."), error = true)
            return
        }
        // The engine loads the new language's model on the next dictation; nothing is loaded now.
        OfflineModels.setLanguage(this, language)
        api.logTelemetry("bubble_language_switched", mapOf("language" to language, "model" to model.id))
        flash(tr("زبان گفتار: $name", "Spoken language: $name"), error = false)
    }

    private fun closeMenu() {
        menu?.let { runCatching { windowManager.removeView(it) } }
        menu = null
    }

    companion object {
        private const val BUBBLE_DP = 60
        private const val CORE_DP = 50
        private const val LABEL_MAX_WIDTH_DP = 280
        private const val LABEL_MAX_HEIGHT_DP = 170
        /** Room around the bubble so the pulse and elevation never clip at the window edge. */
        private const val ROOT_PAD_DP = 20
        private const val HOLD_MS = 350L
        private const val MENU_ITEMS = 5
        private const val MENU_WIDTH_DP = 300
        private const val HIDE_DELAY_MS = 400L
        private const val FLASH_MS = 4000L
        // Mirza official design system palette
        // Mirza web dashboard tokens (see MirzaTokens).
        private val COLOR_IDLE = MirzaTokens.grey900
        private val COLOR_LISTENING = MirzaTokens.primary.main
        private val COLOR_PROCESSING = MirzaTokens.primary.dark
        private val COLOR_RING = MirzaTokens.grey700
        private val COLOR_ERROR = MirzaTokens.error.main

        /** True when every permission the bubble needs is in place. */
        fun canRun(context: Context) =
            FloatingButton.isAvailable(context) &&
                Prefs(context).bubbleEnabled &&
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
