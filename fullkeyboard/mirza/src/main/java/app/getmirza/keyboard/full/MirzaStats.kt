package app.getmirza.keyboard.full

import android.content.Context
import android.content.SharedPreferences
import androidx.core.os.UserManagerCompat
import app.getmirza.qalam.AppLanguage
import app.getmirza.qalam.tr

/**
 * Spec م۹ «آمار من»: words written by voice, and key presses saved by picked suggestions and by swiped words. Counted on
 * the phone only (never sent, never in private mode or a sensitive field: the keyboard service asks first), shown in
 * settings with a reset button. Counting adds to memory; [flush] writes it when the keyboard closes, so no key or
 * pick does disk work.
 */
object MirzaStats {
    data class Counts(val voiceWords: Long, val suggestionKeys: Long, val swipeKeys: Long)

    private const val VOICE = "mirza_stats_voice_words"
    private const val SUGGESTION = "mirza_stats_suggestion_keys"
    private const val SWIPE = "mirza_stats_swipe_keys"

    private var voice = 0L
    private var suggestion = 0L
    private var swipe = 0L

    /** Words in dictated [text]: runs of letters or digits. */
    fun countWords(text: CharSequence): Int {
        var words = 0
        var inWord = false
        for (c in text) {
            val part = c.isLetterOrDigit() ||
                (inWord && (c == '‌' || Character.getType(c) == Character.NON_SPACING_MARK.toInt()))
            if (part && !inWord) words++
            inWord = part
        }
        return words
    }

    @Synchronized fun voiceWritten(text: CharSequence) { voice += countWords(text) }

    /** A picked suggestion: the letters it wrote that were not typed, and the space it added ([space]). */
    @Synchronized fun suggestionPicked(typed: CharSequence, written: CharSequence, space: Boolean) {
        suggestion += (written.length - typed.length).coerceAtLeast(0) + if (space) 1 else 0
    }

    /** A swiped word: one gesture for all its letters. */
    @Synchronized fun swiped(word: CharSequence) { swipe += (word.length - 1).coerceAtLeast(0) }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("mirza_typing_stats", Context.MODE_PRIVATE)

    /** Adds what was counted in memory to the saved counts. */
    @Synchronized fun flush(context: Context) {
        if (voice == 0L && suggestion == 0L && swipe == 0L) return
        if (!UserManagerCompat.isUserUnlocked(context)) return
        val p = prefs(context)
        p.edit()
            .putLong(VOICE, p.getLong(VOICE, 0) + voice)
            .putLong(SUGGESTION, p.getLong(SUGGESTION, 0) + suggestion)
            .putLong(SWIPE, p.getLong(SWIPE, 0) + swipe)
            .apply()
        voice = 0; suggestion = 0; swipe = 0
    }

    @Synchronized fun read(context: Context): Counts {
        flush(context)
        if (!UserManagerCompat.isUserUnlocked(context)) return Counts(0, 0, 0) // before the first unlock the counts file is closed
        val p = prefs(context)
        return Counts(p.getLong(VOICE, 0), p.getLong(SUGGESTION, 0), p.getLong(SWIPE, 0))
    }

    /** [n] as the settings show it: Persian digits in Persian. */
    fun number(n: Long): String = if (AppLanguage.isFa) Digits.to(n.toString(), DigitShape.PERSIAN) else n.toString()
    fun number(n: Int): String = number(n.toLong())

    /** The settings row's line: «۴ واژه با صدا، ۶ ضربه‌ی کمتر». */
    fun summary(c: Counts): String = tr(
        "${number(c.voiceWords)} واژه با صدا، ${number(c.suggestionKeys + c.swipeKeys)} ضربه‌ی کمتر",
        "${number(c.voiceWords)} words by voice, ${number(c.suggestionKeys + c.swipeKeys)} key presses saved",
    )

    @Synchronized fun reset(context: Context) {
        voice = 0; suggestion = 0; swipe = 0
        prefs(context).edit().remove(VOICE).remove(SUGGESTION).remove(SWIPE).apply()
    }
}
