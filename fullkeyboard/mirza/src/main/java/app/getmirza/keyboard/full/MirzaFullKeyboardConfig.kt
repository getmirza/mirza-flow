package app.getmirza.keyboard.full

/**
 * Fixed product rules for Mirza Full Keyboard 1.0 (owner decisions, 2026-11-22).
 * Kept as plain data/logic so regression tests guard them directly.
 */
object MirzaSuggestionsPolicy {
    /** Owner decision (2026-11-22): at most 3 word suggestions in the top bar. */
    const val MAX_VISIBLE_SUGGESTIONS = 3

    data class Trimmed(
        val suggestions: List<CharSequence>,
        val highlightedIndex: Int,
    )

    fun trim(suggestions: List<CharSequence>, highlightedIndex: Int): Trimmed {
        if (suggestions.isEmpty()) return Trimmed(emptyList(), -1)
        val limited = suggestions.take(MAX_VISIBLE_SUGGESTIONS)
        val safeHighlight = if (highlightedIndex in limited.indices) highlightedIndex else -1
        return Trimmed(limited, safeHighlight)
    }
}

/**
 * Top toolbar items for the keys screen (owner decision, 2026-11-22: 5 default buttons;
 * secondary actions live inside «بیشتر»).
 */
enum class ToolbarAction {
    EMOJI,
    CLIPBOARD,
    SETTINGS,
    MORE,
    MIC,
}

enum class OverflowAction {
    ONE_HANDED,
    UNDO,
    REDO,
    INCOGNITO,
    TEXT_SELECT,
    KEYBOARD_SETTINGS,
}

object MirzaToolbarSpec {
    /** Default visible buttons in the top strip when no word suggestions are shown. */
    val DEFAULT_ACTIONS: List<ToolbarAction> = listOf(
        ToolbarAction.EMOJI,
        ToolbarAction.CLIPBOARD,
        ToolbarAction.SETTINGS,
        ToolbarAction.MORE,
        ToolbarAction.MIC,
    )

    /** Secondary controls hidden inside «بیشتر» (…). */
    val OVERFLOW_ACTIONS: List<OverflowAction> = listOf(
        OverflowAction.ONE_HANDED,
        OverflowAction.UNDO,
        OverflowAction.REDO,
        OverflowAction.INCOGNITO,
        OverflowAction.TEXT_SELECT,
        OverflowAction.KEYBOARD_SETTINGS,
    )
}
