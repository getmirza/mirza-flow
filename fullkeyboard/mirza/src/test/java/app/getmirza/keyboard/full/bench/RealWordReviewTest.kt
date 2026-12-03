package app.getmirza.keyboard.full.bench

import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.MirzaTypoFixKeys
import app.getmirza.keyboard.full.PersianLexicon
import app.getmirza.keyboard.full.PersianTypoFixer
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.rx.TestRxSchedulers
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * K4 (D1 second review, D1-R2): every word of persian_realwords.tsv that changes what space writes is hand-reviewed.
 * The table keeps a word from being "corrected"; a word no person read may be a corpus typo that now stays, so a
 * rebuilt table (new corpora, another word list) must not bring unread words in. Lists:
 * addons/languages/persian/pack/dictionary/tools/realwords_keep.tsv and realwords_drop.tsv.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class RealWordReviewTest {
    private val moduleDir = File(System.getProperty("user.dir")!!)
    private val tools = File(moduleDir, "../addons/languages/persian/pack/dictionary/tools")
    private val table = PersianLexicon.parse(File(moduleDir, "src/main/assets/persian_realwords.tsv").readText())

    /** word -> decision (K or T) of a review file; a word listed twice in one file fails. */
    private fun reviewed(name: String): Map<String, String> {
        val rows = File(tools, name).readLines().filter { !it.startsWith("#") && '\t' in it }.map { it.split('\t') }
        val twice = rows.groupBy { it[0] }.filter { it.value.size > 1 }.keys
        assertTrue("$name lists a word twice: $twice", twice.isEmpty())
        for (r in rows) {
            assertTrue("$name: «${r[0]}» needs K or T", r[4] == "K" || r[4] == "T")
            assertTrue("$name: «${r[0]}» needs a reason", r.getOrNull(5).orEmpty().isNotBlank())
        }
        return rows.associate { it[0] to it[4] }
    }

    private fun stored(word: String): Int? = table.find(word).takeIf { it >= 0 && table.spelling(it) == word }?.let(table::score)

    @Test fun `every table word that space would change without the table is in exactly one reviewed list`() {
        val keep = reviewed("realwords_keep.tsv")
        val drop = reviewed("realwords_drop.tsv")
        assertEquals("words in both lists", emptySet<String>(), keep.keys intersect drop.keys)

        // The fixer as the keyboard builds it (the shipped typo table, the Persian layout's keys), without the table.
        val context = ApplicationProvider.getApplicationContext<AnyApplication>()
        val keyboard = AnyApplication.getKeyboardFactory(context).getAddOnById(PersianTypingBench.PERSIAN_KEYBOARD_ID)
            .createKeyboard(Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
        keyboard.loadKeyboard(PersianTypingBench.PHONE)
        TestRxSchedulers.drainAllTasks()
        val fixer = PersianTypoFixer(PersianLexicon.parse(File(moduleDir, "src/main/assets/persian_words.tsv").readText()))
        fixer.setKeys(MirzaTypoFixKeys.of(keyboard))
        val unread = (0 until table.size).map(table::spelling).filter { word ->
            fixer.rewrite(word, mutableListOf(word), -1, true) >= 0 && word !in keep && word !in drop
        }
        assertTrue("${unread.size} words kept from space's fix and read by no one: ${unread.take(40)}", unread.isEmpty())
    }

    @Test fun `the table holds what the two lists decided`() {
        val keep = reviewed("realwords_keep.tsv")
        val drop = reviewed("realwords_drop.tsv")
        val mark = PersianTypoFixer.ALWAYS_KEEP
        // realwords_keep.tsv: K = always kept; T = in the table with its corpus score (space still fixes it).
        assertEquals("K of the keep list without the mark", emptyList<String>(), keep.filter { it.value == "K" && stored(it.key) != mark }.keys.toList())
        assertEquals("T of the keep list not in the table, or marked", emptyList<String>(), keep.filter { it.value == "T" && (stored(it.key) ?: mark) == mark }.keys.toList())
        // realwords_drop.tsv: T = left out in every spelling of its letters; K = in the table with its corpus score.
        assertEquals("T of the drop list still in the table", emptyList<String>(), drop.filter { it.value == "T" && table.find(it.key) >= 0 }.keys.toList())
        assertEquals("K of the drop list not in the table, or marked", emptyList<String>(), drop.filter { it.value == "K" && (stored(it.key) ?: mark) == mark }.keys.toList())
        val marked = (0 until table.size).filter { table.score(it) == mark }.map(table::spelling)
        assertEquals("marked words no list decided", emptyList<String>(), marked.filter { keep[it] != "K" })
    }
}
