package app.getmirza.keyboard.full

import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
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
import app.getmirza.qalam.RemoteFlags
import app.getmirza.qalam.dp
import app.getmirza.qalam.tr

/** Colours for [MirzaTopBar], unified with MirzaDarkTheme (#14181F) and MirzaLightTheme (#E8EDF4). */
data class TopBarPalette(
    val background: Int,
    val border: Int,
    val icon: Int,
    val accent: Int,
    /** The pill behind the button of the page that is open. */
    val pill: Int,
) {
    companion object {
        val LIGHT = TopBarPalette(
            // The voice keyboard's Gboard-like greys (dictation KeyboardTheme) and Mirza's blue.
            background = 0xFFE8EAED.toInt(),
            border = 0xFFDADCE0.toInt(),
            icon = 0xFF444746.toInt(),
            accent = 0xFF3366FF.toInt(),
            pill = 0xFFDADCE0.toInt(),
        )
        val DARK = TopBarPalette(
            background = 0xFF1A1C1E.toInt(),
            border = 0xFF3C4043.toInt(),
            icon = 0xFFE8EAED.toInt(),
            accent = 0xFF84A9FF.toInt(),
            pill = 0xFF3C4043.toInt(),
        )
        /** High contrast (spec م۸): black on white, white on black; the microphone keeps a blue that passes 4.5:1. */
        val HIGH_CONTRAST_LIGHT = TopBarPalette(
            background = 0xFFFFFFFF.toInt(),
            border = 0xFF000000.toInt(),
            icon = 0xFF000000.toInt(),
            accent = 0xFF0033CC.toInt(),
            pill = 0xFFDADCE0.toInt(), // 15:1 under the black icon (the border is black: a black pill hid it)
        )
        val HIGH_CONTRAST_DARK = TopBarPalette(
            background = 0xFF000000.toInt(),
            border = 0xFFFFFFFF.toInt(),
            icon = 0xFFFFFFFF.toInt(),
            accent = 0xFF8AB4FF.toInt(),
            pill = 0xFF3C4043.toInt(), // 10:1 under the white icon
        )
    }
}

/**
 * The top strip of Mirza's full keyboard (owner decision, 2026-11-22):
 * - Idle state: exactly 5 default buttons — More (…) at the left edge (owner, 28 Nov), Emoji, Clipboard, Mirza AI,
 *   and Mic in the right corner, where the voice screen has its keyboard key.
 * - Overflow state («بیشتر»): One-handed, Undo, Redo, Incognito, Text select, Settings, Close.
 * - AI state («میرزا», owner 24 Nov): tidy the text («مرتب کن»), put the text back («برگردان»), and a status line;
 *   V4: «لحن» (four choices), «ترجمه», «فهرست»; their answer is a proposal with «بگذار» and «نه».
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
    /** A symbol in the symbols row was tapped (spec م۲). */
    private val onSymbol: (String) -> Unit = {},
    /** «کد» at the end of the symbols row was tapped (spec پ۱۶): the code page opens. Null: no such chip. */
    private val onCodePage: (() -> Unit)? = null,
    /** A rewrite chip of the «میرزا» row was tapped (V4): a tone, English or bullets. */
    private val onRewrite: (MirzaRewrite) -> Unit = {},
    /** The languages «ترجمه» offers for the text now in the field (owner, 20 Dec 2026). */
    private val translateChoices: () -> List<MirzaTranslateTargets.Target> = { emptyList() },
    /** A language was chosen under «ترجمه». */
    private val onTranslate: (MirzaTranslateTargets.Target) -> Unit = {},
    /** «نویسنده»: the kind of text the person picked (a [MirzaAiRow.Kind.WRITER] option). */
    private val onWrite: (MirzaTranslateTargets.Target) -> Unit = {},
    /** «مثل خودم» is offered now (K3): «لحن‌یاد» is on and this app has enough of the person's typing. */
    private val ownToneOffered: () -> Boolean = { false },
) {
    /**
     * OPEN: the row was opened. SIGN_IN and CANCEL: the row's server button ([ServerActionState.Button]). ACCEPT and
     * REJECT: «بگذار» and «نه» of a proposal (V4); REJECT also when the row closes while a proposal shows.
     */
    enum class AiAction { OPEN, TIDY, RESTORE, SIGN_IN, CANCEL, ACCEPT, REJECT, USE_PERSIAN, CLOSE }

    val micSlotWidthPx: Int = context.dp(MIC_WIDTH_DP)

    /** The room the start-edge toggle takes while suggestions can show (the strip and the rows start after it). */
    val toggleSlotWidthPx: Int = context.dp(TOGGLE_WIDTH_DP)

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
    /** The person's most-used symbols while a symbols page is open (spec م۲, Samsung's bar); [setSymbols]. */
    private val symbolRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        visibility = View.GONE
    }
    private var symbols: List<String> = emptyList()
    private var symbolsOpen = false
    private val aiStatus: TextView
    private val aiTidy: TextView
    private val aiRestore: TextView
    /** «لحن», «ترجمه», «فهرست» (V4): only while the status line is empty and [rewritesOffered]. */
    private val aiRewrites = mutableListOf<TextView>()
    /** The four tone choices, in place of the actions while «لحن» is open. */
    private val aiTones = mutableListOf<TextView>()
    /** «مثل خودم» (K3), after the four tones, only while [ownToneOffered]. */
    private var aiOwnTone: TextView? = null
    private val aiAccept: TextView
    private val aiReject: TextView
    private var toneOpen = false
    /** The language choices under «ترجمه», in place of the actions while open. */
    private val aiLangs = mutableListOf<TextView>()
    private val langTargets = arrayOfNulls<MirzaTranslateTargets.Target>(MirzaTranslateTargets.MAX)
    private var langOpen = false
    /** What a tap on a language chip does: translate into it, or write a text of that kind. */
    private var optionPick: (MirzaTranslateTargets.Target) -> Unit = {}
    /** The proposal the row offers now (V4); null: none. */
    private var comparing = false
    private var hasRewrite = false
    private var usePersian = false
    private var rewriteRunning = false
    private var rewritesOffered = true
    /** The status line's message (empty: none) and whether «برگردان» is offered ([setAiState]). */
    private var statusText = ""
    private var restoreOffered = false
    private val aiServerButton: TextView
    private var aiServerAction = ServerActionState.Button.NONE

    private val micButton: ImageView
    /** The start-edge toggle (owner, 26 Nov): between the suggestions and the tool buttons while typing. */
    private val suggestionToggle: ImageView
    /**
     * The toggle's two arrows, each made once (owner, 14 Dec 2026: the keys feel slow). They swap at each word: after a
     * space and at its first letter, inside the key's handling; a new drawable from its resource each time was the
     * costliest step of the space.
     */
    private val chevronEnd by lazy(LazyThreadSafetyMode.NONE) { context.getDrawable(DictR.drawable.sol_chevron_end) }
    private val chevronStart by lazy(LazyThreadSafetyMode.NONE) { context.getDrawable(DictR.drawable.sol_chevron_start) }
    /** Suggestions can show now (the engine has some and the cursor is on a word). */
    private var suggestionsAllowed = false
    /** The person asked for the tool buttons over the suggestions; the next typed letter gives the suggestions back. */
    private var toolsOnPurpose = false
    /** The suggestions were showing at the last [sync] (null before the first one). */
    private var lastShowSuggestions: Boolean? = null
    /** The toggle offered the tools at the last [sync] (null before the first one). */
    private var lastToolsOffered: Boolean? = null
    /** A page below the bar is open: the bar keeps the tools, even when suggestions arrive (the page's button stays). */
    private var pageOpen = false
    /** The tool buttons that open a page below the bar (emoji, clipboard): tinted while their page is open. */
    private val pageButtons = mutableMapOf<ToolbarAction, ImageView>()
    private var showingOverflow = false
    private var showingAi = false
    /** The clipboard's «ready» chip row ([MirzaClipChipView]), shown in place of the buttons while it is offered. */
    private var clipRow: View? = null
    private var showingClip = false
    /** The update chip's row ([MirzaUpdateBar], U1): after typing and the clipboard chip, before the buttons. */
    private var updateRow: View? = null
    private var aiButton: View? = null
    private var showingUpdate = false
    /** The occasion's chip row ([MirzaOccasionBar], spec ه۳): after the update chip, before the buttons. */
    private var occasionRow: View? = null
    private var showingOccasion = false
    /** The store rating strip ([MirzaRatingBar]): lowest priority, after the occasion chip, before the buttons. */
    private var ratingRow: View? = null
    private var showingRating = false
    private var onRatingShown: (() -> Unit)? = null
    /** The English model's offer ([MirzaEnglishOfferBar]): after the occasion chip, before the rating strip. */
    private var privateRow: View? = null
    private var hintRow: View? = null
    private var showingPrivate = false
    private var offerRow: View? = null
    private var showingOffer = false
    /** The code-mode row (spec پ۱۷): on the code page in place of the symbols, and as an offer in a terminal app. */
    private var codeRow: View? = null
    private var showingCode = false
    private var codeOverSuggestions = false
    /** «شعر و پیام» in «بیشتر» (spec ه۵); not in a private or sensitive field. */
    private var iranianTextsView: View? = null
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

        // Four left toolbar buttons, «⋯» first (the 5th button is the pinned Mic on the right edge).
        val leftActions = MirzaToolbarSpec.DEFAULT_ACTIONS.filter { it != ToolbarAction.MIC }
        for (action in leftActions) {
            val button = makeIconButton(iconFor(action), descriptionFor(action)) {
                if (action == ToolbarAction.MORE) {
                    toggleOverflow()
                } else if (action == ToolbarAction.AI) {
                    openAi()
                    onAiAction(AiAction.OPEN)
                } else {
                    onToolbarAction(action)
                }
            }
            if (action == ToolbarAction.EMOJI || action == ToolbarAction.CLIPBOARD) pageButtons[action] = button
            // «⋯» has the corner's width, as on the voice screen and as the button that closes its row.
            primaryContainer.addView(
                button,
                if (action == ToolbarAction.MORE) LinearLayout.LayoutParams(micSlotWidthPx, LinearLayout.LayoutParams.MATCH_PARENT)
                else LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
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
        // The row's first button has the icon of the one that opened it («بیشتر») and closes the row (owner, 26 Nov).
        overflowContent.addView(
            makeIconButton(DictR.drawable.sol_more, tr("بستن", "Close")) { closeOverflow() },
            LinearLayout.LayoutParams(micSlotWidthPx, LinearLayout.LayoutParams.MATCH_PARENT),
        )
        for (action in MirzaToolbarSpec.OVERFLOW_ACTIONS) {
            // Floating is for sideways only; while floating, the handle under the box docks the keyboard again.
            if (action == OverflowAction.FLOATING && (!app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.FLOATING) || !MirzaFloating.landscape(context) || AnyKeyboardViewBase.sMirzaBoxWidth > 0)) continue
            val btn = makeMoreEntry(labelFor(action), overflowIcon(action), action == OverflowAction.REDO) {
                closeOverflow()
                onOverflowAction(action)
            }
            if (action == OverflowAction.INCOGNITO) incognitoView = btn
            if (action == OverflowAction.IRANIAN_TEXTS) iranianTextsView = btn
            if (action == OverflowAction.CODE_PAGE) btn.contentDescription = tr("صفحه‌ی کد", "Code page")
            if (action == OverflowAction.REPORT_PROBLEM) btn.contentDescription = MirzaDiagReportActivity.TITLE
            overflowContent.addView(
                btn,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
            )
        }
        digitView = makeMoreEntry("", DictR.drawable.sol_translate) {
            closeOverflow()
            onOverflowAction(OverflowAction.CONVERT_DIGITS)
        }.apply {
            setTextColor(palette.accent)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(palette.accent)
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

        // AI row («میرزا»), right to left: tidy, the rewrites (or the tone choices, or a proposal's «بگذار» and «نه»),
        // put back, the status line, then close by the microphone's side. Each chip shows a top icon above its label,
        // matching the «بیشتر» row.
        aiTidy = makeAiEntry(tr("مرتب کن", "Tidy"), rewriteIcon(MirzaRewrite.TIDY)) { onAiAction(AiAction.TIDY) }
        // Owner, 20 Dec 2026: one of the row's chips, same size and spacing as the others, not a separate fixed-width item.
        aiRow.addView(aiTidy, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        buildAiChips()
        // The row's settings can change after the bar is built (an over-the-air pack): its chips are made again.
        MirzaAiRow.onChange = { android.os.Handler(android.os.Looper.getMainLooper()).post { buildAiChips(); syncAi() } }
        aiAccept = makeAiEntry(tr("بگذار", "Use it"), DictR.drawable.sol_check) { onAiAction(AiAction.ACCEPT) }.apply {
            setTextColor(palette.accent)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            visibility = View.GONE
        }
        aiRow.addView(aiAccept, LinearLayout.LayoutParams(context.dp(56), LinearLayout.LayoutParams.MATCH_PARENT))
        aiReject = makeAiEntry(tr("نه", "No"), DictR.drawable.sol_close) { onAiAction(if (usePersian) AiAction.USE_PERSIAN else AiAction.REJECT) }.apply {
            visibility = View.GONE
        }
        aiRow.addView(aiReject, LinearLayout.LayoutParams(context.dp(72), LinearLayout.LayoutParams.MATCH_PARENT))
        // «ورود» or «لغو» (spec ب۶), in Mirza's blue so it reads as the one thing to do.
        aiServerButton = makeAiEntry("", null) {
            when (aiServerAction) {
                ServerActionState.Button.SIGN_IN -> onAiAction(AiAction.SIGN_IN)
                ServerActionState.Button.CANCEL -> onAiAction(AiAction.CANCEL)
                ServerActionState.Button.NONE -> Unit
            }
        }.apply {
            setTextColor(palette.accent)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            visibility = View.GONE
        }
        aiRow.addView(aiServerButton, LinearLayout.LayoutParams(context.dp(56), LinearLayout.LayoutParams.MATCH_PARENT))
        aiRestore = makeAiEntry(tr("برگردان", "Undo"), DictR.drawable.sol_undo) { onAiAction(AiAction.RESTORE) }.apply {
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
        // The row's last button has the icon of «میرزا», the one that opened it; it closes the row (owner, 26 Nov).
        // From the tone choices it goes back to the actions; a proposal shown when the row closes is «نه» (V4).
        aiRow.addView(
            makeIconButton(DictR.drawable.sol_sparkles, tr("بستن", "Close")) { if (toneOpen || langOpen) { toneOpen = false; langOpen = false; syncAi() } else closeAi() },
            LinearLayout.LayoutParams(context.dp(40), LinearLayout.LayoutParams.MATCH_PARENT),
        )
        syncAi()

        primaryRow.setBackgroundColor(palette.background)
        overflowRow.setBackgroundColor(palette.background)
        aiRow.setBackgroundColor(palette.background)
        symbolRow.setBackgroundColor(palette.background)

        view.addView(primaryRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.addView(overflowRow, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view.addView(
            aiRow,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply {
                rightMargin = micSlotWidthPx // the row is right to left: "end" would be its left side
            },
        )
        view.addView(
            symbolRow,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx },
        )
        view.addView(
            micButton,
            FrameLayout.LayoutParams(micSlotWidthPx, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.END or Gravity.CENTER_VERTICAL),
        )
        suggestionToggle = makeIconButton(DictR.drawable.sol_chevron_end, tr("ابزارها", "Tools")) { toggleTools() }
        view.addView(
            suggestionToggle,
            FrameLayout.LayoutParams(toggleSlotWidthPx, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START or Gravity.CENTER_VERTICAL),
        )
        // Subtle top border separating the keyboard cleanly from the app behind it.
        view.addView(
            View(context).apply { setBackgroundColor(palette.border) },
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, context.dp(1), Gravity.TOP),
        )
    }

    fun setSuggestionsVisible(visible: Boolean) {
        suggestionsAllowed = visible
        if (!visible) toolsOnPurpose = false
        if (visible) {
            showingOverflow = false
            if (!comparing && !rewriteRunning) showingAi = false
        }
        sync()
    }

    /** The toggle at the start edge: the tool buttons show over the suggestions, or the suggestions come back. */
    private fun toggleTools() {
        toolsOnPurpose = !toolsOnPurpose
        sync()
    }

    /** A letter, digit or space was typed: the suggestions come back, even after the tool buttons were chosen. */
    fun onTyped() {
        if (!toolsOnPurpose) return
        toolsOnPurpose = false
        sync()
    }

    /**
     * The page below the bar that [action] opens is shown (its button gets a grey pill, not a colour: only the microphone
     * is coloured, owner's look rule ظ۴) or closed (null).
     */
    fun setOpenPage(action: ToolbarAction?) {
        pageOpen = action != null
        for ((a, button) in pageButtons) {
            button.background = if (a == action) GradientDrawable().apply {
                cornerRadius = context.dp(14).toFloat()
                setColor(palette.pill)
            } else null
        }
        sync()
    }

    /** «بیشتر» and the «میرزا» row close; the tool buttons show. */
    fun closeRows() {
        showingOverflow = false
        showingAi = false
        sync()
    }

    /** Places the clipboard chip's row beside the microphone; [showClip] shows or hides it. */
    fun setClipRow(row: View) {
        clipRow?.let { view.removeView(it) }
        clipRow = row
        view.addView(row, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx })
        sync()
    }

    /**
     * A symbols page opened with [list] (the most used first) or closed (null). The row shows in place of the tool
     * buttons; the start-edge toggle brings the buttons, as over the suggestions. Buttons are made again only when the
     * list changes (a page opening, never a key press).
     */
    fun setSymbols(list: List<String>?) {
        // Only a symbols page that was open and closes ends the person's choice of tools; every letters keyboard set
        // (a language switch) calls this with null too (review of #85).
        if (list == null && symbolsOpen) toolsOnPurpose = false
        symbolsOpen = list != null
        if (list != null && list != symbols) {
            symbols = list
            symbolRow.removeAllViews()
            for (symbol in list) {
                symbolRow.addView(
                    makeOverflowChip(symbol) { onSymbol(symbol) }.apply { textSize = 18f },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f),
                )
            }
            onCodePage?.let { open ->
                symbolRow.addView(
                    makeOverflowChip(tr("کد", "Code")) { open() }.apply { textSize = 13f; contentDescription = tr("صفحه‌ی کد", "Code page") },
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1.2f),
                )
            }
        }
        sync()
    }

    /** Places the code-mode row ([MirzaCodeChipView], spec پ۱۷) beside the microphone; [showCode] shows or hides it. */
    fun setCodeRow(row: View) {
        codeRow?.let { view.removeView(it) }
        codeRow = row
        view.addView(row, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx })
        sync()
    }

    /** [overSuggestions]: the row is a state the person must see (an armed Ctrl), so it stands in place of the suggestions too. */
    fun showCode(show: Boolean, overSuggestions: Boolean = false) {
        val resetTools = show && toolsOnPurpose
        if (showingCode == show && codeOverSuggestions == overSuggestions && !resetTools) return
        showingCode = show
        codeOverSuggestions = overSuggestions
        if (show) toolsOnPurpose = false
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

    fun setOccasionRow(row: View) {
        occasionRow?.let { view.removeView(it) }
        occasionRow = row
        view.addView(row, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx })
        sync()
    }

    fun showOccasion(show: Boolean) {
        if (showingOccasion == show) return
        showingOccasion = show
        sync()
    }

    fun setRatingRow(row: View, onShown: (() -> Unit)? = null) {
        ratingRow?.let { view.removeView(it) }
        ratingRow = row
        onRatingShown = onShown
        view.addView(row, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx })
        sync()
    }

    fun showRating(show: Boolean) {
        if (showingRating == show) return
        showingRating = show
        sync()
    }

    /** The person's private mode ([MirzaPrivateBar]): it stands in place of the tools, and the toggle still gives them. */
    /** The writing reminder ([MirzaWritingHint]) over the next-word suggestions; null: gone. */
    fun showHint(row: View?) {
        if (row == null && hintRow == null) return
        hintRow?.let { view.removeView(it) }
        hintRow = row
        row?.let { view.addView(it, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx }) }
        sync()
    }

    fun setPrivateRow(row: View) {
        privateRow?.let { view.removeView(it) }
        privateRow = row
        view.addView(row, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx })
        sync()
    }

    fun showPrivate(show: Boolean) {
        @Suppress("NAME_SHADOWING") val show = show && RemoteFlags.on(RemoteFlags.PRIVATE_NOTICE)
        if (showingPrivate == show) return
        showingPrivate = show
        toolsOnPurpose = false
        sync()
    }

    fun setOfferRow(row: View) {
        offerRow?.let { view.removeView(it) }
        offerRow = row
        view.addView(row, 1, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx })
        sync()
    }

    /** True when the offer's row is the one in sight now: a row before it (a chip, the tools) may hold the bar. */
    fun showOffer(show: Boolean): Boolean {
        if (showingOffer != show) {
            showingOffer = show
            sync()
        }
        return show && offerRow?.visibility == View.VISIBLE && noticeRow?.visibility != View.VISIBLE
    }

    /**
     * A short line in place of the row (owner, 2 Dec: why swipe does not work here); null takes it away. It wins over
     * every row while it shows, so the person sees it.
     */
    private var noticeRow: TextView? = null

    fun showNotice(text: String?, onClick: (() -> Unit)? = null) {
        if (text == null) {
            if (noticeRow?.visibility != View.VISIBLE) return
            noticeRow?.visibility = View.GONE
            noticeRow?.text = ""
            sync()
            return
        }
        val row = noticeRow ?: TextView(context).apply {
            setTextColor(palette.icon)
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            textDirection = View.TEXT_DIRECTION_RTL
            maxLines = 2
            setPadding(context.dp(12), 0, context.dp(12), 0)
            setBackgroundColor(palette.background)
            tag = NOTICE_TAG
            view.addView(this, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT).apply { rightMargin = micSlotWidthPx })
        }.also { noticeRow = it }
        row.text = text
        row.contentDescription = text
        // A notice with an action (the models reminder) is a button; the others only say something.
        row.isClickable = onClick != null
        row.setOnClickListener(onClick?.let { action -> View.OnClickListener { showNotice(null); action() } })
        row.visibility = View.VISIBLE
        row.bringToFront()
        row.announceForAccessibility(text)
    }

    fun setIranianTextsAvailable(available: Boolean) {
        iranianTextsView?.visibility = if (available) View.VISIBLE else View.GONE
    }

    fun showToolbar() {
        suggestionsAllowed = false
        toolsOnPurpose = false
        showingOverflow = false
        showingAi = false
        sync()
    }

    /** Clears the status line [fadeAfterMs] set, unless another state has replaced it since (card 114). */
    private val fadeStatus = Runnable { setAiState(null, restoreOffered) }
    private val fadeHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * The AI row's status line ([text] null clears it), whether «برگردان» is offered, and the server button. With
     * [fadeAfterMs] the line goes away by itself and the row's actions come back (card 114: «اول چیزی بنویسید» stayed
     * 50 s and hid «لحن», «ترجمه» and «فهرست»).
     */
    fun setAiState(
        text: String?,
        canRestore: Boolean,
        button: ServerActionState.Button = ServerActionState.Button.NONE,
        fadeAfterMs: Long = 0,
    ) {
        fadeHandler.removeCallbacks(fadeStatus)
        if (fadeAfterMs > 0) fadeHandler.postDelayed(fadeStatus, fadeAfterMs)
        leaveIdea()
        aiReject.text = tr("نه", "No")
        aiReject.contentDescription = aiReject.text
        comparing = false
        rewriteRunning = false
        toneOpen = false
        langOpen = false
        statusText = text.orEmpty()
        restoreOffered = canRestore
        aiServerAction = button
        aiServerButton.text = button.label
        aiServerButton.contentDescription = button.label
        val serverIcon = when (button) {
            ServerActionState.Button.SIGN_IN -> DictR.drawable.sol_account
            ServerActionState.Button.CANCEL -> DictR.drawable.sol_close
            ServerActionState.Button.NONE -> null
        }
        setEntryIcon(aiServerButton, serverIcon, color = palette.accent)
        syncAi()
    }

    fun openAi() {
        showingOverflow = false
        showingAi = true
        sync()
    }

    val isAiOpen: Boolean get() = showingAi

    fun showRewriteRunning(text: String, button: ServerActionState.Button) {
        setAiState(text, false, button)
        rewriteRunning = true
        sync()
    }

    /**
     * «نویسنده» before any text (owner, 20 Dec 2026, like Samsung's box): the person writes the idea in the field, then
     * «بنویس» runs it. The row shows what to do, with «بنویس» and «انصراف» where a proposal has «بگذار» and «نه».
     */
    fun showIdea(kindLabel: String, typed: String = "") {
        fadeHandler.removeCallbacks(fadeStatus)
        comparing = true
        rewriteRunning = false
        toneOpen = false
        langOpen = false
        hasRewrite = true
        usePersian = false
        ideaShown = true
        statusText = typed.ifEmpty { tr("ایده‌ات را بنویس… ($kindLabel)", "Write your idea… ($kindLabel)") }
        aiAccept.text = tr("بنویس", "Write")
        aiAccept.contentDescription = aiAccept.text
        aiReject.text = tr("انصراف", "Cancel")
        aiReject.contentDescription = aiReject.text
        syncAi()
        sync()
    }

    private var ideaShown = false

    /** The labels of a proposal's buttons come back when the idea box is left. */
    private fun leaveIdea() {
        if (!ideaShown) return
        ideaShown = false
        aiAccept.text = tr("بگذار", "Use it")
        aiAccept.contentDescription = aiAccept.text
    }

    fun showProposal(hasRewrite: Boolean, usePersian: Boolean) {
        fadeHandler.removeCallbacks(fadeStatus)
        leaveIdea()
        comparing = true
        rewriteRunning = false
        toneOpen = false
        langOpen = false
        this.hasRewrite = hasRewrite
        this.usePersian = usePersian
        aiReject.text = if (usePersian) tr("متن فارسی", "Use Persian") else tr("نه", "No")
        aiReject.contentDescription = aiReject.text
        syncAi()
        sync()
    }

    /** «لحن», «ترجمه» and «فهرست» are offered (false in private mode or a sensitive field: nothing is sent; V4). */
    /** The field has no text: only the writer is offered, with a line that says why the others are not (a user, 20 Dec 2026). */
    fun setFieldEmpty(empty: Boolean) {
        if (fieldEmpty == empty) return
        fieldEmpty = empty
        syncAi()
    }

    private var fieldEmpty = false

    fun setRewritesOffered(offered: Boolean) {
        if (rewritesOffered == offered) return
        rewritesOffered = offered
        if (!offered) { toneOpen = false; langOpen = false }
        syncAi()
    }

    /**
     * Which of the row's views show. The rewrites only beside an empty status line: a message has the row's room, so it
     * shows whole beside its button on a 320 dp phone (MirzaAiRowWidthTest). Without a message the chips share the row.
     */
    private fun syncAi() {
        val actions = !comparing && !toneOpen && !langOpen
        val quiet = statusText.isEmpty()
        // No text to work on: the line says so beside «نویسنده», the one option that starts from nothing.
        val emptyHint = quiet && actions && fieldEmpty && rewritesOffered
        fun View.show(on: Boolean) { visibility = if (on) View.VISIBLE else View.GONE }
        // Owner, 20 Dec 2026: once any command is chosen (running, a message, a proposal) «مرتب کن» goes; it shows only in the idle row.
        aiTidy.show(actions && quiet && TIDY_BUTTON)
        val chips = MirzaAiRow.current.chips
        aiRewrites.forEachIndexed { i, v ->
            val writer = chips.getOrNull(i)?.kind == MirzaAiRow.Kind.WRITER
            v.show(actions && quiet && rewritesOffered && (!fieldEmpty || writer) && chipAllowed(chips.getOrNull(i)?.kind))
        }
        aiTones.forEach { it.show(toneOpen && !comparing) }
        aiOwnTone?.show(toneOpen && !comparing && ownToneOffered())
        aiLangs.forEachIndexed { i, v -> v.show(langOpen && !comparing && langTargets[i] != null) }
        aiAccept.show(comparing && hasRewrite)
        aiReject.show(comparing)
        aiServerButton.show((actions || !hasRewrite && comparing) && aiServerAction != ServerActionState.Button.NONE)
        aiRestore.show(actions && restoreOffered)
        aiStatus.text = if (emptyHint) tr("برای کارهای دیگر، یک متن اولیه بنویسید", "For other actions, write some starting text") else statusText
        aiStatus.show(!toneOpen && !langOpen && (!quiet || emptyHint) && (!comparing || !hasRewrite || ideaShown))
        // «مرتب کن» keeps one width, so it stays in its place with a message or without (card 114: it jumped). «برگردان»
        // has the old fixed width beside a message; without one it takes its text's width and a share of the rest.
        val share = toneOpen || langOpen || (quiet && !emptyHint)
        aiRestore.layoutParams = (aiRestore.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (share) LinearLayout.LayoutParams.WRAP_CONTENT else context.dp(72)
            weight = if (share) 1f else 0f
        }
    }

    /**
     * The chips between «مرتب کن» and «بگذار» as [MirzaAiRow.current] describes them: the actions, the languages, the
     * tones and «مثل خودم». Made once, and again when a new document of the row is read.
     */
    /** The server may switch one option off without a new version ([app.getmirza.qalam.RemoteFlags]). */
    private fun chipAllowed(kind: MirzaAiRow.Kind?): Boolean = when (kind) {
        MirzaAiRow.Kind.TONE -> app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.AI_TONE)
        MirzaAiRow.Kind.TRANSLATE -> app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.AI_TRANSLATE)
        MirzaAiRow.Kind.STYLE -> app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.AI_PROOFREAD)
        MirzaAiRow.Kind.WRITER -> app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.AI_WRITER)
        null -> true
    }

    private fun buildAiChips() {
        val row = MirzaAiRow.current
        (aiRewrites + aiLangs + aiTones + listOfNotNull(aiOwnTone)).forEach { aiRow.removeView(it) }
        aiRewrites.clear(); aiLangs.clear(); aiTones.clear(); aiOwnTone = null
        toneOpen = false; langOpen = false
        aiTidy.text = tr(row.tidyFa, row.tidyEn)
        var at = 1
        fun rewriteChip(label: String, iconRes: Int, onClick: () -> Unit) = makeAiEntry(label, iconRes, onClick).apply {
            visibility = View.GONE
            aiRow.addView(this, at++, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        }
        for (c in row.chips) {
            val label = tr(c.fa, c.en)
            val icon = iconRes(c.icon)
            aiRewrites += when (c.kind) {
                MirzaAiRow.Kind.TONE -> rewriteChip(label, icon) { toneOpen = true; syncAi() }
                MirzaAiRow.Kind.TRANSLATE -> rewriteChip(label, icon) { openLanguages() }
                MirzaAiRow.Kind.WRITER -> rewriteChip(label, icon) { openOptions(c.options, onWrite) }
                MirzaAiRow.Kind.STYLE -> rewriteChip(label, icon) { onRewrite(c.rewrite!!) }
            }
        }
        for (i in 0 until MirzaTranslateTargets.MAX) {
            aiLangs += rewriteChip("", iconRes("globe")) {
                val t = langTargets[i] ?: return@rewriteChip
                langOpen = false
                optionPick(t)
            }
        }
        for (t in row.tones) aiTones += rewriteChip(t.label, iconRes(t.icon)) { toneOpen = false; onRewrite(t) }
        row.own?.let { o -> aiOwnTone = rewriteChip(o.label, iconRes(o.icon)) { toneOpen = false; onRewrite(MirzaRewrite.OWN) } }
    }

    private fun openLanguages() {
        val list = translateChoices()
        if (list.isEmpty()) { onRewrite(MirzaRewrite.ENGLISH); return }
        openOptions(list, onTranslate)
    }

    /** The second level under a chip: [list] (at most [MirzaTranslateTargets.MAX]) in place of the actions; a tap calls [pick]. */
    private fun openOptions(list: List<MirzaTranslateTargets.Target>, pick: (MirzaTranslateTargets.Target) -> Unit) {
        optionPick = pick
        for (i in aiLangs.indices) {
            val t = list.getOrNull(i)
            langTargets[i] = t
            aiLangs[i].text = t?.let { MirzaTranslateTargets.label(it) }.orEmpty()
            aiLangs[i].contentDescription = aiLangs[i].text
            setEntryIcon(aiLangs[i], iconRes(t?.icon ?: "globe"), false, palette.icon)
        }
        langOpen = true
        syncAi()
    }

    private fun closeAi() {
        showingAi = false
        sync()
        onAiAction(AiAction.CLOSE)
    }

    /** The row closed (any way): the tone choices close, and a proposal it showed is «نه» (nothing written). */
    private fun aiClosed() {
        toneOpen = false
        langOpen = false
        langOpen = false
        if (!comparing) return
        comparing = false
        syncAi()
        onAiAction(AiAction.REJECT)
    }

    /** The «میرزا» button is there (false in a password field: kept in place, not shown, not tappable; D-5). */
    fun setAiAvailable(available: Boolean) {
        aiButton?.visibility = if (available) View.VISIBLE else View.INVISIBLE
        if (!available && showingAi) closeAi()
    }

    fun setIncognito(active: Boolean) {
        incognitoActive = active
        incognitoView?.setTextColor(if (active) palette.accent else palette.icon)
        incognitoView?.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(if (active) palette.accent else palette.icon)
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

    private fun sync() {
        // On a symbols page its row stands where the suggestions would (spec م۲). With no symbols (owner, 28 Nov) the
        // page shows the tools only: no word suggestions and no toggle.
        val symbolRowShown = symbolsOpen && symbols.isNotEmpty()
        val codeBanner = showingCode && !codeOverSuggestions && codeRow != null
        val privateBanner = showingPrivate && privateRow != null
        val togglable = (suggestionsAllowed && !symbolsOpen) || symbolRowShown || codeBanner || privateBanner
        val showSuggestions = suggestionsAllowed && !symbolsOpen && !toolsOnPurpose && !pageOpen && hintRow == null &&
            !(showingAi && (comparing || rewriteRunning)) && !(showingCode && codeOverSuggestions)
        // The tools the person asked for (or the open page's button) win over the chip and update rows.
        val toolsWanted = pageOpen || (togglable && toolsOnPurpose)
        // Every keystroke syncs: the icon and the background are set only when the state changes (speed, spec س).
        if (showSuggestions != lastShowSuggestions) {
            lastShowSuggestions = showSuggestions
            // Over the suggestions the bar is see-through; over every row it is the row's colour, also in the start gap.
            view.setBackgroundColor(if (showSuggestions) Color.TRANSPARENT else palette.background)
        }
        // The toggle offers the tools while the suggestions, symbols or code-mode banner show, and gives them back over the tools.
        val toolsOffered = showSuggestions || ((symbolRowShown || codeBanner || privateBanner) && !toolsOnPurpose && !pageOpen)
        if (toolsOffered != lastToolsOffered) {
            lastToolsOffered = toolsOffered
            suggestionToggle.setImageDrawable(if (toolsOffered) chevronEnd else chevronStart)
            suggestionToggle.contentDescription = when {
                toolsOffered -> tr("ابزارها", "Tools")
                symbolsOpen -> tr("نشانه‌ها", "Symbols")
                codeBanner -> tr("حالت کد", "Code mode")
                privateBanner && !suggestionsAllowed -> tr("حالت خصوصی", "Private mode")
                else -> tr("پیشنهادها", "Suggestions")
            }
        }
        val armedRow = showingCode && codeOverSuggestions && codeRow != null
        if (!showingAi && (toneOpen || comparing)) aiClosed()
        val shownRow: View? = when {
            showSuggestions -> null
            showingOverflow -> overflowRow
            showingAi -> aiRow
            // An armed Ctrl or Alt must stay in sight (K1 review 2): it wins over the tools the person chose.
            armedRow && !pageOpen -> codeRow
            toolsWanted -> primaryRow
            hintRow != null && !symbolsOpen -> hintRow // the symbols keep their row
            showingCode && codeRow != null -> codeRow
            symbolRowShown -> symbolRow
            privateBanner -> privateRow
            showingClip && clipRow != null -> clipRow
            showingUpdate && updateRow != null -> updateRow
            showingOccasion && occasionRow != null -> occasionRow
            showingOffer && offerRow != null -> offerRow
            showingRating && ratingRow != null -> ratingRow
            else -> primaryRow
        }
        // Every keystroke syncs (owner, 14 Dec 2026: the keys feel slow): a view's visibility is set only when it changes.
        // Hiding every row and showing one again asked for a layout of the whole keyboard window on each key.
        for (row in listOf(primaryRow, overflowRow, aiRow, clipRow, updateRow, occasionRow, offerRow, ratingRow, codeRow, symbolRow, privateRow, hintRow)) {
            row?.let { setShown(it, it === shownRow) }
        }
        // The toggle is there whenever suggestions can show, except while «بیشتر» or the «میرزا» row is open.
        setShown(suggestionToggle, togglable && !showingOverflow && !showingAi && !pageOpen && !armedRow)
        // The rows start after the toggle's room while suggestions can show, so the layout does not jump between them.
        val start = if (togglable) toggleSlotWidthPx else 0
        startRoom(primaryRow, start)
        startRoom(symbolRow, start)
        startRoom(overflowRow, start)
        startRoom(aiRow, start)
        clipRow?.let { startRoom(it, start) }
        updateRow?.let { startRoom(it, start) }
        occasionRow?.let { startRoom(it, start) }
        offerRow?.let { startRoom(it, start) }
        privateRow?.let { startRoom(it, start) }
        hintRow?.let { startRoom(it, start) }
        ratingRow?.let { startRoom(it, start) }
        codeRow?.let { startRoom(it, start) }
        if (shownRow === ratingRow && ratingRow != null && noticeRow?.visibility != View.VISIBLE) {
            onRatingShown?.invoke()
        }
    }

    private fun setShown(v: View, shown: Boolean) {
        val wanted = if (shown) View.VISIBLE else View.GONE
        if (v.visibility != wanted) v.visibility = wanted
    }

    private fun startRoom(row: View, start: Int) {
        val lp = row.layoutParams as? FrameLayout.LayoutParams ?: return
        if (lp.leftMargin != start) {
            lp.leftMargin = start
            row.requestLayout()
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

    /**
     * Sets or clears the 18 dp top icon of an icon-over-label entry and re-tints it with [color].
     */
    private fun setEntryIcon(view: TextView, iconRes: Int?, mirrored: Boolean = false, color: Int = palette.icon) {
        if (iconRes == null) {
            view.setCompoundDrawablesRelative(null, null, null, null)
            centerEntryVertically(view)
            return
        }
        val size = context.dp(18)
        val base = context.getDrawable(iconRes)!!.mutate()
        val icon = if (!mirrored) base else object : android.graphics.drawable.DrawableWrapper(base) {
            override fun draw(canvas: android.graphics.Canvas) {
                canvas.save()
                canvas.scale(-1f, 1f, bounds.exactCenterX(), bounds.exactCenterY())
                super.draw(canvas)
                canvas.restore()
            }
        }
        icon.setBounds(0, 0, size, size)
        view.setCompoundDrawablesRelative(null, icon, null, null)
        view.compoundDrawablePadding = context.dp(1)
        view.compoundDrawableTintList = android.content.res.ColorStateList.valueOf(color)
        centerEntryVertically(view)
    }

    /** Adjusts top padding so the optional top icon and single-line label sit vertically centered inside [view]. */
    private fun centerEntryVertically(view: TextView) {
        val h = view.height
        if (h <= 0) return
        val iconH = view.compoundDrawablesRelative[1]?.bounds?.height() ?: 0
        val group = iconH + (if (iconH > 0) view.compoundDrawablePadding else 0) + view.lineHeight
        val pad = maxOf(0, (h - group) / 2)
        if (view.paddingTop != pad) view.setPadding(view.paddingLeft, pad, view.paddingRight, 0)
    }

    /**
     * An entry with a top icon above an auto-sizing label, tagged with [entryTag] and announced via [contentDescription].
     */
    private fun makeIconEntry(
        label: String,
        iconRes: Int?,
        entryTag: String,
        mirrored: Boolean = false,
        onClick: () -> Unit,
    ): TextView = makeOverflowChip(label, onClick).apply {
        tag = entryTag
        contentDescription = label
        // A long label («شعر و پیام» / «محاوره ↔ نوشتاری») gets smaller rather than cut; the icon leaves room above and below.
        setAutoSizeTextTypeUniformWithConfiguration(7, 10, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        setEntryIcon(this, iconRes, mirrored, palette.icon)
        ellipsize = android.text.TextUtils.TruncateAt.END // the last resort on a narrow phone
        // A top icon is drawn at the top padding; this padding puts icon and label in the middle together (review).
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top == oldBottom - oldTop) return@addOnLayoutChangeListener
            v.post { centerEntryVertically(v as TextView) }
        }
    }

    /**
     * An entry of the «…» row (owner, 3 Dec: icons, not text only): the top bar's own icon above a small label, both in
     * the icon colour; the label is the screen reader's name too. [mirrored]: the icon drawn left to right reversed.
     */
    private fun makeMoreEntry(label: String, iconRes: Int, mirrored: Boolean = false, onClick: () -> Unit): TextView =
        makeIconEntry(label, iconRes, OVERFLOW_TAG, mirrored, onClick)

    /** An entry of the «میرزا» AI row, sharing the icon-above-label style with the «…» row. */
    private fun makeAiEntry(label: String, iconRes: Int?, onClick: () -> Unit): TextView =
        makeIconEntry(label, iconRes, AI_ENTRY_TAG, mirrored = false, onClick)

    /** The drawable of an icon name of [MirzaAiRow.ICONS]. */
    private fun iconRes(name: String): Int = when (name) {
        "globe" -> DictR.drawable.sol_globe
        "text" -> DictR.drawable.sol_text
        "emoji" -> KbR.drawable.sol_emoji
        "minus" -> DictR.drawable.sol_minus
        "refresh" -> DictR.drawable.sol_refresh
        "user" -> DictR.drawable.sol_user
        "chat" -> DictR.drawable.sol_chat
        "check" -> DictR.drawable.sol_check
        "mail" -> DictR.drawable.sol_mail
        "post" -> DictR.drawable.sol_post
        "reply" -> DictR.drawable.sol_reply
        "quote" -> DictR.drawable.sol_quote
        else -> DictR.drawable.sol_pencil
    }

    private fun rewriteIcon(style: MirzaRewrite): Int = iconRes(style.icon)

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

    /** The top bar's icon set (Solar) for each entry of the «…» row. */
    private fun overflowIcon(action: OverflowAction): Int = when (action) {
        OverflowAction.ONE_HANDED, OverflowAction.FLOATING -> DictR.drawable.sol_device
        OverflowAction.UNDO, OverflowAction.REDO -> DictR.drawable.sol_undo
        OverflowAction.INCOGNITO -> DictR.drawable.sol_shield
        OverflowAction.TEXT_SELECT -> DictR.drawable.sol_text
        OverflowAction.CODE_PAGE -> DictR.drawable.sol_keyboard
        OverflowAction.IRANIAN_TEXTS -> DictR.drawable.sol_bubble
        OverflowAction.SETTINGS -> DictR.drawable.sol_settings
        OverflowAction.WHATS_NEW -> DictR.drawable.sol_sparkles
        OverflowAction.REPORT_PROBLEM -> DictR.drawable.sol_bug
        OverflowAction.CONVERT_DIGITS -> DictR.drawable.sol_translate
    }

    private fun labelFor(action: OverflowAction): String = when (action) {
        OverflowAction.ONE_HANDED -> tr("یک‌دستی", "1-hand")
        OverflowAction.FLOATING -> tr("شناور", "Float")
        OverflowAction.UNDO -> tr("برگرد", "Undo")
        OverflowAction.REDO -> tr("دوباره", "Redo")
        OverflowAction.INCOGNITO -> tr("خصوصی", "Private")
        OverflowAction.TEXT_SELECT -> tr("انتخاب", "Select")
        OverflowAction.CODE_PAGE -> tr("کد", "Code")
        OverflowAction.IRANIAN_TEXTS -> tr("شعر و پیام", "Verses")
        OverflowAction.SETTINGS -> tr("تنظیمات", "Settings")
        OverflowAction.WHATS_NEW -> tr("تازه‌ها", "New")
        OverflowAction.REPORT_PROBLEM -> tr("گزارش", "Report")
        OverflowAction.CONVERT_DIGITS -> tr("عدد", "Digits")
    }

    companion object {
        const val NOTICE_TAG = "notice"
        /** How long a hint with nothing to do («اول چیزی بنویسید») stays in the «میرزا» row (card 114). */
        const val AI_HINT_MS = 3_000L

        /**
         * «مرتب کن» is not in the row (owner, 20 Dec 2026: it overlaps «ویراستاری», which fixes spelling, grammar and
         * punctuation and shows what it changed). Its code and «برگردان» stay; only unit tests switch the button on.
         */
        val TIDY_BUTTON: Boolean = System.getProperty("mirza.tidyButton") == "on"
        /** The tag of each entry of the «…» row (tests find them by it). */
        const val OVERFLOW_TAG = "overflow-entry"
        /** The tag of each entry of the «میرزا» AI row (tests find them by it). */
        const val AI_ENTRY_TAG = "ai-entry"
        const val MIC_WIDTH_DP = 52
        /** The start-edge toggle (owner, 26 Nov). 40 dp: a small target that leaves room for three suggestions at 360 dp. */
        const val TOGGLE_WIDTH_DP = 40
    }
}
