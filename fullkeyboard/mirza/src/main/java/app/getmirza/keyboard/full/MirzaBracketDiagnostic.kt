package app.getmirza.keyboard.full

import android.text.InputType

/**
 * A closing bracket typed after a space that should have joined the word before it and did not. No such case is known
 * (the owner's report of 11 Dec 2026 was another rule: [MirzaParentheses.opensAfterSpace]); the event shows one if it
 * happens. It carries flags and character classes only, never a character of the text.
 */
internal object MirzaBracketDiagnostic {
    const val EVENT = "full_bracket_not_joined"
    const val MIN_GAP_MS = 10_000L
    const val REVERT_WINDOW_MS = 5_000L

    fun charClass(c: Char): String = when {
        c == ' ' -> "space"
        c == '\u200F' -> "rlm"
        c == '\u200E' -> "lrm"
        MirzaParentheses.isBracket(c.code) -> "bracket"
        c.isDigit() -> "digit"
        c.isLetter() -> "letter"
        else -> "other"
    }

    /** Logcat tag of [pressLine]. */
    const val TAG = "MirzaBracket"
    const val BRANCH_LINE_START = "line_start"
    const val BRANCH_OPENS = "opens_after_space"
    const val BRANCH_ELSE = "else"
    /** The bracket goes in a right-to-left run: the key stores the other bracket of its pair (owner, 12 Dec 2026). */
    const val BRANCH_RTL_GLYPH = "rtl_glyph"
    const val BRANCH_TEXT_KEY = "text_key"

    /**
     * One logcat line per bracket key press, in a beta test build only (owner's phone, 12 Dec 2026: the key «)» after
     * «(سلام(» did not do on the phone what the tests do). No network, no event. Tests may turn it on.
     */
    @JvmField
    var logOn = app.getmirza.keyboard.BuildConfig.UPDATE_CHANNEL == "beta"

    private fun hex(code: Int) = "U+%04X".format(code)

    private fun bracketOrMark(c: Char) = MirzaParentheses.isBracket(c.code) || c == MirzaParentheses.RLM || c == MirzaParentheses.LRM

    /** A character as the line shows it: a bracket or a direction mark by its code point, anything else by [charClass]. */
    private fun shown(c: Char) = if (bracketOrMark(c)) hex(c.code) else charClass(c)

    /** The last three characters of [text], each [shown]; "start" when empty, "unread" when the app gave nothing. */
    private fun tail(text: CharSequence?) = text?.takeLast(3)?.map(::shown)?.joinToString(",")?.ifEmpty { "start" } ?: "unread"

    /**
     * The line: the key's label (a bracket's code point, else "other"), the brackets and marks the keyboard committed
     * for it, the branch that chose the bracket, whether a word was being composed, what the read before the key gave
     * ("ok", "range": something selected, "none": no answer), the last three characters before and after the key
     * ([shown]), the Persian keys, the host app, the update channel and the number of edits (commit or delete calls) the key made for the bracket. Never a letter or a digit of the text.
     */
    fun pressLine(
        label: Int, committed: CharSequence, branch: String, composing: Boolean, read: String,
        before: CharSequence?, after: CharSequence?, host: Host, persianKeys: Boolean, hostPackage: String?, channel: String,
        edits: Int,
    ): String {
        val key = if (MirzaParentheses.isBracket(label)) hex(label) else "other"
        val wrote = committed.filter(::bracketOrMark).map { hex(it.code) }.joinToString("+").ifEmpty { "none" }
        return "label=$key wrote=$wrote branch=$branch composing=$composing read=$read before=${tail(before)} " +
            "after=${tail(after)} host_flipped=${host.flipped} corrected=${host.corrected} " +
            "persian_keys=$persianKeys host=${hostPackage.orEmpty()} channel=$channel edits=$edits"
    }

    /**
     * What the app did with the bracket the key wrote (owner's phone, 12 Dec 2026: Telegram and Bale mirror a bracket
     * committed after right-to-left letters): kept it; mirrored it and the keyboard's correction held; mirrored it and
     * the correction did not hold (one try only); not checked (a text key, nothing written, no read).
     */
    enum class Host(val flipped: String, val corrected: String) {
        KEPT("false", "false"),
        CORRECTED("true", "true"),
        FAILED("true", "failed"),
        UNCHECKED("unchecked", "false"),
        /** An app learned as flipping got the pre-mirrored bracket in one commit and flipped it: no correction was needed. */
        LEARNED("true", "learned"),
        /** An app learned as flipping kept the pre-mirrored bracket: forgotten, the bracket was written again as the key means. */
        FORGOTTEN("false", "forgotten"),
    }

    fun props(
        before: CharSequence,
        wasPredicting: Boolean,
        lastKeyWasSpace: Boolean,
        autoCorrectOn: Boolean,
        swapPunctuationAndSpace: Boolean,
        inputType: Int,
        hostPackage: String?,
        revertedRecently: Boolean,
    ): Map<String, Any?> = mapOf(
        "was_predicting" to wasPredicting,
        "last_key_was_space" to lastKeyWasSpace,
        "auto_correct_on" to autoCorrectOn,
        "swap_punctuation_and_space" to swapPunctuationAndSpace,
        "before_len" to before.length,
        "before_classes" to before.map(::charClass).joinToString("-"),
        "input_class" to (inputType and InputType.TYPE_MASK_CLASS),
        "input_variation" to (inputType and InputType.TYPE_MASK_VARIATION),
        "host_package" to hostPackage.orEmpty(),
        "reverted_recently" to revertedRecently,
    )
}
