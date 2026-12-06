package app.getmirza.keyboard.full.bench

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaFullKeyboardApp
import app.getmirza.keyboard.full.bench.PersianTypingBench.TypingScore
import app.getmirza.keyboard.full.bench.PersianTypingBench.pct
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.gesturetyping.GestureTypingDetector
import com.anysoftkeyboard.saywhat.PublicNotice
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Typing-quality bench (keyboard/TYPING_BENCH.md). Prints the numbers and writes them to
 * mirza/build/typing-bench/report.txt. It measures; it does not fail on a worse number. Rerun:
 * fullkeyboard/scripts/typing_bench.sh
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class TypingQualityBenchTest {
    /** The full keyboard's app without Mirza's sign-in, reporting and update start-up (MirzaFullKeyboardApp). */
    class BenchApp : AnyApplication() {
        override fun createPublicNotices(): List<PublicNotice> = emptyList()
        override fun onSharedPreferencesReady(sp: SharedPreferences) {}
    }

    @Test
    fun persianTypingQuality() {
        val moduleDir = File(System.getProperty("user.dir")!!)
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found: the bench needs it to build the native dictionary for this machine", lib != null)
        val context = ApplicationProvider.getApplicationContext<AnyApplication>()
        // A fresh install with no contacts permission: no contacts dictionary.
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)

        val engine = PersianTypingBench.Engine(context, lib!!)
        // The wiring works: the half-space table reaches the strip and space, the next-word table follows a word.
        val (halfSpaceStrip, halfSpaceSpace) = engine.type("میروم")
        assertTrue(halfSpaceStrip.toString(), "می\u200Cروم" in halfSpaceStrip && halfSpaceSpace == "می\u200Cروم")
        engine.suggest.resetNextWordSentence()
        assertTrue("no next word after «سلام»", engine.nextWords("سلام").isNotEmpty())
        // The replay sends the key the touch step finds, not the key it meant: a tap on «ل»'s centre writes «ل».
        val lam = engine.keyFor('ل')!!.first
        val probe = com.anysoftkeyboard.dictionaries.WordComposer()
        engine.tapAt(probe, com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterX(lam), com.anysoftkeyboard.keyboards.Keyboard.Key.getCenterY(lam))
        assertTrue("touch-to-key: ${probe.typedWord}", probe.typedWord.toString() == "ل")
        val text = javaClass.classLoader!!.getResourceAsStream("typing_bench/testset.tsv")!!.readBytes()
        val sentences = PersianTypingBench.testSet(String(text, Charsets.UTF_8))
        val byRegister = linkedMapOf("all" to TypingScore(), "conversational" to TypingScore(), "formal" to TypingScore())
        val changed = mutableListOf<String>()
        for (sentence in sentences) {
            val score = PersianTypingBench.typeSentence(engine, sentence, changed)
            byRegister.getValue("all") += score
            byRegister.getValue(sentence.register) += score
        }

        val typoSet = PersianTypingBench.typoSet(engine, sentences)
        val typoMisses = mutableListOf<String>()
        val typos = PersianTypingBench.typos(engine, typoSet, typoMisses)
        val unknown = sentences.flatMap { it.words.flatten() }.filter { !engine.suggest.isValidWord(it) }
            .groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })

        val detector = PersianTypingBench.gestureDetector(engine)
        // A fixed word list (the 200 most frequent words of the list before D1), so a new dictionary is measured on
        // the same words; without the file, the 200 most frequent words of the current dictionary.
        val fixedSwipe = javaClass.classLoader!!.getResourceAsStream("typing_bench/swipe_words.txt")?.readBytes()?.let { String(it, Charsets.UTF_8) }
            ?.lineSequence()?.filter { it.isNotBlank() && !it.startsWith("#") }?.toList()
        val common = fixedSwipe ?: PersianTypingBench.commonWords(engine, 200)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/swipe-words.txt").writeText(common.joinToString("\n"))
        val clean = PersianTypingBench.swipe(engine, detector, common, 0.0, 0)
        val jitter = (1..3L).map { PersianTypingBench.swipe(engine, detector, common, 0.25, it) }

        val report = buildString {
            val digest = MessageDigest.getInstance("SHA-256").digest(text).take(6).joinToString("") { "%02x".format(it) }
            val counts = sentences.groupingBy { it.register }.eachCount()
            appendLine("Mirza typing bench (F3). Test set: ${sentences.size} sentences $counts, sha256 $digest")
            appendLine()
            appendLine("Suggestions: correct word among the 3 shown        all   conversational   formal")
            fun row(label: String, value: (TypingScore) -> String) =
                appendLine(label.padEnd(48) + byRegister.values.joinToString("") { value(it).padStart(9) })
            row("  words") { it.words.toString() }
            for (k in 0..PersianTypingBench.MAX_PREFIX) {
                val label = if (k == 0) "  before typing (word after a word)" else "  after $k letter" + if (k > 1) "s" else ""
                row(label) { pct(it.hit[k], it.shown[k]) }
            }
            row("Keystrokes saved") { pct(it.tapsByHand - it.tapsWithKeyboard, it.tapsByHand) }
            row("Words in the dictionary") { pct(it.inDictionary, it.words) }
            row("Space after the full word writes it") { pct(it.spaceWritesWord, it.words) }
            row("Space changes a correctly typed word") { pct(it.spaceChangesCorrectWord, it.typedIsWord) }
            appendLine()
            appendLine("Typos: one error per test word of 3+ letters (seeded)  count  corrected  in the 3  left  wrong word")
            for ((kind, t) in typos) {
                appendLine(
                    "  ${kind.padEnd(50)}" + t.count.toString().padStart(6) + pct(t.corrected, t.count).padStart(11) +
                        pct(t.inStrip, t.count).padStart(10) + pct(t.leftAsTyped, t.count).padStart(6) + pct(t.wrongWord, t.count).padStart(12),
                )
            }
            appendLine()
            appendLine("Swipe: ${common.size} frequent words (2+ letters, fixed list)              top 1    top 3")
            appendLine("  exact path through key centres".padEnd(66) + pct(clean.top1, clean.words).padStart(7) + pct(clean.top3, clean.words).padStart(9))
            val j1 = jitter.sumOf { it.top1 }
            val j3 = jitter.sumOf { it.top3 }
            val jn = jitter.sumOf { it.words }
            appendLine("  turning points moved by 0.25 key width (3 seeds)".padEnd(66) + pct(j1, jn).padStart(7) + pct(j3, jn).padStart(9))
            appendLine("  exact-path misses (word→written): " + clean.misses.joinToString(" "))
        }
        // English and the monkeytype sets come after the Persian numbers, which do not change.
        val numbers = linkedMapOf<String, Double>()
        val full = report + englishAndMonkeytype(context, lib!!, engine, detector, common, moduleDir, numbers)
        // The English engine switched the Persian-only steps off (MirzaTypoFix.persianActive, a process-wide flag):
        // switch them back, so the tests that run after this bench in the same JVM see the Persian keyboard.
        engine.activate()
        println(full)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/report.txt").writeText(full)
        // Details for diagnosis (not part of the numbers): unknown test words with their count, and every typo that
        // space did not fix (kind, word, typed, space wrote, strip).
        File(moduleDir, "build/typing-bench/unknown-words.tsv").writeText(unknown.joinToString("\n") { "${it.value}\t${it.key}" })
        File(moduleDir, "build/typing-bench/typo-misses.tsv").writeText(typoMisses.joinToString("\n"))
        File(moduleDir, "build/typing-bench/changed-correct-words.tsv").writeText(changed.joinToString("\n"))

        val all = byRegister.getValue("all")
        assertTrue("no suggestion ever matched: the bench is broken", all.hit.sum() > 0)
        assertTrue("no swipe matched: the bench is broken", clean.top1 > 0)
        // Regression floors (keyboard/TYPING_BENCH.md, after the swipe frequency factor of 1.5 dp and the case rule).
        // The bench is deterministic: a floor sits about a point under the measured value.
        assertTrue("the app's swipe frequency factor is the benched 1.5 dp",
            Math.abs(engine.context.resources.getDimension(engine.context.resources.getIdentifier("gesture_typing_frequency_factor", "dimen", engine.context.packageName)) - 1.5) < 1e-6)
        fun floor(name: String, value: Double, minimum: Double) =
            assertTrue("$name is ${"%.1f".format(value)}%, below the floor ${minimum}%", value >= minimum)
        // A7 (26 Nov): swipe candidates ranked by letter coverage too; the plan's target is 9 of 10 common words.
        assertTrue("the app's swipe coverage ranking is the benched one (8, 1.5)",
            GestureTypingDetector.sMirzaCoverageFactor == 8.0 && GestureTypingDetector.sMirzaCoverageTolerance == 1.5)
        assertTrue("the app's swipe shape ranking is the benched one (16, 0.2)", GestureTypingDetector.sMirzaShapeFactor == 16.0 && GestureTypingDetector.sMirzaShapeFree == 0.2)
        floor("Persian 200 swipe, exact path, top 1", 100.0 * clean.top1 / clean.words, 92.0)
        floor("Persian 200 swipe, moved 0.25 key width, top 1", 100.0 * jitter.sumOf { it.top1 } / jitter.sumOf { it.words }, 83.0)
        floor("Persian 200 swipe, moved 0.25 key width, top 3", 100.0 * jitter.sumOf { it.top3 } / jitter.sumOf { it.words }, 86.0)
        // The monkeytype floors need the fetched lists (scripts/typing_bench/fetch_monkeytype.py); without them they are skipped.
        numbers["persian exact top 1"]?.let { floor("monkeytype persian swipe, exact path, top 1", it, 81.0) }
        numbers["english exact top 1"]?.let { floor("monkeytype english swipe, exact path, top 1", it, 86.0) }
    }

    private fun StringBuilder.metric(label: String, vararg values: String) =
        appendLine(label.padEnd(48) + values.joinToString("") { it.padStart(11) })

    /**
     * English (the full keyboard's English layout and dictionary, Tatoeba English sentences) and the four monkeytype
     * lists, each typed as one running text: the next-word state follows the list order, which is random for
     * monkeytype. Monkeytype's lists are not in the repository; without the fetched files this part says so.
     */
    private fun englishAndMonkeytype(
        context: Context,
        nativeLib: File,
        persianEngine: PersianTypingBench.Engine,
        persianSwipe: GestureTypingDetector,
        persianCommon: List<String>,
        moduleDir: File,
        numbers: MutableMap<String, Double>,
    ): String {
        val out = StringBuilder()
        val english = PersianTypingBench.Engine(context, nativeLib, MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, persian = false)
        english.activate()
        val enText = javaClass.classLoader!!.getResourceAsStream("typing_bench/testset_en.tsv")!!.readBytes()
        val enSentences = PersianTypingBench.testSet(String(enText, Charsets.UTF_8), PersianTypingBench.WORD_EN)
        val en = TypingScore()
        for (sentence in enSentences) en += PersianTypingBench.typeSentence(english, sentence)
        val enTypos = PersianTypingBench.typos(english, PersianTypingBench.typoSet(english, enSentences))

        out.appendLine()
        out.appendLine("English (Tatoeba English, ${enSentences.size} sentences, lower-cased): suggestions and keystrokes  value")
        out.metric("  words", en.words.toString())
        out.metric("  before typing (word after a word)", PersianTypingBench.pct(en.hit[0], en.shown[0]))
        for (k in 1..PersianTypingBench.MAX_PREFIX) {
            out.metric("  after $k letter" + if (k > 1) "s" else "", PersianTypingBench.pct(en.hit[k], en.shown[k]))
        }
        out.metric("Keystrokes saved", PersianTypingBench.pct(en.tapsByHand - en.tapsWithKeyboard, en.tapsByHand))
        out.metric("Words in the dictionary", PersianTypingBench.pct(en.inDictionary, en.words))
        out.metric("Space after the full word writes it", PersianTypingBench.pct(en.spaceWritesWord, en.words))
        out.metric("Space changes a correctly typed word", PersianTypingBench.pct(en.spaceChangesCorrectWord, en.typedIsWord))
        out.appendLine("English typos (one per word, seeded)     count  corrected  in the 3  left  wrong word")
        for ((kind, t) in enTypos) {
            out.appendLine(
                "  ${kind.padEnd(50)}" + t.count.toString().padStart(6) + PersianTypingBench.pct(t.corrected, t.count).padStart(11) +
                    PersianTypingBench.pct(t.inStrip, t.count).padStart(10) + PersianTypingBench.pct(t.leftAsTyped, t.count).padStart(6) +
                    PersianTypingBench.pct(t.wrongWord, t.count).padStart(12),
            )
        }

        val lists = MonkeytypeSets.load(File(moduleDir, "build/typing-bench/monkeytype"))
        if (lists == null) {
            out.appendLine()
            out.appendLine("Monkeytype word lists: not fetched (scripts/typing_bench/fetch_monkeytype.py), skipped.")
            return out.toString()
        }
        val swipeMisses = StringBuilder()
        val letterMisses = StringBuilder()
        val swipeDetails = StringBuilder()
        val englishSwipe = PersianTypingBench.gestureDetector(english)
        val columns = lists.map { (name, raw) ->
            val engine = if (name.startsWith("english")) english else persianEngine
            engine.activate()
            val words = MonkeytypeSets.typeable(raw, engine)
            val misses = mutableListOf<String>()
            val score = PersianTypingBench.typeSentence(engine, PersianTypingBench.Sentence(0, "monkeytype", listOf(words)), null, misses)
            misses.forEach { letterMisses.appendLine("$name\t$it") }
            val swipeWords = words.filter { it.length >= 2 }
            val detector = if (engine === english) englishSwipe else persianSwipe
            val details = mutableListOf<String>()
            val clean = PersianTypingBench.swipe(engine, detector, swipeWords, 0.0, 0, details)
            details.forEach { swipeDetails.appendLine("$name\t$it") }
            numbers["$name exact top 1"] = 100.0 * clean.top1 / clean.words
            val jitter = (1..3L).map { PersianTypingBench.swipe(engine, detector, swipeWords, 0.25, it) }
            swipeMisses.appendLine("$name\t" + clean.misses.joinToString(" "))
            listOf(
                raw.size.toString() + "→" + words.size,
                PersianTypingBench.pct(score.inDictionary, score.words),
                PersianTypingBench.pct(score.hit[0], score.shown[0]),
            ) + (1..PersianTypingBench.MAX_PREFIX).map { PersianTypingBench.pct(score.hit[it], score.shown[it]) } + listOf(
                PersianTypingBench.pct(score.tapsByHand - score.tapsWithKeyboard, score.tapsByHand),
                PersianTypingBench.pct(score.spaceWritesWord, score.words),
                swipeWords.size.toString(),
                PersianTypingBench.pct(clean.top1, clean.words),
                PersianTypingBench.pct(clean.top3, clean.words),
                PersianTypingBench.pct(jitter.sumOf { it.top1 }, jitter.sumOf { it.words }),
                PersianTypingBench.pct(jitter.sumOf { it.top3 }, jitter.sumOf { it.words }),
            )
        }
        File(moduleDir, "build/typing-bench/monkeytype-swipe-misses.tsv").writeText(swipeMisses.toString())
        // The six-factor sweep is slow (a detector per factor): only with TYPING_BENCH_SWEEP=1 (scripts/typing_bench.sh --sweep).
        if (System.getenv("TYPING_BENCH_SWEEP") == "1") {
        out.appendLine()
        out.appendLine("Swipe frequency factor (sweep; the app uses 1.5 dp, was 2.5): exact path top 1 / top 3")
        out.appendLine("  factor      Persian 200 exact   Persian 200 jittered   persian mt   english mt   english_1k")
        val mtEnglish = lists.getValue("english").let { MonkeytypeSets.typeable(it, english) }.filter { it.length >= 2 }
        val mtEnglish1k = lists.getValue("english_1k").let { MonkeytypeSets.typeable(it, english) }.filter { it.length >= 2 }
        val mtPersian = lists.getValue("persian").let { MonkeytypeSets.typeable(it, persianEngine) }.filter { it.length >= 2 }
        val persian200 = persianCommon
        for (factor in listOf(0.0, 0.5, 1.0, 1.5, 2.5, 4.0)) {
            val pd = PersianTypingBench.gestureDetector(persianEngine, factor)
            val ed = PersianTypingBench.gestureDetector(english, factor)
            fun pair(engine: PersianTypingBench.Engine, det: GestureTypingDetector, words: List<String>, jitter: Double = 0.0): String {
                val r = if (jitter == 0.0) listOf(PersianTypingBench.swipe(engine, det, words, 0.0, 0))
                    else (1..3L).map { PersianTypingBench.swipe(engine, det, words, jitter, it) }
                val n = r.sumOf { it.words }
                return PersianTypingBench.pct(r.sumOf { it.top1 }, n) + " / " + PersianTypingBench.pct(r.sumOf { it.top3 }, n)
            }
            out.appendLine("  %-10s".format(factor) + pair(persianEngine, pd, persian200).padStart(20) +
                pair(persianEngine, pd, persian200, 0.25).padStart(22) + pair(persianEngine, pd, mtPersian).padStart(15) +
                pair(english, ed, mtEnglish).padStart(13) + pair(english, ed, mtEnglish1k).padStart(13))
        }
        }
        File(moduleDir, "build/typing-bench/monkeytype-letter-misses.tsv").writeText(letterMisses.toString())
        File(moduleDir, "build/typing-bench/monkeytype-swipe-details.tsv").writeText(swipeDetails.toString())

        out.appendLine()
        out.appendLine("Monkeytype word lists (GPL-3.0, bench only; words typed in list order)".padEnd(48) + lists.keys.joinToString("") { it.padStart(11) })
        out.metric("  words (typed, of the list)", *columns.map { it[0] }.toTypedArray())
        out.metric("  in the dictionary", *columns.map { it[1] }.toTypedArray())
        out.metric("  before typing (word after a word)", *columns.map { it[2] }.toTypedArray())
        for (k in 1..PersianTypingBench.MAX_PREFIX) {
            out.metric("  after $k letter" + if (k > 1) "s" else "", *columns.map { it[2 + k] }.toTypedArray())
        }
        out.metric("Keystrokes saved", *columns.map { it[2 + PersianTypingBench.MAX_PREFIX + 1] }.toTypedArray())
        out.metric("Space after the full word writes it", *columns.map { it[2 + PersianTypingBench.MAX_PREFIX + 2] }.toTypedArray())
        out.metric("Swipe: words of 2+ letters", *columns.map { it[2 + PersianTypingBench.MAX_PREFIX + 3] }.toTypedArray())
        out.metric("  exact path: top 1", *columns.map { it[2 + PersianTypingBench.MAX_PREFIX + 4] }.toTypedArray())
        out.metric("  exact path: top 3", *columns.map { it[2 + PersianTypingBench.MAX_PREFIX + 5] }.toTypedArray())
        out.metric("  moved 0.25 key width: top 1", *columns.map { it[2 + PersianTypingBench.MAX_PREFIX + 6] }.toTypedArray())
        out.metric("  moved 0.25 key width: top 3", *columns.map { it[2 + PersianTypingBench.MAX_PREFIX + 7] }.toTypedArray())
        return out.toString()
    }
}
