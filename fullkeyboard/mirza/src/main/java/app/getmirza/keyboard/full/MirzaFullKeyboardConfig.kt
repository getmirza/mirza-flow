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

    /**
     * The strip's places: the first [MAX_VISIBLE_SUGGESTIONS] different words. A word that only differs by case from
     * a word already kept takes no place (the dictionary's «I» beside the typed «i», keyboard/TYPING_BENCH.md).
     */
    fun trim(suggestions: List<CharSequence>, highlightedIndex: Int): Trimmed {
        if (suggestions.isEmpty()) return Trimmed(emptyList(), -1)
        val kept = ArrayList<CharSequence>(MAX_VISIBLE_SUGGESTIONS)
        var safeHighlight = -1
        for ((index, word) in suggestions.withIndex()) {
            if (kept.size == MAX_VISIBLE_SUGGESTIONS) break
            val text = word.toString()
            // Only a case twin: the same text twice (two saved texts masked alike) is two different entries.
            val twin = kept.indexOfFirst { it.toString() != text && it.toString().equals(text, ignoreCase = true) }
            // A highlighted twin hands the highlight to the word it duplicates, so Space still commits the engine's choice.
            if (twin >= 0) {
                if (index == highlightedIndex) safeHighlight = twin
                continue
            }
            if (index == highlightedIndex) safeHighlight = kept.size
            kept += word
        }
        return Trimmed(kept, safeHighlight)
    }
}

/**
 * Top toolbar items for the keys screen (owner decision, 2026-11-22: 5 default buttons;
 * secondary actions live inside «بیشتر»). Owner, 24 Nov: "clipboard / AI / emoji / voice ...": the AI button («میرزا»)
 * takes the settings button's place and settings moves into «بیشتر» (spec decision 11).
 */
enum class ToolbarAction {
    EMOJI,
    CLIPBOARD,
    AI,
    MORE,
    MIC,
}

enum class OverflowAction {
    ONE_HANDED,
    /** The narrow, movable keyboard sideways (owner, 22 Dec 2026). */
    FLOATING,
    UNDO,
    REDO,
    INCOGNITO,
    TEXT_SELECT,
    /** The code page (spec پ۱۷); here since 28 Nov, when the symbols left the bar of the symbols page (owner). */
    CODE_PAGE,
    /** Verses, courtesy phrases and today's occasion messages (spec ه۳, ه۵): a page opened only on request. */
    IRANIAN_TEXTS,
    SETTINGS,
    /** «تازه‌ها» (owner, 31 Dec 2026): what each version brought ([MirzaWhatsNewActivity]). */
    WHATS_NEW,
    /** «ارسال گزارش مشکل» (owner, 14 Dec 2026): the keys' diagnostic report, after its consent text (MirzaDiagReportActivity). */
    REPORT_PROBLEM,
    /** Shown only while the selected text has digits (spec ع۴): converts them Persian ↔ Latin. Not in [MirzaToolbarSpec.OVERFLOW_ACTIONS]. */
    CONVERT_DIGITS,
}

object MirzaToolbarSpec {
    /** Default visible buttons in the top strip when no word suggestions are shown. */
    val DEFAULT_ACTIONS: List<ToolbarAction> = listOf(
        // «⋯» at the left edge, as on the voice screen (owner, 28 Nov): one place and one meaning on both screens.
        ToolbarAction.MORE,
        ToolbarAction.EMOJI,
        ToolbarAction.CLIPBOARD,
        ToolbarAction.AI,
        ToolbarAction.MIC,
    )

    /** Secondary controls hidden inside «بیشتر» (…). */
    val OVERFLOW_ACTIONS: List<OverflowAction> = listOf(
        OverflowAction.ONE_HANDED,
        OverflowAction.FLOATING,
        OverflowAction.UNDO,
        OverflowAction.REDO,
        OverflowAction.INCOGNITO,
        OverflowAction.TEXT_SELECT,
        OverflowAction.CODE_PAGE,
        OverflowAction.IRANIAN_TEXTS,
        OverflowAction.WHATS_NEW,
        OverflowAction.REPORT_PROBLEM,
        OverflowAction.SETTINGS,
    )
}

/** The top bar shows word suggestions only when there are some and the cursor is past the field's start. */
object MirzaTopBarPolicy {
    fun showSuggestions(suggestionCount: Int, cursorAtStart: Boolean): Boolean = suggestionCount > 0 && !cursorAtStart
}
