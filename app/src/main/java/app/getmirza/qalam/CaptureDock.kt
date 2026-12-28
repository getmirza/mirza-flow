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
 * The ways to put something in the library, always at its bottom: «ضبط» (right, the main one), «اسکن» and «افزودن».
 * A tap on «ضبط» starts a recording; holding it asks what to record. While a recording runs the button shows the
 * timer and a tap goes back to the recording. The button never ends a recording.
 */
class CaptureDock(
    context: Context,
    onRecordTap: () -> Unit,
    onRecordHold: () -> Unit,
    onScan: () -> Unit,
    onAdd: () -> Unit,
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
        setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))

        record.setOnClickListener { onRecordTap() }
        record.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onRecordHold()
            true
        }
        addView(record, LayoutParams(0, context.dp(HEIGHT_DP), 1.3f))
        fun add(icon: Icon, label: String, description: String, onTap: () -> Unit) = addView(pill(
            IconView(context, icon, MirzaTokens.textPrimary).apply { isClickable = false },
            context.text(label, MirzaTokens.Type.button),
        ).apply {
            background = rounded(MirzaTokens.paper, MirzaTokens.buttonOutlined)
            contentDescription = description
            setOnClickListener { onTap() }
        }, LayoutParams(0, context.dp(HEIGHT_DP), 1f).apply { marginStart = context.dp(8) })
        add(Icon.SCAN, tr("اسکن", "Scan"), tr("اسکن سند با دوربین", "Scan a document with the camera"), onScan)
        add(Icon.PLUS, tr("افزودن", "Add"), tr("افزودن فایل یا لینک", "Add a file or a link"), onAdd)
        showRecorder(RecorderHub.State())
    }

    /** Called on every change of the recorder (throttled by the Activity). */
    fun showRecorder(state: RecorderHub.State) {
        val look = RecordButtonLook.of(state.phase)
        val ready = look == RecordButtonLook.READY
        // The bar at the top says what is being recorded; here the clock and the colour are enough.
        val label = if (ready) look.label else Dates.clock(state.elapsedMs)
        if (shown == look to label) return
        shown = look to label
        recordLabel.text = label
        val accent = if (look == RecordButtonLook.PAUSED) MirzaTokens.Accent.warning else MirzaTokens.Accent.error
        recordLabel.setTextColor(if (ready) MirzaTokens.white else accent)
        recordIcon.tint = if (ready) MirzaTokens.white else accent
        recordIcon.invalidate()
        recordIcon.set(Icon.MIC, recordIcon.tint)
        record.background = if (ready) rounded(MirzaTokens.record, null) else rounded(MirzaTokens.paper, accent)
        record.contentDescription = if (ready) tr("شروع ضبط؛ نگه دارید تا نوع ضبط را انتخاب کنید", "Start recording; hold to choose what to record") else tr("${look.label}؛ برگشت به ضبط", "${look.label}; back to the recording")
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
