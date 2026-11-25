package app.getmirza.keyboard.full.bench

import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.bench.PersianTypingBench.TypingScore
import app.getmirza.keyboard.full.bench.PersianTypingBench.pct
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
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
        println(report)
        File(moduleDir, "build/typing-bench").mkdirs()
        File(moduleDir, "build/typing-bench/report.txt").writeText(report)
        // Details for diagnosis (not part of the numbers): unknown test words with their count, and every typo that
        // space did not fix (kind, word, typed, space wrote, strip).
        File(moduleDir, "build/typing-bench/unknown-words.tsv").writeText(unknown.joinToString("\n") { "${it.value}\t${it.key}" })
        File(moduleDir, "build/typing-bench/typo-misses.tsv").writeText(typoMisses.joinToString("\n"))
        File(moduleDir, "build/typing-bench/changed-correct-words.tsv").writeText(changed.joinToString("\n"))

        val all = byRegister.getValue("all")
        assertTrue("no suggestion ever matched: the bench is broken", all.hit.sum() > 0)
        assertTrue("no swipe matched: the bench is broken", clean.top1 > 0)
    }
}
