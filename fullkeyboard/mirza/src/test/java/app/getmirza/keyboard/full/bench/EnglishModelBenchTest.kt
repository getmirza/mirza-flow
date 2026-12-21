package app.getmirza.keyboard.full.bench

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaFullKeyboardApp
import app.getmirza.keyboard.full.MirzaLmLanguage
import app.getmirza.keyboard.full.MirzaLmPieces
import app.getmirza.keyboard.full.MirzaLmPredictor
import app.getmirza.keyboard.full.MirzaNextWordLm
import app.getmirza.keyboard.full.MirzaSuggestionsPolicy
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.dictionaries.WordComposer
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import java.util.Locale
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The English next-word model against the keyboard's own English tables, counted the same way on the same text
 * (owner, 21 Dec 2026; keyboard/TYPING_BENCH.md, "English next-word model"). Every word of the held-out lines is typed
 * letter by letter on the full keyboard's English layout. After each letter two strips are made from the same engine
 * answer: the one the app shows today (the English dictionary and the engine's next words, trimmed to 3), and the one
 * it shows with the model (the model's words and the tables' completions ranked by it, as MirzaFullKeyboardService
 * merges them). The person picks the word once it is among the 3 shown: the taps so far and one more (the keyboard
 * adds the space); else types it and a space. Keystrokes saved = 1 - taps with the keyboard / taps by hand.
 * The lines are lower case, so a word is found whatever its capitals («i» is «I» on the strip), in both columns.
 * The model has no time limit here. Measures; fails only when broken.
 *
 * Not in git: the model (MIRZA_EN_LM_DIR, else build/english-lm) and the lines (MIRZA_EN_LM_TEXT: a folder of
 * <name>.txt, one run of words a line). Without them the bench is skipped. Rerun: scripts/typing_bench_lm_en.sh
 * Report: mirza/build/typing-bench/model-report-en.txt
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class EnglishModelBenchTest {
    private val moduleDir = File(System.getProperty("user.dir")!!)
    private val en = MirzaLmLanguage.ENGLISH

    private class Score { var words = 0; var asked0 = 0; var hit0 = 0; var byHand = 0; var withKeyboard = 0 }

    @Test
    fun theEnglishModelAgainstTheEnglishTablesOnTheSameText() {
        val modelDir = File(System.getenv("MIRZA_EN_LM_DIR") ?: File(moduleDir, "build/english-lm").path)
        val texts = System.getenv("MIRZA_EN_LM_TEXT")?.let { File(it).listFiles { f -> f.name.endsWith(".txt") }?.sorted() }.orEmpty()
        assumeTrue("the English model and the held-out lines are not in git (scripts/typing_bench_lm_en.sh)", File(modelDir, "lm.int8.onnx").isFile && texts.isNotEmpty())
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found: the bench needs it to build the native dictionary for this machine", lib != null)
        val context = ApplicationProvider.getApplicationContext<AnyApplication>()
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        // The Persian engine first: it installs Mirza's tables, which are global (PersianTypingBench.Engine).
        val persian = PersianTypingBench.Engine(context, lib!!)
        val english = PersianTypingBench.Engine(context, lib, MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, persian = false)
        english.activate()
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) }
        val lm = MirzaLmPredictor(MirzaLmPieces.parse(File(modelDir, "pieces.tsv").readText(), en.wordMarks), env, env.createSession(File(modelDir, "lm.int8.onnx").path, options))

        val report = StringBuilder("English next-word model against the English tables (same text, the keyboard's own counting; owner, 21 Dec 2026)\n")
        report.appendLine("model: ${File(modelDir, "lm.int8.onnx").length()} bytes; the model has no time limit here; a word is found whatever its capitals")
        report.appendLine()
        report.appendLine("set".padEnd(14) + "lines".padStart(7) + "words".padStart(8) + "   next word in the 3: tables / +model" + "   keystrokes saved: tables / +model" + "   gain")
        val times = ArrayList<Long>()
        val allTables = Score()
        val allModel = Score()
        try {
            for (file in texts) {
                val runs = file.readLines().map { line -> line.split(' ').filter { it.isNotEmpty() } }.filter { it.isNotEmpty() }
                val tables = Score()
                val model = Score()
                for (run in runs) type(english, lm, run, tables, model, times)
                report.appendLine(row(file.nameWithoutExtension, runs.size, tables, model))
                for ((sum, part) in listOf(allTables to tables, allModel to model)) {
                    sum.words += part.words; sum.asked0 += part.asked0; sum.hit0 += part.hit0; sum.byHand += part.byHand; sum.withKeyboard += part.withKeyboard
                }
            }
        } finally {
            // The English engine switched the Persian-only steps off (a process-wide flag): back on for the tests after this one.
            persian.activate()
        }
        report.appendLine(row("all", 0, allTables, allModel))
        val s = MirzaNextWordLm.speed(times.toLongArray())
        report.appendLine()
        report.appendLine(String.format(Locale.ROOT, "model time per key (its words, then the ranking): p50 %.1f ms, p95 %.1f ms, max %.1f ms (%d keys, JVM on this machine, one thread)", s.p50Ms, s.p95Ms, s.maxMs, s.runs))
        println(report)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/model-report-en.txt").writeText(report.toString())
        assertTrue("no word was ever found on the strip: the bench is broken", allTables.byHand > allTables.withKeyboard && allModel.byHand > allModel.withKeyboard)
    }

    private fun saved(s: Score) = 100.0 * (s.byHand - s.withKeyboard) / s.byHand

    private fun row(name: String, lines: Int, tables: Score, model: Score) =
        name.padEnd(14) + (if (lines > 0) lines.toString() else "").padStart(7) + tables.words.toString().padStart(8) +
            (PersianTypingBench.pct(tables.hit0, tables.asked0) + " / " + PersianTypingBench.pct(model.hit0, model.asked0)).padStart(38) +
            String.format(Locale.ROOT, "%.1f%% / %.1f%%", saved(tables), saved(model)).padStart(36) +
            String.format(Locale.ROOT, "%+.1f", saved(model) - saved(tables)).padStart(7)

    /** One run of words, typed once: both strips come from the same answer of the engine at every key. */
    private fun type(engine: PersianTypingBench.Engine, lm: MirzaLmPredictor, run: List<String>, tables: Score, model: Score, times: MutableList<Long>) {
        fun has(strip: List<String>, target: String) = strip.any { it.equals(target, ignoreCase = true) }
        fun strip(list: List<CharSequence>, highlighted: Int, typed: String, words: List<String>) =
            MirzaSuggestionsPolicy.trim(MirzaNextWordLm.merge(list, highlighted, typed, words), highlighted).suggestions.map { it.toString() }
        /** The model's words for the strip, as MirzaFullKeyboardService.askLm makes them (the words before read as it reads them). */
        fun modelWords(before: String, typed: String, list: List<CharSequence>, highlighted: Int): List<String> {
            val prefix = en.prefix(typed) ?: return emptyList()
            val asked = MirzaNextWordLm.LOOK_BEHIND + typed.length
            val text = before.takeLast(asked)
            val context = en.context(text, typed, cut = text.length >= asked) ?: return emptyList()
            fun offered(word: String) = word != typed && !en.offensive(word)
            val t0 = System.nanoTime()
            val own = lm.predict(context, prefix).map { en.shown(it, typed, false) }.filter(::offered)
            val toRank = MirzaNextWordLm.toRank(list, highlighted, typed, own, en)
            val scores = if (toRank.size == own.size) null else lm.score(context, toRank.map { en.clean(it) }, Long.MAX_VALUE)
            val words = MirzaNextWordLm.ranked(toRank, scores, own.size).filter(::offered)
            times += System.nanoTime() - t0
            return words
        }
        engine.suggest.resetNextWordSentence()
        var previous: String? = null
        val before = StringBuilder()
        for (target in run) {
            val byHand = target.sumOf { engine.taps(it) } + 1
            var tapsTables = byHand
            var tapsModel = byHand
            if (previous != null) {
                val list: List<CharSequence> = ArrayList(engine.suggest.getNextSuggestions(previous, false))
                val hitTables = has(strip(list, -1, "", emptyList()), target)
                val hitModel = has(strip(list, -1, "", modelWords(before.toString(), "", list, -1)), target)
                tables.asked0++; model.asked0++
                if (hitTables) { tables.hit0++; tapsTables = 1 }
                if (hitModel) { model.hit0++; tapsModel = 1 }
            }
            val word = WordComposer()
            var taps = 0
            for ((i, ch) in target.withIndex()) {
                // Both columns have their word already: the rest of its letters changes nothing.
                if (tapsTables <= taps + 1 && tapsModel <= taps + 1) break
                engine.tap(word, ch)
                taps += engine.taps(ch)
                if (i + 1 == target.length) break
                val list: MutableList<CharSequence> = ArrayList(engine.suggest.getSuggestions(word))
                val highlighted = engine.rewriter.rewrite(word.typedWord, list, engine.suggest.lastValidSuggestionIndex, true)
                val typed = word.typedWord.toString()
                if (has(strip(list, highlighted, typed, emptyList()), target)) tapsTables = minOf(tapsTables, taps + 1)
                if (tapsModel > taps + 1 && has(strip(list, highlighted, typed, modelWords(before.toString() + typed, typed, list, highlighted)), target)) tapsModel = taps + 1
            }
            tables.words++; model.words++
            tables.byHand += byHand; model.byHand += byHand
            tables.withKeyboard += tapsTables; model.withKeyboard += tapsModel
            before.append(target).append(' ')
            previous = target
        }
    }
}
