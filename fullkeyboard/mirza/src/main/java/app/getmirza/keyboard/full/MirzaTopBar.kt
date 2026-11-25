package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.getmirza.dictation.R as DictR
import app.getmirza.keyboard.R as KbR
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/** Colours for [MirzaTopBar], unified with MirzaDarkTheme (#14181F) and MirzaLightTheme (#E8EDF4). */
data class TopBarPalette(
    val background: Int,
    val border: Int,
    val icon: Int,
    val accent: Int,
) {
    companion object {
        val LIGHT = TopBarPalette(
            // The voice keyboard's Gboard-like greys (dictation KeyboardTheme) and Mirza's blue.
            background = 0xFFE8EAED.toInt(),
            border = 0xFFDADCE0.toInt(),
            icon = 0xFF444746.toInt(),
            accent = 0xFF3366FF.toInt(),
        )
        val DARK = TopBarPalette(
            background = 0xFF1A1C1E.toInt(),
            border = 0xFF3C4043.toInt(),
            icon = 0xFFE8EAED.toInt(),
            accent = 0xFF84A9FF.toInt(),
        )
    }
}

/**
 * The top strip of Mirza's full keyboard (owner decision, 2026-11-22):
 * - Idle state: exactly 5 default buttons — Emoji, Clipboard, Mirza AI, More (…), and Mic in the corner.
 * - Overflow state («بیشتر»): One-handed, Undo, Redo, Incognito, Text select, Settings, Close.
 * - AI state («میرزا», owner 24 Nov): tidy the text («مرتب کن»), put the text back («برگردان»), and a status line.
 * - Suggestions state (while typing): hides the left buttons so the underlying CandidateView shows up to
 *   3 evenly-spaced suggestions, while keeping the Mic button pinned in the corner to return to voice.
 */
class MirzaTopBar(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onToolbarAction: (ToolbarAction) -> Unit,
    private val onOverflowAction: (OverflowAction) -> Unit,
    private val onAiAction: (AiAction) -> Unit = {},
    /** «بیشتر» is opening: the service may offer the digit conversion of the selection ([setDigitAction]). */
    private val onOverflowOpen: () -> Unit = {},
) {
    /** OPEN: the row was opened. SIGN_IN and CANCEL: the row's server button ([ServerActionState.Button]). */
    enum class AiAction { OPEN, TIDY, RESTORE, SIGN_IN, CANCEL }

    val micSlotWidthPx: Int = context.dp(MIC_WIDTH_DP)

    private val primaryRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    }

    private val overflowRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        visibility = View.GONE
    }

    private val aiRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        visibility = View.GONE
    }
    private val aiStatus: TextView
    private val aiRestore: TextView
    private val aiServerButton: TextView
    private var aiServerAction = ServerActionState.Button.NONE

    private val micButton: ImageView
    private var showingSuggestions = false
    private var showingOverflow = false
    private var showingAi = false
    /** The clipboard's «ready» chip row ([MirzaClipChipView]), shown in place of the buttons while it is offered. */
    private var clipRow: View? = null
    private var showingClip = false
    /** The update chip's row ([MirzaUpdateBar], U1): after typing and the clipboard chip, before the buttons. */
    private var updateRow: View? = null
    private var aiButton: View? = null
    private var showingUpdate = false
    private var incognitoActive = false
    private var incognitoView: TextView? = null
    /** «عدد لاتین» / «عدد فارسی» in «بیشتر», only while the selected text has digits (spec ع۴). */
    private lateinit var digitView: TextView

    val view: FrameLayout = FrameLayout(context).apply {
        layoutDirection = View.LAYOUT_DIRECTION_LTR
    }

    init {
        val primaryContainer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }

        // Four left toolbar buttons (the 5th button is the pinned Mic on the right edge).
        val leftActions = MirzaToolbarSpec.DEFAULT_ACTIONS.filter { it != ToolbarAction.MIC }
        for (action in leftActions) {
            primaryContainer.addView(
                makeIconButton(iconFor(action), descriptionFor(action)) {
                    if (action == ToolbarAction.MORE) {
                        toggleOverflow()
                    } else if (action == ToolbarAction.AI) {
                        showingAi = true
                        sync()
                        onAiAction(AiAction.OPEN)
                    } else {
                        onToolbarAction(action)
                    }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
            )
            if (action == ToolbarAction.AI) aiButton = primaryContainer.getChildAt(primaryContainer.childCount - 1)
        }
        primaryRow.addView(
            primaryContainer,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = micSlotWidthPx
            },
        )

        // Overflow row («بیشتر»): secondary tools + close button, leaving the Mic slot free.
        val overflowContent = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        overflowContent.addView(
            makeIconButton(DictR.drawable.sol_close, tr("بستن", "Close")) { closeOverflow() },
            LinearLayout.LayoutParams(context.dp(40), LinearLayout.LayoutParams.MATCH_PARENT),
        )
        for (action in MirzaToolbarSpec.OVERFLOW_ACTIONS) {
            val btn = makeOverflowChip(labelFor(action)) {
                closeOverflow()
                onOverflowAction(action)
            }
            if (action == OverflowAction.INCOGNITO) incognitoView = btn
            overflowContent.addView(
                btn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
            )
        }
        digitView = makeOverflowChip("") {
            closeOverflow()
            onOverflowAction(OverflowAction.CONVERT_DIGITS)
        }.apply {
            setTextColor(palette.accent)
            visibility = View.GONE
        }
        overflowContent.addView(digitView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.4f))
        overflowRow.addView(
            overflowContent,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = micSlotWidthPx
            },
        )

        // Pinned 5th button: Microphone, always in the corner to switch back to voice mode.
        // Voice first (owner, 22 Nov): the microphone is the only coloured button, Mirza's blue. Its icon is a thin
        // outline microphone (owner, 24 Nov: "like Telegram's"), at the size of the bar's other icons.
        micButton = makeIconButton(KbR.drawable.mirza_mic_line, tr("حالت صوتی", "Voice mode"), tint = palette.accent) {
            closeOverflow()
            onToolbarAction(ToolbarAction.MIC)
        }

        // AI row («میرزا»), right to left: tidy, put back, the status line, then close by the microphone's side.
        aiRow.addView(
            makeOverflowChip(tr("مرتب کن", "Tidy")) { onAiAction(AiAction.TIDY) }.apply { textSize = 13f },
            LinearLayout.LayoutParams(context.dp(84), LinearLayout.LayoutParams.MATCH_PARENT),
        )
        // «ورود» or «لغو» (spec ب۶), in Mirza's blue so it reads as the one thing to do.
        aiServerButton = makeOverflowChip("") {
            when (aiServerAction) {
                ServerActionState.Button.SIGN_IN -> onAiAction(AiAction.SIGN_IN)
                ServerActionState.Button.CANCEL -> onAiAction(AiAction.CANCEL)
                ServerActionState.Button.NONE -> Unit
            }
        }.apply {
            textSize = 13f
            setTextColor(palette.accent)
            visibility = View.GONE
        }
        aiRow.addView(aiServerButton, LinearLayout.LayoutParams(context.dp(56), LinearLayout.LayoutParams.MATCH_PARENT))
        aiRestore = makeOverflowChip(tr("برگردان", "Undo")) { onAiAction(AiAction.RESTORE) }.apply {
            textSize = 13f
            visibility = View.GONE
        }
        aiRow.addView(aiRestore, LinearLayout.LayoutParams(context.dp(72), LinearLayout.LayoutParams.MATCH_PARENT))
        aiStatus = TextView(context).apply {
            textSize = 12f
            // Two lines on a narrow phone (360 dp and less): a message beside «ورود» was cut off (MirzaAiRowWidthTest).
            maxLines = 2
            setLineSpacing(0f, 0.9f)
            ellipsize = android.text.TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            setTextColor(palette.icon)
            setPadding(context.dp(6), 0, context.dp(6), 0)
        }
        aiRow.addView(aiStatus, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        aiRow.addView(
            makeIconButton(DictR.drawable.sol_close, tr("بستن", "Close")) { closeAi() },
            LinearLayout.LayoutParams(context.dp(40), LinearLayout.LayoutParams.MATCH_PARENT),
        )

        primaryRow.setBackgroundColor(palette.background)
        overflowRow.setBackgroundColor(palette.background)
        aiRow.setBackgroundColor(palette.background)

        view.addView(primaryRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.addView(overflowRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.addView(
            aiRow,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
                rightMargin = micSlotWidthPx // the row is right to left: "end" would be its left side
            },
        )
        view.addView(
            micButton,
            FrameLayout.LayoutParams(micSlotWidthPx, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END or Gravity.CENTER_VERTICAL),
        )
        // Subtle top border separating the keyboard cleanly from the app behind it.
        view.addView(
            View(context).apply { setBackgroundColor(palette.border) },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, context.dp(1), Gravity.TOP),
        )
    }

    fun setSuggestionsVisible(visible: Boolean) {
        showingSuggestions = visible
        if (visible) {
            showingOverflow = false
            showingAi = false
        }
        sync()
    }

    /** Places the clipboard chip's row beside the microphone; [showClip] shows or hides it. */
    fun setClipRow(row: View) {
        clipRow?.let { view.removeView(it) }
        clipRow = row
        view.addView(row, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx })
        sync()
    }

    fun showClip(show: Boolean) {
        showingClip = show
        sync()
    }

    fun setUpdateRow(row: View) {
        updateRow?.let { view.removeView(it) }
        updateRow = row
        view.addView(row, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx })
        sync()
    }

    fun showUpdate(show: Boolean) {
        showingUpdate = show
        sync()
    }

    fun showToolbar() {
        showingSuggestions = false
        showingOverflow = false
        showingAi = false
        sync()
    }

    /** The AI row's status line ([text] null clears it), whether «برگردان» is offered, and the server button. */
    fun setAiState(text: String?, canRestore: Boolean, button: ServerActionState.Button = ServerActionState.Button.NONE) {
        aiStatus.text = text.orEmpty()
        aiRestore.visibility = if (canRestore) View.VISIBLE else View.GONE
        aiServerAction = button
        aiServerButton.text = button.label
        aiServerButton.visibility = if (button == ServerActionState.Button.NONE) View.GONE else View.VISIBLE
    }

    private fun closeAi() {
        showingAi = false
        sync()
    }

    /** The «میرزا» button is there (false in a password field: kept in place, not shown, not tappable; D-5). */
    fun setAiAvailable(available: Boolean) {
        aiButton?.visibility = if (available) View.VISIBLE else View.INVISIBLE
        if (!available && showingAi) closeAi()
    }

    fun setIncognito(active: Boolean) {
        incognitoActive = active
        incognitoView?.setTextColor(if (active) palette.accent else palette.icon)
    }

    private fun toggleOverflow() {
        showingOverflow = !showingOverflow
        if (showingOverflow) {
            setDigitAction(null)
            onOverflowOpen()
        }
        sync()
    }

    /** Shows the digit conversion in «بیشتر» with [label], or hides it (null). */
    fun setDigitAction(label: String?) {
        digitView.text = label.orEmpty()
        digitView.contentDescription = label
        digitView.visibility = if (label == null) View.GONE else View.VISIBLE
    }

    private fun closeOverflow() {
        if (!showingOverflow) return
        showingOverflow = false
        sync()
    }

    /** Runs after the rows changed (the update bar learns whether its row is really on screen). */
    var onRowsShown: () -> Unit = {}

    private fun sync() {
        syncRows()
        onRowsShown()
    }

    private fun syncRows() {
        primaryRow.visibility = View.GONE
        overflowRow.visibility = View.GONE
        aiRow.visibility = View.GONE
        clipRow?.visibility = View.GONE
        updateRow?.visibility = View.GONE
        when {
            showingSuggestions -> view.setBackgroundColor(Color.TRANSPARENT)
            showingOverflow -> overflowRow.visibility = View.VISIBLE
            showingAi -> aiRow.visibility = View.VISIBLE
            showingClip && clipRow != null -> clipRow?.visibility = View.VISIBLE
            showingUpdate && updateRow != null -> updateRow?.visibility = View.VISIBLE
            else -> primaryRow.visibility = View.VISIBLE
        }
    }

    private fun makeIconButton(
        iconRes: Int,
        description: String,
        tint: Int = palette.icon,
        onClick: () -> Unit,
    ): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        scaleType = ImageView.ScaleType.CENTER
        setColorFilter(tint)
        contentDescription = description
        isClickable = true
        isFocusable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        }
    }

    private fun makeOverflowChip(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        textSize = 11f
        gravity = Gravity.CENTER
        maxLines = 1
        setTextColor(palette.icon)
        setPadding(context.dp(2), 0, context.dp(2), 0)
        isClickable = true
        isFocusable = true
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        }
    }

    private fun iconFor(action: ToolbarAction): Int = when (action) {
        // Mirza's design system: the Solar set of the Mirza panel, solid style for actions (dictation IconView).
        ToolbarAction.EMOJI -> KbR.drawable.sol_emoji
        ToolbarAction.CLIPBOARD -> DictR.drawable.sol_copy
        ToolbarAction.AI -> DictR.drawable.sol_sparkles
        ToolbarAction.MORE -> DictR.drawable.sol_more
        ToolbarAction.MIC -> KbR.drawable.mirza_mic_line
    }

    private fun descriptionFor(action: ToolbarAction): String = when (action) {
        ToolbarAction.EMOJI -> tr("ایموجی", "Emoji")
        ToolbarAction.CLIPBOARD -> tr("کلیپ‌بورد", "Clipboard")
        ToolbarAction.AI -> tr("هوش مصنوعی میرزا", "Mirza AI")
        ToolbarAction.MORE -> tr("بیشتر", "More")
        ToolbarAction.MIC -> tr("حالت صوتی", "Voice mode")
    }

    private fun labelFor(action: OverflowAction): String = when (action) {
        OverflowAction.ONE_HANDED -> tr("یک‌دستی", "1-hand")
        OverflowAction.UNDO -> tr("برگرد", "Undo")
        OverflowAction.REDO -> tr("دوباره", "Redo")
        OverflowAction.INCOGNITO -> tr("خصوصی", "Private")
        OverflowAction.TEXT_SELECT -> tr("انتخاب", "Select")
        OverflowAction.SETTINGS -> tr("تنظیمات", "Settings")
        OverflowAction.CONVERT_DIGITS -> tr("عدد", "Digits")
    }

    companion object {
        const val MIC_WIDTH_DP = 52
    }
}
