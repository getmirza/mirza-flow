package app.getmirza.keyboard.full.bench

import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaTypoFix
import app.getmirza.keyboard.full.PersianTypoFixer
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1b review 1, F1: the pool the real-word lists were hand-reviewed from (realwords_keep.txt, realwords_drop.txt).
 * Types every word of persian_realwords.tsv through the bench engine, with and without the real-word table, and
 * writes mirza/build/realword-audit/audit.tsv: word, its stored score, what space writes with the table and
 * without it, the fixer's best word, its score, the kind of error and the score gap. A tool, not a check: it runs
 * only with MIRZA_REALWORD_AUDIT=1 (`MIRZA_REALWORD_AUDIT=1 ./gradlew :mirza:testDebugUnitTest --tests '*RealWordAuditTest'`).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class RealWordAuditTest {
    @Test
    fun auditTheRealWordTable() {
        assumeTrue("set MIRZA_REALWORD_AUDIT=1", System.getenv("MIRZA_REALWORD_AUDIT") == "1")
        val moduleDir = File(System.getProperty("user.dir")!!)
        val lib = PersianTypingBench.nativeLibrary(moduleDir)
        assumeTrue("g++ not found", lib != null)
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        val e = PersianTypingBench.Engine(ApplicationProvider.getApplicationContext<AnyApplication>(), lib!!)
        val deadline = System.currentTimeMillis() + 60_000
        while (MirzaTypoFix.realWords == null && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val fixer = MirzaTypoFix.fixer!!
        val table = checkNotNull(MirzaTypoFix.realWords)
        val out = File(moduleDir, "build/realword-audit").also { it.mkdirs() }.resolve("audit.tsv")
        out.bufferedWriter().use { w ->
            w.write("word\tstored\twith\twithout\tfix\tfixScore\tedit\tgap\n")
            for (i in 0 until table.size) {
                val word = table.spelling(i)
                fixer.realWords = table
                e.suggest.resetNextWordSentence()
                val with = e.type(word).second
                fixer.realWords = null
                e.suggest.resetNextWordSentence()
                val without = e.type(word).second
                val fix = fixer.best(word)
                val gap = fix?.let { it.score - (table.score(i) - PersianTypoFixer.REAL_WORD_OFFSET) }
                w.write("$word\t${table.score(i)}\t$with\t$without\t${fix?.word ?: ""}\t${fix?.score ?: ""}\t${fix?.edit ?: ""}\t${gap ?: ""}\n")
            }
        }
        fixer.realWords = table
        println("real-word audit: ${table.size} words -> $out")
    }
}
