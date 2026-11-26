package app.getmirza.keyboard.full.bench

import android.content.Context
import app.getmirza.keyboard.full.MirzaTouchBias
import app.getmirza.keyboard.full.MirzaTouchTable
import com.anysoftkeyboard.keyboards.AnyKeyboard
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.BenchKeyDetector
import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import java.util.Random

/**
 * Touch replay for probability-sized touch areas (plan WP A6, spec پ۴ج). Taps the letters of the bench sentences on
 * the real layout (phone size, [PersianTypingBench.PHONE]) through the engine's real touch-to-key step
 * ([BenchKeyDetector] around `ProximityKeyDetector`), once with the drawn keys and once with Mirza's touch areas, and
 * counts letters that come out wrong.
 *
 * Noise model (synthetic, no recorded touches exist yet): each tap lands at the key's centre plus an independent
 * normal offset, standard deviation [sigma] times the key's width across and [sigma] times its height down; nothing
 * systematic (no thumb drift). The same seed gives the same taps with the feature on and off, so the two runs differ
 * only in the touch-to-key step. The word typed so far, as the next letter's context, is the letters the replay
 * actually produced (a wrong letter changes the context, as on a phone). Letters with no key of their own (long-press
 * only) are added as typed and not counted.
 */
object TouchReplay {
    class Layout(val keyboard: AnyKeyboard, val language: String) {
        val detector = BenchKeyDetector(keyboard)

        /** The key that types [ch] and whether shift is needed; null when only a long-press popup has it. */
        fun keyFor(ch: Char): Pair<Keyboard.Key, Boolean>? {
            val all = keyboard.keys
            all.firstOrNull { it.getCodesCount() > 0 && it.getCodeAtIndex(0, false) == ch.code }?.let { return it to false }
            all.firstOrNull { it.getCodesCount() > 0 && it.getCodeAtIndex(0, true) == ch.code }?.let { return it to true }
            return null
        }

        fun tap(x: Int, y: Int, shifted: Boolean): Int? {
            keyboard.setShifted(shifted)
            val code = detector.tap(x, y, shifted)?.code
            keyboard.setShifted(false)
            return code
        }
    }

    fun layout(context: Context, keyboardId: String, language: String): Layout {
        val keyboard = AnyApplication.getKeyboardFactory(context).getAddOnById(keyboardId).createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
        keyboard.loadKeyboard(PersianTypingBench.PHONE)
        TestRxSchedulers.drainAllTasks()
        return Layout(keyboard, language)
    }

    /** The shipped table, read from the app's assets folder as the keyboard reads it. */
    fun table(moduleDir: File): MirzaTouchTable = MirzaTouchTable.parse(File(moduleDir, "src/main/assets/${MirzaTouchBias.ASSET}").readText())

    class Score {
        var letters = 0
        var wrong = 0
        val rate: Double get() = if (letters == 0) 0.0 else wrong.toDouble() / letters
        override fun toString() = String.format(java.util.Locale.ROOT, "%.2f%% (%d of %d)", 100 * rate, wrong, letters)
    }

    /**
     * Types [words] with noisy taps; [bias] null: the drawn keys. Installs [bias] as the engine's hook for the run and
     * removes it after.
     */
    fun replay(layout: Layout, words: List<String>, sigma: Double, seed: Long, bias: MirzaTouchBias?): Score {
        val random = Random(seed)
        val score = Score()
        val typed = StringBuilder()
        bias?.let {
            it.language = layout.language
            it.fieldAllows = true
            it.typed = { typed }
        }
        val before = MirzaTouchAreas.sBias
        MirzaTouchAreas.sBias = bias
        try {
            for (word in words) {
                typed.setLength(0)
                for (ch in word) {
                    val found = layout.keyFor(ch)
                    // Both runs draw the same two numbers per letter, so they see the same taps.
                    val dx = random.nextGaussian()
                    val dy = random.nextGaussian()
                    if (found == null) {
                        typed.append(ch)
                        continue
                    }
                    val (key, shifted) = found
                    val x = Keyboard.Key.getCenterX(key) + (dx * sigma * key.width).toInt()
                    val y = Keyboard.Key.getCenterY(key) + (dy * sigma * key.height).toInt()
                    val code = layout.tap(x, y, shifted)
                    score.letters++
                    if (code != ch.code) score.wrong++
                    if (code != null && code > 0) typed.appendCodePoint(code)
                }
            }
        } finally {
            MirzaTouchAreas.sBias = before
        }
        return score
    }
}
