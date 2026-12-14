package app.getmirza.keyboard.full

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.style.SuggestionSpan
import com.anysoftkeyboard.dictionaries.Dictionary
import java.util.Locale

/**
 * Spec م۷ (extended to English and Arabic, owner 5 Dec): Mirza's own spell check across all keyboard languages, paired
 * with `android:suppressesSpellChecker="true"` so Android's system spell checker never underlines valid Persian words.
 * When a word ends (space or a mark) and is written as typed, an unknown word gets Android's misspelled-word mark
 * ([mark]): the app draws the underline, and a tap on the word shows the bar's suggestions.
 * - Persian: checked against the shipped list, the real-word table ([PersianTypoFixer.listed]), inflections/compounds
 *   and the engine/personal dictionary (`known`).
 * - English: checked against the active English/personal dictionary; ALL-CAPS abbreviations, camelCase identifiers,
 *   numbers/symbols and known possessives are never marked.
 * - Arabic: checked against the active Arabic/personal dictionary (only when loaded).
 */
object MirzaSpellCheck {
    /**
     * Owner, 14 Dec 2026: off by default. The system draws the mark as a thick red band and opens its own pop-up box,
     * which hid the word and annoyed (owner screenshot on the phone, joined word "یهمشکلی"); Samsung's keyboard marks
     * nothing. This reverses the 6 Dec decision (marks on, because turning them off hid typos). The suggestion bar
     * and the top-bar add-to-dictionary prompts stay.
     */
    @Volatile @JvmField var systemMarksEnabled: Boolean = false

    private const val MIN_LENGTH = 2
    private const val MAX_LENGTH = Dictionary.MAX_WORD_LENGTH
    /** Android keeps at most five suggestions in a mark (SuggestionSpan). */
    const val MAX_SUGGESTIONS = 5

    val PERSIAN: Locale = Locale.forLanguageTag("fa")
    val ENGLISH: Locale = Locale.ENGLISH
    val ARABIC: Locale = Locale.forLanguageTag("ar")

    /** How many words were checked (tests: one per ended word, none per key). */
    var checks = 0
        private set

    /** True when Persian [word] should be underlined; [fixer] null (the list not read yet): never. */
    fun suspect(word: String, fixer: PersianTypoFixer?, known: (String) -> Boolean): Boolean {
        checks++
        if (fixer == null || word.length !in MIN_LENGTH..MAX_LENGTH || !fixer.isPersianWord(word)) return false
        return !fixer.listed(word) && !fixer.looksInflected(word) && !fixer.looksBuilt(word) && !known(word)
    }

    /** True when English [word] should be underlined. Caller must ensure the English dictionary is loaded. */
    fun suspectEnglish(word: String, known: (String) -> Boolean): Boolean {
        checks++
        if (word.length !in MIN_LENGTH..MAX_LENGTH || !isEnglishWord(word)) return false
        // Skip ALL-CAPS abbreviations (API, URL, OK) and camelCase / brand identifiers (iPhone, GitHub).
        if (word.none { it in 'a'..'z' }) return false
        if (word.drop(1).any { it in 'A'..'Z' }) return false
        val normalized = word.replace('’', '\'')
        val lower = normalized.lowercase(Locale.ROOT)
        if (known(normalized) || known(lower)) return false
        if (lower.length >= 4 && lower.endsWith("'s")) {
            val stemOrig = normalized.dropLast(2)
            val stemLower = lower.dropLast(2)
            if (known(stemOrig) || known(stemLower)) return false
        }
        return true
    }

    /** True when Arabic [word] should be underlined. Caller must ensure the Arabic dictionary is loaded. */
    fun suspectArabic(word: String, known: (String) -> Boolean): Boolean {
        checks++
        if (word.length !in MIN_LENGTH..MAX_LENGTH || !isArabicWord(word)) return false
        if (known(word)) return false
        val plain = stripArabicDiacritics(word)
        if (plain != word && (plain.length < MIN_LENGTH || known(plain))) return false
        return true
    }

    fun isEnglishWord(word: String, minLetters: Int = MIN_LENGTH): Boolean {
        if (word.isEmpty()) return false
        var letters = 0
        for (i in word.indices) {
            val c = word[i]
            when {
                c in 'a'..'z' || c in 'A'..'Z' -> letters++
                (c == '\'' || c == '’') && i > 0 && i < word.lastIndex -> Unit
                else -> return false
            }
        }
        return letters >= minLetters
    }

    fun isArabicWord(word: String, minLetters: Int = MIN_LENGTH): Boolean {
        if (word.isEmpty()) return false
        var letters = 0
        for (c in word) {
            when {
                (c in '\u0621'..'\u064A' && c != '\u0640') || c == '\u0671' -> letters++
                c in '\u064B'..'\u065F' || c == '\u0670' || c == '\u0640' -> Unit
                else -> return false
            }
        }
        return letters >= minLetters
    }

    private fun stripArabicDiacritics(word: String): String = buildString(word.length) {
        for (c in word) if (c !in '\u064B'..'\u065F' && c != '\u0670' && c != '\u0640') append(c)
    }

    /** [word] with the misspelled mark and up to [MAX_SUGGESTIONS] of [suggestions]. */
    fun mark(context: Context, word: String, suggestions: List<String>, locale: Locale = PERSIAN): CharSequence {
        val words = suggestions.filter { it != word }.distinct().take(MAX_SUGGESTIONS).toTypedArray()
        val flags = SuggestionSpan.FLAG_EASY_CORRECT or SuggestionSpan.FLAG_MISSPELLED
        return SpannableString(word).apply {
            setSpan(SuggestionSpan(context, locale, words, flags, null), 0, word.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
