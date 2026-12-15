package app.getmirza.keyboard.full.bench

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaLmPieces
import app.getmirza.keyboard.full.MirzaLmPredictor
import app.getmirza.keyboard.full.MirzaNextWordLm
import app.getmirza.keyboard.full.MirzaPersonalLm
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
        val model = File(moduleDir, "src/debug/assets/${MirzaNextWordLm.MODEL}")
        val pieces = File(moduleDir, "src/debug/assets/${MirzaNextWordLm.PIECES}")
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
        touch(lm, sentences, report)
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
        val withLayer = Score()
        val timeBefore = ArrayList<Long>()
        val timeAfter = ArrayList<Long>()
        // Card 133dcxZR: the personal layer, learning from the test set in its order as one person writing it, through
        // the keyboard's own path (MirzaNextWordLm.wrap). Its added time per key is thread CPU time (the model's search
        // is the predictor's cached answer there, so only the layer's work is in it). Each word is learned once written.
        val layer = MirzaPersonalLm()
        val oldReport = MirzaNextWordLm.report
        MirzaNextWordLm.report = {}
        MirzaNextWordLm.personal = layer
        val layerWords = MirzaNextWordLm.wrap(lm)
        val cpu = java.lang.management.ManagementFactory.getThreadMXBean()
        val layerCpu = ArrayList<Long>()
        val learnCpu = ArrayList<Long>()
        try {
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
                var tapsLayer = byHand
                fun record(score: Score, at: Int, hit: Boolean) { if (at <= k) { score.shown[at]++; if (hit) score.hit[at]++ } }
                if (previous != null) {
                    val list: List<CharSequence> = ArrayList(engine.suggest.getNextSuggestions(previous, false))
                    val own = lm.predict(context, "")
                    val strip = MirzaSuggestionsPolicy.trim(MirzaNextWordLm.merge(list, -1, "", own), -1).suggestions.map { it.toString() }
                    record(before, 0, target in strip); record(after, 0, target in strip)
                    if (target in strip) { tapsBefore = 1; tapsAfter = 1 }
                    val c0 = cpu.currentThreadCpuTime
                    val mine = layerWords.words(context, "")
                    layerCpu += cpu.currentThreadCpuTime - c0
                    val stripLayer = MirzaSuggestionsPolicy.trim(MirzaNextWordLm.merge(list, -1, "", mine), -1).suggestions.map { it.toString() }
                    record(withLayer, 0, target in stripLayer)
                    if (target in stripLayer) tapsLayer = 1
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
                    if (prefix != null) {
                        val c0 = cpu.currentThreadCpuTime
                        val mine = layerWords.words(context, prefix).filter { it != typedNow }
                        var spent = cpu.currentThreadCpuTime - c0
                        val toRankL = MirzaNextWordLm.toRank(list, highlighted, typedNow, mine)
                        val cleanL = toRankL.map { MirzaNextWordLm.clean(it) }
                        val modelL = if (toRankL.size == mine.size) null else lm.score(context, cleanL, Long.MAX_VALUE)
                        val c1 = cpu.currentThreadCpuTime
                        val scoresL = layer.mixScores(context, cleanL, modelL)
                        spent += cpu.currentThreadCpuTime - c1
                        layerCpu += spent
                        val stripLayer = shown(MirzaNextWordLm.ranked(toRankL, scoresL, mine.size))
                        record(withLayer, i + 1, target in stripLayer)
                        if (target in stripLayer) tapsLayer = minOf(tapsLayer, taps + 1)
                    }
                }
                for ((score, t) in listOf(before to tapsBefore, after to tapsAfter, withLayer to tapsLayer)) { score.byHand += byHand; score.withKeyboard += t }
                // The person wrote the word (typed or picked): the layer learns it, as the keyboard teaches it.
                val c0 = cpu.currentThreadCpuTime
                layerWords.wrote(context, MirzaNextWordLm.clean(target))
                learnCpu += cpu.currentThreadCpuTime - c0
                previous = target
            }
        }
        } finally {
            MirzaNextWordLm.personal = null
            MirzaNextWordLm.report = oldReport
        }
        out.appendLine()
        out.appendLine("Suggestions with the model, all ${sentences.size} sentences (correct word among the 3 shown)   app before   ranked completions   + personal layer")
        for (at in 0..k) {
            val label = if (at == 0) "  before typing (word after a word)" else "  after $at letter" + if (at > 1) "s" else ""
            out.appendLine(label.padEnd(70) + pct(before.hit[at], before.shown[at]).padStart(10) + pct(after.hit[at], after.shown[at]).padStart(12) +
                pct(withLayer.hit[at], withLayer.shown[at]).padStart(18))
        }
        out.appendLine("  keystrokes saved".padEnd(70) + pct(before.byHand - before.withKeyboard, before.byHand).padStart(10) +
            pct(after.byHand - after.withKeyboard, after.byHand).padStart(12) + pct(withLayer.byHand - withLayer.withKeyboard, withLayer.byHand).padStart(18))
        out.appendLine("  model time per key, before: ${ms(timeBefore)}")
        out.appendLine("  model time per key, ranked: ${ms(timeAfter)}")
        val tenth = layerCpu.size / 10
        out.appendLine("  personal layer's added CPU per key, first tenth (little learned): ${ms(layerCpu.take(tenth))}")
        out.appendLine("  personal layer learning a written word: ${ms(learnCpu)}")
        out.appendLine("  personal layer's added CPU per key, last tenth (${layer.words} words learned, ${layer.entries} counts): ${ms(layerCpu.takeLast(tenth))}")
    }

    // ---------------------------------------------------------------- touch areas

    /**
     * The touch replay (A6, [TouchReplay]) of the test words with the words before them: the letter table alone
     * against the table blended with the model's next letters ([MirzaTouchBias.nextLetters]), the model's answer
     * taken as known before each tap. The weight is chosen on the even sentences at noise 0.20; reported on the odd.
     */
    private fun touch(lm: MirzaLmPredictor, sentences: List<PersianTypingBench.Sentence>, out: StringBuilder) {
        val context = ApplicationProvider.getApplicationContext<AnyApplication>()
        val layout = TouchReplay.layout(context, app.getmirza.keyboard.full.MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, "fa")
        val table = TouchReplay.table(moduleDir)
        val language = table.language("fa")!!
        val times = ArrayList<Long>()
        val rows = HashMap<Pair<List<String>, String>, FloatArray?>()
        fun bias(weight: Float) = app.getmirza.keyboard.full.MirzaTouchBias().also { it.table = table; it.modelWeight = weight }
        fun run(words: List<InContext>, sigma: Double, weight: Float?): TouchReplay.Score {
            val total = TouchReplay.Score()
            val model: ((Int, String) -> FloatArray?)? = if (weight == null) null else { i, typed ->
                val prefix = MirzaNextWordLm.prefix(typed)
                if (prefix == null) null else rows.getOrPut(words[i].context to prefix) {
                    val t0 = System.nanoTime()
                    nextLetters(language, prefix, lm.search(words[i].context, prefix)).also { times += System.nanoTime() - t0 }
                }
            }
            for (seed in listOf(1L, 2L, 3L)) total += TouchReplay.replay(layout, words.map { it.word }, sigma, seed, bias(weight ?: 0f), model)
            return total
        }
        val all = words(sentences)
        val even = all.filter { it.sentence % 2 == 0 }
        val odd = all.filter { it.sentence % 2 == 1 }
        out.appendLine()
        out.appendLine("Touch areas with the model's next letters (A6 replay, Persian, 3 seeds): wrong letters / stolen / stolen inside the drawn key")
        out.appendLine("  even, noise 0.20: table alone ${run(even, 0.2, null).let { "${it.areasWrong}/${it.stolen}/${it.stolenInside}" }}; " +
            listOf(0.25f, 0.5f, 0.75f, 1.0f).joinToString("  ") { w -> run(even, 0.2, w).let { "w$w ${it.areasWrong}/${it.stolen}/${it.stolenInside}" } })
        val centre = TouchReplay.replay(layout, odd.map { it.word }, 0.0, 0, bias(app.getmirza.keyboard.full.MirzaTouchBias.DEFAULT_MODEL_WEIGHT)) { i, typed ->
            MirzaNextWordLm.prefix(typed)?.let { p -> rows.getOrPut(odd[i].context to p) { nextLetters(language, p, lm.search(odd[i].context, p)) } }
        }
        assertTrue("centre taps with the model: ${centre.areasWrong} wrong", centre.areasWrong == 0)
        for (sigma in listOf(0.15, 0.20, 0.25)) {
            val table0 = run(odd, sigma, null)
            val withModel = run(odd, sigma, app.getmirza.keyboard.full.MirzaTouchBias.DEFAULT_MODEL_WEIGHT)
            out.appendLine(String.format(Locale.ROOT, "  odd, noise %.2f (%d letters): drawn keys %d, table %d (stolen %d, inside %d), table+model %d (stolen %d, inside %d)",
                sigma, table0.letters, table0.drawnWrong, table0.areasWrong, table0.stolen, table0.stolenInside, withModel.areasWrong, withModel.stolen, withModel.stolenInside))
        }
        out.appendLine("  shipped weight ${app.getmirza.keyboard.full.MirzaTouchBias.DEFAULT_MODEL_WEIGHT}; centre taps with the model: ${centre.areasWrong} wrong; " +
            "model next letters per key (search, uncached): ${ms(times)}")
    }

    private fun nextLetters(language: app.getmirza.keyboard.full.MirzaTouchTable.Language, prefix: String, words: List<Pair<String, Double>>) =
        app.getmirza.keyboard.full.MirzaTouchBias.nextLetters(language, prefix, words)

    // ---------------------------------------------------------------- swipe

    private fun swipe(engine: PersianTypingBench.Engine, lm: MirzaLmPredictor, sentences: List<PersianTypingBench.Sentence>, out: StringBuilder) {
        val detector = PersianTypingBench.gestureDetector(engine)
        class Swipe(val sentence: Int, val word: String, val candidates: List<String>, val weights: List<Double>, val logp: DoubleArray?)
        val times = ArrayList<Long>()
        val swipes = ArrayList<Pair<String, Swipe>>()
        val swipeWords = java.util.IdentityHashMap<Swipe, InContext>()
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
                val swipe = Swipe(w.sentence, w.word, candidates, weights, logp)
                swipeWords[swipe] = w
                swipes += pathName to swipe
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
        // Card 133dcxZR: the same swipes at the shipped factor with the personal layer, which learns each word after it
        // is ranked (the test set in its order, one person writing it). Wrong first word = the swipe's wrong corrections.
        for (path in listOf("exact path", "moved 0.25 key width")) {
            val layer = MirzaPersonalLm()
            val top1 = IntArray(2); val wrong = IntArray(2); val n = IntArray(2); val top1Model = IntArray(2)
            for ((p, s) in swipes) {
                if (p != path) continue
                val w = swipeWords[s]!!
                val top = s.candidates.take(MirzaSwipeLm.TOP).map { MirzaNextWordLm.clean(it) }
                val mixed = layer.mixScores(w.context, top, s.logp)
                val ranked = MirzaSwipeLm.rerank(s.candidates, s.weights, mixed)
                val plain = MirzaSwipeLm.rerank(s.candidates, s.weights, s.logp)
                val odd = s.sentence % 2
                n[odd]++
                if (ranked.firstOrNull() == s.word) top1[odd]++ else wrong[odd]++
                if (plain.firstOrNull() == s.word) top1Model[odd]++
                val target = MirzaNextWordLm.clean(s.word)
                val pm = s.logp?.let { lp -> top.indexOf(target).takeIf { it >= 0 }?.let { Math.exp(lp[it]) }?.takeIf { !it.isNaN() } }
                layer.learn(w.context, target, pm)
            }
            for (odd in 0..1) out.appendLine("  ${if (odd == 1) "odd " else "even"} $path, shipped factor, model ${pct(top1Model[odd], n[odd])} -> + personal layer ${pct(top1[odd], n[odd])} top 1 (wrong first word ${pct(n[odd] - top1Model[odd], n[odd])} -> ${pct(wrong[odd], n[odd])})")
        }
    }
}
