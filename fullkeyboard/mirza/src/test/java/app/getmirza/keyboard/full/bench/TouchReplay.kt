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

    /** One paired run: the same taps through the drawn keys and through Mirza's touch areas. */
    class Score {
        var letters = 0
        /** Wrong with the drawn keys. */
        var drawnWrong = 0
        /** Wrong with the touch areas. */
        var areasWrong = 0
        /** Right with the drawn keys, wrong with the touch areas: letters the feature stole. */
        var stolen = 0
        /** Of [stolen], taps that were inside the meant key as drawn. */
        var stolenInside = 0
        /** Wrong with the drawn keys, right with the touch areas. */
        var fixed = 0

        operator fun plusAssign(o: Score) {
            letters += o.letters; drawnWrong += o.drawnWrong; areasWrong += o.areasWrong
            stolen += o.stolen; stolenInside += o.stolenInside; fixed += o.fixed
        }

        private fun pct(n: Int) = String.format(java.util.Locale.ROOT, "%.2f%%", if (letters == 0) 0.0 else 100.0 * n / letters)

        override fun toString() =
            "letters $letters, wrong: drawn keys $drawnWrong (${pct(drawnWrong)}) -> touch areas $areasWrong (${pct(areasWrong)}); " +
                "fixed $fixed, stolen $stolen, stolen inside the drawn key $stolenInside"
    }

    /**
     * Types [words] with noisy taps; each tap goes through the drawn keys and through [bias] (installed as the engine's
     * hook for the run and removed after). The context is the letters the touch-area run produced, pushed after each
     * letter as the keyboard service does; an empty word is the start of a word.
     */
    fun replay(layout: Layout, words: List<String>, sigma: Double, seed: Long, bias: MirzaTouchBias, model: ((word: Int, typed: String) -> FloatArray?)? = null): Score {
        val random = Random(seed)
        val score = Score()
        val typed = StringBuilder()
        bias.language = layout.language
        bias.fieldAllows = true
        val before = MirzaTouchAreas.sBias
        try {
            // The next-word model's row for the letters typed so far, as if its answer came before the next tap.
            fun push(word: Int) = model?.let { bias.setModelRow(typed.toString(), it(word, typed.toString())) }
            for ((index, word) in words.withIndex()) {
                typed.setLength(0)
                bias.setContext(typed, 0, wordStart = true)
                push(index)
                for (ch in word) {
                    val found = layout.keyFor(ch)
                    val dx = random.nextGaussian()
                    val dy = random.nextGaussian()
                    if (found == null) {
                        typed.append(ch)
                        bias.setContext(typed, typed.length, wordStart = true)
                        push(index)
                        continue
                    }
                    val (key, shifted) = found
                    val x = Keyboard.Key.getCenterX(key) + (dx * sigma * key.width).toInt()
                    val y = Keyboard.Key.getCenterY(key) + (dy * sigma * key.height).toInt()
                    MirzaTouchAreas.sBias = null
                    val drawn = layout.tap(x, y, shifted)
                    MirzaTouchAreas.sBias = bias
                    val areas = layout.tap(x, y, shifted)
                    score.letters++
                    val drawnRight = drawn == ch.code
                    val areasRight = areas == ch.code
                    if (!drawnRight) score.drawnWrong++
                    if (!areasRight) score.areasWrong++
                    if (drawnRight && !areasRight) {
                        score.stolen++
                        if (key.isInside(x, y)) score.stolenInside++
                    }
                    if (!drawnRight && areasRight) score.fixed++
                    if (areas != null && areas > 0) typed.appendCodePoint(areas)
                    bias.setContext(typed, typed.length, wordStart = true)
                    push(index)
                }
            }
        } finally {
            MirzaTouchAreas.sBias = before
        }
        return score
    }
}
