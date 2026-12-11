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
