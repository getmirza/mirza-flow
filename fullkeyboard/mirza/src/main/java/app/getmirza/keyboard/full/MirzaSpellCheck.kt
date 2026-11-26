package app.getmirza.keyboard.full

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.SuggestionSpan
import com.anysoftkeyboard.dictionaries.Dictionary
import java.util.Locale

/**
 * Spec م۷: the Persian spell check. When a word ends (space or a mark) and is written as typed, a Persian word that no
 * list knows — the shipped list, the real-word table ([PersianTypoFixer.listed]) and the person's dictionary
 * ([suspect]'s `known`) — gets Android's misspelled-word mark ([mark]): the app draws the underline, and a tap on the
 * word shows the bar's suggestions. A known word with a personal ending or a verb prefix, and a word built from listed
 * words ([PersianTypoFixer.looksBuilt]: plural, comparative and «ی» endings, half-space compounds), is not marked
 * (Persian builds these freely). The check runs at the separator, with the same word-length bound as the engine's dictionary.
 */
object MirzaSpellCheck {
    private const val MIN_LENGTH = 2
    private const val MAX_LENGTH = Dictionary.MAX_WORD_LENGTH
    /** Android keeps at most five suggestions in a mark (SuggestionSpan). */
    const val MAX_SUGGESTIONS = 5

    /** How many words were checked (tests: one per ended word, none per key). */
    var checks = 0
        private set

    /** True when [word] should be underlined; [fixer] null (the list not read yet): never. */
    fun suspect(word: String, fixer: PersianTypoFixer?, known: (String) -> Boolean): Boolean {
        checks++
        if (fixer == null || word.length !in MIN_LENGTH..MAX_LENGTH || !fixer.isPersianWord(word)) return false
        return !fixer.listed(word) && !fixer.looksInflected(word) && !fixer.looksBuilt(word) && !known(word)
    }

    /** [word] with the misspelled mark and up to [MAX_SUGGESTIONS] of [suggestions]. */
    fun mark(context: Context, word: String, suggestions: List<String>): CharSequence {
        val words = suggestions.filter { it != word }.distinct().take(MAX_SUGGESTIONS).toTypedArray()
        val flags = SuggestionSpan.FLAG_EASY_CORRECT or SuggestionSpan.FLAG_MISSPELLED
        return SpannableString(word).apply {
            setSpan(SuggestionSpan(context, PERSIAN, words, flags, null), 0, word.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private val PERSIAN = Locale.forLanguageTag("fa")
}
