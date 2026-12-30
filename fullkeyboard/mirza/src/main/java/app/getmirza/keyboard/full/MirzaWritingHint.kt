package app.getmirza.keyboard.full

import android.content.Context
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.tr

/**
 * «یادآوری غلط‌های نگارشی» (owner, 30 Dec 2026): after a space or a mark, a mistake that is almost surely one is
 * offered for one tap in the bar. Nothing is changed by itself. Only what auto-correct does not reach: a word written
 * in two pieces («می شود», «کتاب ها») and the space beside a comma or a question mark.
 */
object MirzaWritingHint {
    const val EVENT = "keyboard_writing_hint"
    const val ROW_TAG = "writing_hint_row"
    /** Passed over this many times in a row, a kind is not offered again. */
    private const val MUTE_AFTER = 3
    private const val PREFS = "mirza_writing_hint"
    private const val ON = "on"

    enum class Kind { HALF_SPACE, MARK_SPACE }

    /** [old] ends the text before the cursor; [new] is written in its place. */
    data class Hint(val kind: Kind, val old: String, val new: String) {
        val shown: String get() = new.trim()
    }

    /** True when exactly this spelling is in the Persian list; replaced in tests. */
    var listed: (String) -> Boolean = { MirzaTypoFix.fixer?.known(it) == true }

    private const val L = "[ء-غف-يٱ-ۓە]"
    private const val W = "(?:$L|\u200c)"
    private const val MARKS = "[،؛؟!]"
    private const val VERB_ENDS = "مدیتنه"
    private val prefix = Regex("(?<![^\\s])(می|نمی) ($L$W+)( )$")
    private val suffix = Regex("(?<![^\\s])($L$W+) (ها|های|هایی|ترین)([ .،؛؟!])$")
    private val spaceBefore = Regex("($L) +($MARKS)( ?)$")
    private val spaceMissing = Regex("($L[،؛؟])($L$W+)( )$")

    /** The mistake the text before the cursor ends with, if any. */
    fun find(before: CharSequence): Hint? {
        prefix.find(before)?.let { m ->
            val (pre, verb, end) = m.destructured
            val word = "$pre\u200c$verb"
            // The list has compounds that are no verb («می‌ناب»): only a word that ends as a verb does.
            if (verb.last() in VERB_ENDS && listed(word)) return Hint(Kind.HALF_SPACE, m.value, word + end)
        }
        suffix.find(before)?.let { m ->
            val (stem, ending, end) = m.destructured
            val word = "$stem\u200c$ending"
            // Bare «ها» is also the spoken particle («نکنی ها»): only a plural the list itself has.
            if (listed(word) || ending != "ها" && listed(stem)) return Hint(Kind.HALF_SPACE, m.value, word + end)
        }
        spaceBefore.find(before)?.let { m ->
            val (letter, mark, end) = m.destructured
            return Hint(Kind.MARK_SPACE, m.value, letter + mark + end)
        }
        spaceMissing.find(before)?.let { m ->
            val (head, word, end) = m.destructured
            return Hint(Kind.MARK_SPACE, m.value, "$head $word$end")
        }
        return null
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isOn(context: Context) = prefs(context).getBoolean(ON, true)

    /** The settings switch. Turned on, every kind is offered again. */
    fun setOn(context: Context, on: Boolean) {
        prefs(context).edit().clear().putBoolean(ON, on).apply()
        Monitoring.event(EVENT, mapOf("result" to if (on) "on" else "off"))
    }

    fun offers(context: Context, kind: Kind) = isOn(context) && prefs(context).getInt(kind.name, 0) < MUTE_AFTER

    private fun report(kind: Kind, result: String) = Monitoring.event(EVENT, mapOf("kind" to kind.name.lowercase(), "result" to result))

    fun shown(kind: Kind) = report(kind, "shown")

    fun applied(context: Context, kind: Kind) {
        prefs(context).edit().putInt(kind.name, 0).apply()
        report(kind, "applied")
    }

    fun passed(context: Context, kind: Kind) {
        val times = prefs(context).getInt(kind.name, 0) + 1
        prefs(context).edit().putInt(kind.name, times).apply()
        report(kind, if (times >= MUTE_AFTER) "muted" else "passed")
    }

    /** «×» on the line: this kind is not offered again. */
    fun mute(context: Context, kind: Kind) {
        prefs(context).edit().putInt(kind.name, MUTE_AFTER).apply()
        report(kind, "closed")
    }

    fun text(hint: Hint): String = when (hint.kind) {
        Kind.HALF_SPACE -> tr("با نیم‌فاصله: «${hint.shown}»", "With a half-space: «${hint.shown}»")
        Kind.MARK_SPACE -> tr("فاصله‌ی درست: «${hint.shown}»", "Spacing: «${hint.shown}»")
    }

    val APPLY get() = tr("درست کن", "Fix")
    val CLOSE get() = tr("دیگر نگو", "Stop")
    val MUTED get() = tr("دیگر یادآوری نمی‌شود؛ از تنظیمات برمی‌گردد", "No more reminders; settings bring them back")
}
