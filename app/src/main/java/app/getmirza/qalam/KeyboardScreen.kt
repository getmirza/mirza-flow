package app.getmirza.qalam

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.qalam.UiStyle.styleOutlined
import java.util.concurrent.Executors

/**
 * The keyboard page (fourth in the menu): everything about dictation in other apps.
 * - a field to try dictation right here (hold the red microphone and speak);
 * - the bubble and the Mirza keyboard, each with what is still missing to turn it on;
 * - the call offer and the cleanup mode;
 * - the last dictations and a line of numbers about them.
 */
class KeyboardScreen(
    private val activity: Activity,
    private val prefs: Prefs,
    private val api: MirzaApi,
    private val actions: Actions,
) {
    interface Actions {
        fun openFile(entry: FileEntry)
        fun showAllDictations()
        fun askMicrophone()
    }

    private val context get() = activity
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor { Thread(it, "mirza-keyboard-page") }

    private val statusChip = LinearLayout(activity)
    private val tryField = EditText(activity)
    private val tryStatus = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val tryMic = FrameLayout(activity)
    private val bubbleToggle = ToggleRow(activity, "حباب دیکته", "دکمهٔ شناور کنار هر جای نوشتن، در همهٔ برنامه‌ها")
    private val overlayRow = permissionRow("نمایش روی برنامه‌ها", "برای اینکه حباب روی برنامه‌های دیگر دیده شود") {
        activity.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${activity.packageName}")))
    }
    private val accessibilityRow = permissionRow("دسترس‌پذیری", "برای اینکه میرزا بداند کجا می‌نویسید و متن را همان‌جا بگذارد") {
        activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }
    private val keyboardValue = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)
    private val recentRows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val statsLine = activity.text("", MirzaTokens.Type.caption, MirzaTokens.textSecondary)

    private var mic: MicRecorder? = null
    private val controller: DictationController = buildController()

    val view: View = activity.scrollPage {
        addView(context.pageHeader("کیبرد", statusChip))
        addView(tryCard())
        addView(settingsCard())
        addView(context.card(padV = 8) {
            addView(context.cardTitle("دیکته‌های اخیر", "همه") { actions.showAllDictations() })
            addView(recentRows)
            addView(statsLine, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(4); bottomMargin = context.dp(8) })
        })
    }

    init {
        renderState(DictationState.Idle)
    }

    // ---- What the Activity hands in --------------------------------------------------------------

    /** Re-reads what is turned on (the user may come back from Android's settings). */
    fun refresh() {
        val overlayOk = Settings.canDrawOverlays(activity)
        val accessibilityOk = FlowAccessibilityService.instance != null
        val bubbleOn = prefs.bubbleEnabled && overlayOk && accessibilityOk
        bubbleToggle.isChecked = prefs.bubbleEnabled
        // The permission rows show only while the bubble is wanted and something is still missing.
        overlayRow.visibility = if (prefs.bubbleEnabled && !overlayOk) View.VISIBLE else View.GONE
        accessibilityRow.visibility = if (prefs.bubbleEnabled && !accessibilityOk) View.VISIBLE else View.GONE
        statusChip.removeAllViews()
        statusChip.addView(context.chip(if (bubbleOn) "حباب روشن" else "حباب خاموش", if (bubbleOn) Tone.OK else Tone.MUTED))
        val (enabled, selected) = keyboardState()
        keyboardValue.text = when {
            selected -> "روشن و انتخاب‌شده"
            enabled -> "روشن · یک قدم مانده"
            else -> "روشن نیست · ۲ قدم"
        }
        FlowBubbleService.sync(activity)
    }

    /** The account's dictations, newest first. */
    fun showDictations(entries: List<FileEntry>, jalali: Boolean) {
        recentRows.removeAllViews()
        if (entries.isEmpty()) {
            recentRows.addView(context.text("هنوز دیکته‌ای نیست. حباب یا کیبرد را روشن کنید و در هر برنامه‌ای حرف بزنید.", MirzaTokens.Type.body2, MirzaTokens.textSecondary)
                .apply { setPadding(0, context.dp(8), 0, context.dp(8)) })
            statsLine.visibility = View.GONE
            return
        }
        entries.take(3).forEachIndexed { i, entry ->
            if (i > 0) recentRows.addView(rowDivider(context))
            recentRows.addView(fileRow(context, entry, jalali, withTile = false) { actions.openFile(entry) })
        }
        val weekAgo = System.currentTimeMillis() / 1000 - 7 * 24 * 3600
        val words = entries.filter { it.whenSec >= weekAgo }.sumOf { dictationStats(it.text).first }
        statsLine.visibility = if (words > 0) View.VISIBLE else View.GONE
        statsLine.text = Dates.persianDigits("این هفته ${"%,d".format(java.util.Locale.US, words).replace(',', '٬')} کلمه گفتید · حدود ${Math.round(words / 40.0)} دقیقه صرفه‌جویی در تایپ")
    }

    fun onLeave() {
        controller.cancel()
    }

    fun destroy() {
        controller.cancel()
        io.shutdownNow()
    }

    // ---- Try it here ---------------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun tryCard() = context.card {
        addView(context.cardTitle("اینجا امتحان کنید"))
        tryField.apply {
            styleOutlined()
            hint = "میکروفون قرمز را نگه دارید و حرف بزنید…"
            gravity = Gravity.TOP or Gravity.START
            minLines = 3
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            // Room at the end of the field for the microphone.
            setPaddingRelative(paddingStart, paddingTop, context.dp(56), paddingBottom)
        }
        tryMic.apply {
            background = UiStyle.oval(MirzaTokens.record)
            contentDescription = "نگه دارید و حرف بزنید"
            isClickable = true
            addView(IconView(context, Icon.MIC, MirzaTokens.white).apply { isClickable = false }, FrameLayout.LayoutParams(context.dp(22), context.dp(22), Gravity.CENTER))
            setOnTouchListener(holdToTalk())
        }
        addView(FrameLayout(context).apply {
            addView(tryField, FrameLayout.LayoutParams(MATCH, WRAP))
            addView(tryMic, FrameLayout.LayoutParams(context.dp(40), context.dp(40), Gravity.END or Gravity.BOTTOM).apply { setMargins(0, 0, context.dp(8), context.dp(8)) })
        })
        addView(tryStatus, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = context.dp(8) })
    }

    /**
     * Hold to talk, release to insert. A short tap keeps listening until the next tap
     * (the same rule as the bubble and the keyboard).
     */
    private fun holdToTalk() = object : View.OnTouchListener {
        private var downAt = 0L
        private var wasListening = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    downAt = System.currentTimeMillis()
                    wasListening = controller.state.let { it is DictationState.Recording || it is DictationState.Connecting || it is DictationState.AsyncRecording }
                    if (!wasListening) startDictation()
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

    private fun startDictation() {
        if (!api.auth.isSignedIn && !prefs.isOfflineModelDownloaded()) {
            Snack.show(activity, "برای دیکته وارد حساب میرزا شوید (صفحهٔ حساب)")
            return
        }
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            actions.askMicrophone()
            return
        }
        Monitoring.event("dictation_start", mapOf("from" to "keyboard_page"))
        controller.press()
    }

    private fun renderState(state: DictationState) {
        val status = studioStatus(state)
        tryStatus.text = if (state == DictationState.Idle) "" else status.label
        tryStatus.setTextColor(if (status.tone == Tone.ERROR) MirzaTokens.Accent.error else MirzaTokens.textSecondary)
        tryMic.background = UiStyle.oval(if (status.recording) MirzaTokens.error.dark else MirzaTokens.record)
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
                val s = spliceDictation(tryField.text.toString(), tryField.selectionStart, tryField.selectionEnd, text)
                tryField.setText(s.text)
                tryField.setSelection(s.cursor.coerceIn(0, s.text.length))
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
        onState = ::renderState,
    )

    // ---- Settings ------------------------------------------------------------------------------------

    private fun settingsCard() = context.card(padV = 4) {
        bubbleToggle.onChange = { on ->
            prefs.bubbleEnabled = on
            Monitoring.event("bubble_toggle", mapOf("on" to on))
            refresh()
        }
        addView(bubbleToggle)
        addView(overlayRow)
        addView(accessibilityRow)
        addView(rowDivider(context))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.LIST_ROW)
            isClickable = true
            background = pressable(context)
            setOnClickListener { openKeyboardSetup() }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text("کیبرد میرزا", MirzaTokens.Type.body1))
                addView(keyboardValue)
            }, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(IconView(context, Icon.CHEVRON_START, MirzaTokens.textSecondary).apply { isClickable = false }, LinearLayout.LayoutParams(context.dp(20), context.dp(20)))
        })
        addView(rowDivider(context))
        addView(ToggleRow(context, "پیشنهاد ضبط تماس", "وقتی تماس یا جلسه‌ای شروع شود، یک بار کنار حباب می‌پرسد").apply {
            isChecked = prefs.callOffer
            onChange = { on -> prefs.callOffer = on }
        })
        addView(rowDivider(context))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(MirzaTokens.Size.LIST_ROW)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(context.text("مرتب‌سازی متن", MirzaTokens.Type.body1))
                addView(context.text("خاموش: همان که گفتید · سریع: جمله‌بندی · دقیق: نیم‌فاصله و نگارش", MirzaTokens.Type.caption, MirzaTokens.textSecondary))
            }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = context.dp(8) })
            val index = when { !prefs.cleanupEnabled -> 0; prefs.cleanupMode == "speed" -> 1; else -> 2 }
            addView(segmented(context, listOf("خاموش", "سریع", "دقیق"), index) { i ->
                prefs.cleanupEnabled = i != 0
                if (i == 1) prefs.cleanupMode = "speed"
                if (i == 2) prefs.cleanupMode = "accuracy"
            })
        })
    }

    /** One missing permission: what it is for, and a button that opens the Android page where it is given. */
    private fun permissionRow(title: String, why: String, open: () -> Unit) = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, activity.dp(8), 0, activity.dp(8))
        addView(IconView(activity, Icon.WARNING, MirzaTokens.Accent.warning).apply { isClickable = false },
            LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)).apply { marginEnd = activity.dp(12) })
        addView(LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            addView(activity.text(title, MirzaTokens.Type.subtitle2))
            addView(activity.text(why, MirzaTokens.Type.caption, MirzaTokens.textSecondary))
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = activity.dp(8) })
        addView(activity.textButton("اجازه بده") { open() })
    }

    private fun keyboardState(): Pair<Boolean, Boolean> {
        val imm = activity.getSystemService(InputMethodManager::class.java)
        val enabled = imm.enabledInputMethodList.any { it.packageName == activity.packageName }
        val selected = Settings.Secure.getString(activity.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty().startsWith("${activity.packageName}/")
        return enabled to selected
    }

    /** Step one turns the keyboard on in Android's list; step two picks it. */
    private fun openKeyboardSetup() {
        val (enabled, _) = keyboardState()
        if (!enabled) activity.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        else activity.getSystemService(InputMethodManager::class.java).showInputMethodPicker()
    }


    private companion object {
        const val HOLD_MS = 400L
    }
}
