package app.getmirza.qalam

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The app's pages. There is no bottom menu (owner, 9 Dec 2026): the library is the one main page, and ACCOUNT
 * («تنظیمات») opens from the account circle in its header. [screen] stays as before, so the usage numbers continue.
 */
enum class Page(private val fa: String, private val en: String, val icon: Icon, val screen: String) {
    FILES("کتابخانه", "Library", Icon.FILES, "files"),
    ACCOUNT("تنظیمات", "Settings", Icon.SETTINGS, "account");

    /** The name in the app's language. */
    val label: String get() = tr(fa, en)
}

/** What the record button shows, from the recorder's state. Pure, so it is unit-tested. */
enum class RecordButtonLook(private val fa: String, private val en: String) {
    READY("ضبط", "Record"),
    RECORDING("در حال ضبط", "Recording"),
    PAUSED("مکث", "Paused");

    val label: String get() = tr(fa, en)

    companion object {
        fun of(phase: RecorderHub.Phase) = when (phase) {
            RecorderHub.Phase.IDLE -> READY
            RecorderHub.Phase.RECORDING -> RECORDING
            RecorderHub.Phase.PAUSED -> PAUSED
        }
    }
}

/**
 * The two things one comes to Qalam for, at the bottom of the library: «ضبط» (right) and «اسکن».
 * A tap on «ضبط» starts a recording; holding it asks what to record. While a recording runs the button shows the
 * timer and a tap goes back to the recording. The button never ends a recording.
 */
class CaptureDock(
    context: Context,
    onRecordTap: () -> Unit,
    onRecordHold: () -> Unit,
    onScan: () -> Unit,
) : LinearLayout(context) {
    private val recordIcon = IconView(context, Icon.MIC, MirzaTokens.white).apply { isClickable = false }
    private val recordLabel = context.text("", MirzaTokens.Type.button, MirzaTokens.white)
    private val record = pill(recordIcon, recordLabel)
    private var shown: Pair<RecordButtonLook, String>? = null

    init {
        orientation = HORIZONTAL
        layoutDirection = appLayoutDirection
        // The list scrolls under the buttons and fades into the page.
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(MirzaTokens.alpha(MirzaTokens.background, 0f), MirzaTokens.background, MirzaTokens.background))
        setPadding(context.dp(24), context.dp(16), context.dp(24), context.dp(16))

        record.setOnClickListener { onRecordTap() }
        record.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onRecordHold()
            true
        }
        val scan = pill(
            IconView(context, Icon.SCAN, MirzaTokens.textPrimary).apply { isClickable = false },
            context.text(tr("اسکن", "Scan"), MirzaTokens.Type.button),
        )
        scan.background = rounded(MirzaTokens.paper, MirzaTokens.buttonOutlined)
        scan.contentDescription = tr("اسکن سند با دوربین", "Scan a document with the camera")
        scan.setOnClickListener { onScan() }

        addView(record, LayoutParams(0, context.dp(HEIGHT_DP), 1f))
        addView(scan, LayoutParams(0, context.dp(HEIGHT_DP), 1f).apply { marginStart = context.dp(12) })
        showRecorder(RecorderHub.State())
    }

    /** Called on every change of the recorder (throttled by the Activity). */
    fun showRecorder(state: RecorderHub.State) {
        val look = RecordButtonLook.of(state.phase)
        val ready = look == RecordButtonLook.READY
        val label = if (ready) look.label else "${look.label} ${Dates.clock(state.elapsedMs)}"
        if (shown == look to label) return
        shown = look to label
        recordLabel.text = label
        val accent = if (look == RecordButtonLook.PAUSED) MirzaTokens.Accent.warning else MirzaTokens.Accent.error
        recordLabel.setTextColor(if (ready) MirzaTokens.white else accent)
        recordIcon.tint = if (ready) MirzaTokens.white else accent
        recordIcon.invalidate()
        recordIcon.set(Icon.MIC, recordIcon.tint)
        record.background = if (ready) rounded(MirzaTokens.record, null) else rounded(MirzaTokens.paper, accent)
        record.contentDescription = if (ready) tr("شروع ضبط؛ نگه دارید تا نوع ضبط را انتخاب کنید", "Start recording; hold to choose what to record") else tr("برگشت به ضبط", "Back to the recording")
    }

    private fun pill(icon: IconView, label: TextView) = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        addView(icon, LayoutParams(context.dp(22), context.dp(22)).apply { marginEnd = context.dp(8) })
        addView(label)
    }

    private fun rounded(fill: Int, stroke: Int?) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = context.dp(HEIGHT_DP / 2).toFloat()
        if (stroke != null) setStroke(context.dp(1), stroke)
    }

    companion object {
        const val HEIGHT_DP = 56
        /** What a page under the dock must leave free below its last row. */
        const val ROOM_DP = HEIGHT_DP + 32
    }
}
