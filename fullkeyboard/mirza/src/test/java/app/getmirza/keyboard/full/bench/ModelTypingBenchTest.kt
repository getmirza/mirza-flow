package app.getmirza.keyboard.full.bench

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaLmPieces
import app.getmirza.keyboard.full.MirzaLmPredictor
import app.getmirza.keyboard.full.MirzaNextWordLm
import app.getmirza.keyboard.full.MirzaSuggestionsPolicy
import app.getmirza.keyboard.full.MirzaSwipeLm
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import java.util.Locale
import java.util.Random
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The next-word model where the keys use it (owner, 3 Dec 2026; keyboard/TYPING_BENCH.md, "Next-word model in swipe,
 * suggestions and touch areas"). The Persian test set's words are typed or swiped with the words before them, through
 * the real decoder and the real model file ([MirzaLmPredictor], desktop build of the same engine). Settings are chosen
 * on the even-numbered sentences; the reported numbers are the odd-numbered ones. Measures; fails only when broken.
 * Report: mirza/build/typing-bench/model-report.txt. Rerun: fullkeyboard/scripts/typing_bench_lm.sh
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class ModelTypingBenchTest {
    private val moduleDir = File(System.getProperty("user.dir")!!)

    private fun predictor(): MirzaLmPredictor? {
        val model = File(moduleDir, "src/main/assets/${MirzaNextWordLm.MODEL}")
        val pieces = File(moduleDir, "src/main/assets/${MirzaNextWordLm.PIECES}")
        if (!model.isFile || !pieces.isFile) return null
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) }
        return MirzaLmPredictor(MirzaLmPieces.parse(pieces.readText()), env, env.createSession(model.path, options))
    }

    /** A word to type, with the words before it in its run (as [MirzaNextWordLm.context] reads them). */
    private class InContext(val sentence: Int, val context: List<String>, val word: String)

    private fun words(sentences: List<PersianTypingBench.Sentence>): List<InContext> = sentences.flatMap { s ->
        s.words.flatMap { run -> run.mapIndexed { i, w -> InContext(s.id, run.subList(0, i).map { MirzaNextWordLm.clean(it) }, w) } }
    }

    private fun ms(nanos: List<Long>): String {
        if (nanos.isEmpty()) return "-"
        val s = MirzaNextWordLm.speed(nanos.toLongArray())
        return String.format(Locale.ROOT, "p50 %.1f ms, p95 %.1f ms, max %.1f ms (%d runs, JVM on this machine)", s.p50Ms, s.p95Ms, s.maxMs, s.runs)
    }

    private fun pct(part: Int, whole: Int) = PersianTypingBench.pct(part, whole)

    @Test
    fun theModelInSwipeSuggestionsAndTouchAreas() {
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found: the bench needs it to build the native dictionary for this machine", lib != null)
        val lm = predictor()
        assertTrue("the model's files ship in git (MIRZA_FORK.md); missing here", lm != null)
        val context = ApplicationProvider.getApplicationContext<AnyApplication>()
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        val engine = PersianTypingBench.Engine(context, lib!!)
        val text = javaClass.classLoader!!.getResourceAsStream("typing_bench/testset.tsv")!!.readBytes()
        val sentences = PersianTypingBench.testSet(String(text, Charsets.UTF_8))
        val report = StringBuilder("Next-word model bench (owner, 3 Dec 2026). Settings chosen on the even sentences, numbers on the odd ones.\n")
        suggestions(engine, lm!!, sentences, report)
        swipe(engine, lm, sentences, report)
        println(report)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/model-report.txt").writeText(report.toString())
    }

    // ---------------------------------------------------------------- suggestions

    /**
     * The strip after each letter of every test word, with the model as the app used it before (its own words after
     * the typed word and the word space writes: [MirzaNextWordLm.merge]) and with the tables' completions ranked by the
     * model ([MirzaNextWordLm.toRank], [MirzaNextWordLm.ranked]). The user picks the word once it is among the 3 shown.
     * The model's time per key is the whole answer (its own words, then the ranking), with no time limit here.
     */
    private fun suggestions(engine: PersianTypingBench.Engine, lm: MirzaLmPredictor, sentences: List<PersianTypingBench.Sentence>, out: StringBuilder) {
        val k = PersianTypingBench.MAX_PREFIX
        class Score { val shown = IntArray(k + 1); val hit = IntArray(k + 1); var byHand = 0; var withKeyboard = 0 }
        val before = Score()
        val after = Score()
        val timeBefore = ArrayList<Long>()
        val timeAfter = ArrayList<Long>()
        val zw = PersianTypingBench.ZWNJ.toString()
        for (s in sentences) for (run in s.words) {
            engine.suggest.resetNextWordSentence()
            var previous: String? = null
            for ((index, target) in run.withIndex()) {
                val context = run.subList(0, index).map { MirzaNextWordLm.clean(it) }
                val typed = target.replace(zw, "")
                val byHand = target.sumOf { engine.taps(it) } + 1
                var tapsBefore = byHand
                var tapsAfter = byHand
                fun record(score: Score, at: Int, hit: Boolean) { if (at <= k) { score.shown[at]++; if (hit) score.hit[at]++ } }
                if (previous != null) {
                    val list: List<CharSequence> = ArrayList(engine.suggest.getNextSuggestions(previous, false))
                    val own = lm.predict(context, "")
                    val strip = MirzaSuggestionsPolicy.trim(MirzaNextWordLm.merge(list, -1, "", own), -1).suggestions.map { it.toString() }
                    record(before, 0, target in strip); record(after, 0, target in strip)
                    if (target in strip) { tapsBefore = 1; tapsAfter = 1 }
                }
                val word = com.anysoftkeyboard.dictionaries.WordComposer()
                var taps = 0
                for ((i, ch) in typed.withIndex()) {
                    engine.tap(word, ch)
                    taps += engine.taps(ch)
                    if (i + 1 == typed.length) break
                    val list: MutableList<CharSequence> = ArrayList(engine.suggest.getSuggestions(word))
                    val highlighted = engine.rewriter.rewrite(word.typedWord, list, engine.suggest.lastValidSuggestionIndex, true)
                    val typedNow = word.typedWord.toString()
                    val prefix = MirzaNextWordLm.prefix(typedNow)
                    fun shown(words: List<String>) =
                        MirzaSuggestionsPolicy.trim(MirzaNextWordLm.merge(list, highlighted, typedNow, words), highlighted).suggestions.map { it.toString() }
                    var t0 = System.nanoTime()
                    val own = if (prefix == null) emptyList() else lm.predict(context, prefix).filter { it != typedNow }
                    val ownTime = System.nanoTime() - t0
                    timeBefore += ownTime
                    val stripBefore = shown(own)
                    // The ranked answer is the same search, then the ranking: its time is both.
                    t0 = System.nanoTime()
                    val toRank = MirzaNextWordLm.toRank(list, highlighted, typedNow, own)
                    val scores = if (toRank.size == own.size) null else lm.score(context, toRank.map { MirzaNextWordLm.clean(it) }, Long.MAX_VALUE)
                    val ranked = MirzaNextWordLm.ranked(toRank, scores, own.size)
                    timeAfter += ownTime + System.nanoTime() - t0
                    val stripAfter = shown(ranked)
                    record(before, i + 1, target in stripBefore)
                    record(after, i + 1, target in stripAfter)
                    if (target in stripBefore) tapsBefore = minOf(tapsBefore, taps + 1)
                    if (target in stripAfter) tapsAfter = minOf(tapsAfter, taps + 1)
                }
                for ((score, t) in listOf(before to tapsBefore, after to tapsAfter)) { score.byHand += byHand; score.withKeyboard += t }
                previous = target
            }
        }
        out.appendLine()
        out.appendLine("Suggestions with the model, all ${sentences.size} sentences (correct word among the 3 shown)   app before   ranked completions")
        for (at in 0..k) {
            val label = if (at == 0) "  before typing (word after a word)" else "  after $at letter" + if (at > 1) "s" else ""
            out.appendLine(label.padEnd(70) + pct(before.hit[at], before.shown[at]).padStart(10) + pct(after.hit[at], after.shown[at]).padStart(12))
        }
        out.appendLine("  keystrokes saved".padEnd(70) + pct(before.byHand - before.withKeyboard, before.byHand).padStart(10) +
            pct(after.byHand - after.withKeyboard, after.byHand).padStart(12))
        out.appendLine("  model time per key, before: ${ms(timeBefore)}")
        out.appendLine("  model time per key, ranked: ${ms(timeAfter)}")
    }

    // ---------------------------------------------------------------- swipe

    private fun swipe(engine: PersianTypingBench.Engine, lm: MirzaLmPredictor, sentences: List<PersianTypingBench.Sentence>, out: StringBuilder) {
        val detector = PersianTypingBench.gestureDetector(engine)
        class Swipe(val sentence: Int, val word: String, val candidates: List<String>, val weights: List<Double>, val logp: DoubleArray?)
        val times = ArrayList<Long>()
        val swipes = ArrayList<Pair<String, Swipe>>()
        for ((pathName, jitter) in listOf("exact path" to 0.0, "moved 0.25 key width" to 0.25)) {
            for ((i, w) in words(sentences).withIndex()) {
                if (w.word.replace(PersianTypingBench.ZWNJ.toString(), "").length < 2) continue
                // A letter no key types (only a long press): not a swipe word.
                if (w.word.any { ch -> ch != PersianTypingBench.ZWNJ && engine.keyFor(ch) == null }) continue
                detector.clearGesture()
                for ((x, y) in PersianTypingBench.path(engine, w.word, jitter, Random(1_000_003L + i))) detector.addPoint(x, y)
                val candidates = ArrayList(detector.candidates)
                val weights = detector.candidateWeights
                val top = candidates.take(MirzaSwipeLm.TOP).map { MirzaNextWordLm.clean(it) }
                val t0 = System.nanoTime()
                val logp = if (candidates.size < 2) null else lm.score(w.context, top, Long.MAX_VALUE)
                if (logp != null) times += System.nanoTime() - t0
                swipes += pathName to Swipe(w.sentence, w.word, candidates, weights, logp)
            }
        }
        out.appendLine()
        out.appendLine("Swipe in context: every test word of 2+ letters swiped with the words before it (top 1 / top 3)")
        val factors = listOf(0.0, 5.0, 10.0, 20.0, 40.0, 80.0)
        fun score(odd: Boolean, path: String, factor: Double): Pair<Int, Int> {
            var top1 = 0; var top3 = 0
            for ((p, s) in swipes) {
                if (p != path || (s.sentence % 2 == 1) != odd) continue
                val ranked = MirzaSwipeLm.rerank(s.candidates, s.weights, if (factor == 0.0) null else s.logp, factor)
                if (ranked.firstOrNull() == s.word) top1++
                if (s.word in ranked.take(MirzaSuggestionsPolicy.MAX_VISIBLE_SUGGESTIONS)) top3++
            }
            return top1 to top3
        }
        for (path in listOf("exact path", "moved 0.25 key width")) {
            for (odd in listOf(false, true)) {
                val n = swipes.count { (p, s) -> p == path && (s.sentence % 2 == 1) == odd }
                val row = factors.joinToString("  ") { f -> score(odd, path, f).let { (a, b) -> "f$f ${pct(a, n)} / ${pct(b, n)}" } }
                out.appendLine("  ${if (odd) "odd " else "even"} $path ($n): $row")
            }
        }
        out.appendLine("  shipped factor ${MirzaSwipeLm.FACTOR} (f0 = the decoder alone); scoring the first ${MirzaSwipeLm.TOP} candidates: ${ms(times)}")
    }
}
