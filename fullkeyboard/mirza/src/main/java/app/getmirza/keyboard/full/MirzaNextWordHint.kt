package app.getmirza.keyboard.full

import android.content.Context
import app.getmirza.qalam.tr

/**
 * Hamidi, 2 Dec: "sometimes a word appears on the keyboard, what is it?". The first time a word from the next-word
 * model shows on the strip on this phone, one short line on the bar says what it is, for [SHOW_MS]; once per phone.
 */
object MirzaNextWordHint {
    const val SHOW_MS = 3_000L
    private const val PREFS = "mirza_hints"
    private const val KEY = "next_word_hint_shown"

    val TEXT: String get() = tr("پیشنهاد واژه‌ی بعدی؛ بزنید تا نوشته شود", "Next-word suggestion; tap to write it")

    /** True once: the hint is to be shown now (and is marked as shown). */
    fun takeOnce(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY, false)) return false
        prefs.edit().putBoolean(KEY, true).apply()
        return true
    }

    fun resetForTests(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
