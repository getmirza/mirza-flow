package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions

/**
 * Persian half-space (owner, 24 Nov: Persian keyboard weaknesses). Typing a word without its standard half-space
 * («میروم», «کتابها») puts the correct spelling («می‌روم», «کتاب‌ها») next to the typed word, and space writes it
 * when auto-correct is on. The pairs come from assets/persian_halfspace.tsv, written by the Persian pack's
 * dictionary/tools/halfspace.py together with the cleaned word list.
 */
object MirzaHalfSpace {
    const val ASSET = "persian_halfspace.tsv"

    @Volatile private var corrections: Map<String, String> = emptyMap()

    /**
     * D1b review 1, F2: joined forms that are words of their own as well as their half-space form («میدانی» field /
     * «می‌دانی» you know). The half-space form is offered in the bar; space keeps what was typed. Hand-reviewed, the
     * same list as BAR_ONLY in the Persian pack's dictionary/tools/halfspace.py (which also deleted the pairs whose
     * half-space form is not a word, such as «میلادی» -> «می‌لادی»).
     */
    val BAR_ONLY = setOf("میدانی", "میمونی", "آنهای")

    /** Reads the pairs (off the main thread) and plugs the rewriter into the keyboard engine. */
    fun install(context: Context) {
        val app = context.applicationContext
        Thread({
            MirzaPacks.load(app, MirzaPackKind.HALF_SPACE) { text -> corrections = parse(text) }
            AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter =
                AnySoftKeyboardSuggestions.SuggestionRewriter { typed, list, highlighted, autoCorrect ->
                    val target = corrections[typed.toString()]
                    // No half-space pair: Persian typo fixing (MirzaTypoFix, work package D1).
                    if (target == null) MirzaTypoFix.rewrite(typed, list, highlighted, autoCorrect)
                    // A joined form that is also a word («میدانی»): the half-space form is offered, space keeps it (D1-R2).
                    else rewrite(target, typed, list, highlighted, autoCorrect && typed.toString() !in BAR_ONLY)
                }
        }, "mirza-halfspace").start()
    }

    fun parse(text: String): Map<String, String> =
        text.lineSequence().mapNotNull { line -> line.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()

    /**
     * Puts [target] (the half-space spelling of [typed]) right after the typed word and returns the index space
     * writes: [target] when [autoCorrect] is on, otherwise none. Without a [target] the list is left as it is.
     */
    fun rewrite(target: String?, typed: CharSequence, list: MutableList<CharSequence>, highlighted: Int, autoCorrect: Boolean): Int {
        if (target == null) return highlighted
        list.removeAll { it.toString() == target }
        val at = if (list.isNotEmpty() && list[0].toString() == typed.toString()) 1 else 0
        list.add(at, target)
        return if (autoCorrect) at else -1
    }
}
