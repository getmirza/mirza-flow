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
 * - Idle state: exactly 5 default buttons — Emoji, Clipboard, Settings, More (…), and Mic in the corner.
 * - Overflow state («بیشتر»): One-handed, Undo, Redo, Incognito, Text select, Keyboard settings, Close.
 * - Suggestions state (while typing): hides the left buttons so the underlying CandidateView shows up to
 *   3 evenly-spaced suggestions, while keeping the Mic button pinned in the corner to return to voice.
 */
class MirzaTopBar(
    private val context: Context,
    private val palette: TopBarPalette,
    private val onToolbarAction: (ToolbarAction) -> Unit,
    private val onOverflowAction: (OverflowAction) -> Unit,
) {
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

    private val micButton: ImageView
    private var showingSuggestions = false
    private var showingOverflow = false
    private var incognitoActive = false
    private var incognitoView: TextView? = null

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
                    } else {
                        onToolbarAction(action)
                    }
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
            )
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
        overflowRow.addView(
            overflowContent,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                marginEnd = micSlotWidthPx
            },
        )

        // Pinned 5th button: Microphone, always in the corner to switch back to voice mode.
        // Voice first (owner, 22 Nov): the microphone is the only coloured button on the keyboard, a filled circle in
        // Mirza's blue as on the voice screen, so going back to voice is always one obvious tap.
        micButton = makeIconButton(DictR.drawable.sol_mic, tr("حالت صوتی", "Voice mode"), tint = Color.WHITE) {
            closeOverflow()
            onToolbarAction(ToolbarAction.MIC)
        }.apply {
            background = android.graphics.drawable.InsetDrawable(
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(app.getmirza.qalam.MirzaTokens.primary.main)
                },
                context.dp(10), context.dp(2), context.dp(10), context.dp(2),
            )
        }

        primaryRow.setBackgroundColor(palette.background)
        overflowRow.setBackgroundColor(palette.background)

        view.addView(primaryRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.addView(overflowRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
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
        if (visible) showingOverflow = false
        sync()
    }

    fun showToolbar() {
        showingSuggestions = false
        showingOverflow = false
        sync()
    }

    fun setIncognito(active: Boolean) {
        incognitoActive = active
        incognitoView?.setTextColor(if (active) palette.accent else palette.icon)
    }

    private fun toggleOverflow() {
        showingOverflow = !showingOverflow
        sync()
    }

    private fun closeOverflow() {
        if (!showingOverflow) return
        showingOverflow = false
        sync()
    }

    private fun sync() {
        if (showingSuggestions) {
            primaryRow.visibility = View.GONE
            overflowRow.visibility = View.GONE
            view.setBackgroundColor(Color.TRANSPARENT)
        } else if (showingOverflow) {
            primaryRow.visibility = View.GONE
            overflowRow.visibility = View.VISIBLE
        } else {
            primaryRow.visibility = View.VISIBLE
            overflowRow.visibility = View.GONE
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
        // Thin outline icons (Solar Linear), as on Gboard and Samsung's bars (owner, 22 Nov: change the icon pack).
        ToolbarAction.EMOJI -> KbR.drawable.sol_l_emoji
        ToolbarAction.CLIPBOARD -> KbR.drawable.sol_l_copy
        ToolbarAction.SETTINGS -> KbR.drawable.sol_l_settings
        ToolbarAction.MORE -> KbR.drawable.sol_l_more
        ToolbarAction.MIC -> KbR.drawable.sol_l_mic
    }

    private fun descriptionFor(action: ToolbarAction): String = when (action) {
        ToolbarAction.EMOJI -> tr("ایموجی", "Emoji")
        ToolbarAction.CLIPBOARD -> tr("کلیپ‌بورد", "Clipboard")
        ToolbarAction.SETTINGS -> tr("تنظیمات", "Settings")
        ToolbarAction.MORE -> tr("بیشتر", "More")
        ToolbarAction.MIC -> tr("حالت صوتی", "Voice mode")
    }

    private fun labelFor(action: OverflowAction): String = when (action) {
        OverflowAction.ONE_HANDED -> tr("یک‌دستی", "1-hand")
        OverflowAction.UNDO -> tr("برگرد", "Undo")
        OverflowAction.REDO -> tr("دوباره", "Redo")
        OverflowAction.INCOGNITO -> tr("خصوصی", "Private")
        OverflowAction.TEXT_SELECT -> tr("انتخاب", "Select")
        OverflowAction.KEYBOARD_SETTINGS -> tr("چیدمان", "Keys")
    }

    companion object {
        const val MIC_WIDTH_DP = 52
    }
}
