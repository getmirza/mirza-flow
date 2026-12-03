package app.getmirza.keyboard.full.bench

import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Work package D1 (owner, 25 Nov 2026: "the dictionary is weak and out of date; where it should correct, it does
 * not"). Everyday words and typical typos that must keep working, typed through the real keyboard code (the
 * typing bench's engine: layout, touch-to-key, native dictionary, Mirza's half-space and typo fixers).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class PersianDictionaryRegressionTest {
    companion object {
        /** Typed letters (half-spaces left out, as people type) -> what space must write. */
        val EVERYDAY = listOf(
            // spoken verbs and forms (the half-space comes by itself)
            "میخوام" to "می‌خوام", "میرم" to "می‌رم", "بریم" to "بریم", "نمیشه" to "نمی‌شه", "میتونم" to "می‌تونم",
            "میتونی" to "می‌تونی", "میدونم" to "می‌دونم", "میاد" to "میاد", "نمیدونم" to "نمی‌دونم",
            // spoken plurals and endings
            "کتابا" to "کتابا", "خونهمون" to "خونه‌مون", "بچهها" to "بچه‌ها", "آنها" to "آنها",
            // phone and internet words
            "لینک" to "لینک", "اپ" to "اپ", "استوری" to "استوری", "گوشی" to "گوشی", "آنلاین" to "آنلاین",
            "دانلود" to "دانلود", "آپدیت" to "آپدیت", "پیامک" to "پیامک",
            // apps and brands
            "اینستاگرام" to "اینستاگرام", "تلگرام" to "تلگرام", "واتساپ" to "واتساپ", "سامسونگ" to "سامسونگ",
            "دیجیکالا" to "دیجی‌کالا", "اسنپ" to "اسنپ",
            // months and cities
            "فروردین" to "فروردین", "اردیبهشت" to "اردیبهشت", "آذر" to "آذر", "اسفند" to "اسفند",
            "تهران" to "تهران", "اصفهان" to "اصفهان", "شیراز" to "شیراز", "مشهد" to "مشهد", "تبریز" to "تبریز",
            // names
            "علی" to "علی", "مریم" to "مریم", "فاطمه" to "فاطمه",
            // chat words
            "سلام" to "سلام", "مرسی" to "مرسی", "ممنونم" to "ممنونم", "باشه" to "باشه", "حتما" to "حتما",
            "چطوری" to "چطوری", "عزیزم" to "عزیزم", "خداحافظ" to "خداحافظ",
        )

        /** Typos (typed at the key centres) -> what space must write. */
        val TYPOS = listOf(
            "میخوم" to "می‌خوام", // missing letter + half-space
            "گوشیی" to "گوشی", // doubled letter
            "تهارن" to "تهران", // swapped letters
            "خوببی" to "خوبی", // doubled letter
            "کناب" to "کتاب", // near key ن for ت
            "اینستاگرم" to "اینستاگرام", // missing letter
            "سامسونک" to "سامسونگ", // near key ک for گ
            "تلگارم" to "تلگرام", // swapped letters
            "آنلان" to "آنلاین", // missing letter
            "فرداا" to "فردا", // doubled letter
            "ببخشیر" to "ببخشید", // near key ر for د
            "عزیرم" to "عزیزم", // near key ر for ز
            "اصفان" to "اصفهان", // missing letter
            "كتاب" to "کتاب", // Arabic kaf from another keyboard
            "زندگي" to "زندگی", // Arabic yeh from another keyboard
            "سلاام" to "سلام", // doubled letter
            "چطوزی" to "چطوری", // near key ز for ر
            "امروزز" to "امروز", // doubled letter
            "مرسس" to "مرسی", // near key س for ی
            "خونهمون" to "خونه‌مون", // missing half-space
            "میشه" to "می‌شه", // missing half-space
            "دانلد" to "دانلود", // wave 2a, D1: a corpus misspelling no longer protects itself
            "خیلیی" to "خیلی", // D1b: in the real-word table, but far rarer than its word
            "قفط" to "فقط", // D1b: the same, swapped letters
            // D1b review 1, F2: joined forms that are not words, which the «…ی» rule had left joined
            "میگی" to "می‌گی", "میشی" to "می‌شی", "دانشآموزی" to "دانش‌آموزی",
            "پیچده" to "پیچیده", // D1b review 1, F1: a corpus typo dropped from the real-word table
        )

        /** Correct words space must leave alone (spec principle 3). */
        val KEEP = listOf(
            "دستت", "تعمیرش", "عادتت", "زینبم", "hello", "OK",
            // wave 2a review, D1: valid forms the list lacks, which space used to rewrite (bench replay, 25 Nov)
            "گذاردیم", "بمالیم", "مغازله", "کورسو",
            // D1 second review, D1-R2: real words the list lacks, and a joined form that is also a word
            "مسته", "رافق", "میدانی",
            // D1b review 1: hand-reviewed real words Space used to replace, and a joined word with no half-space form
            "باهش", "مدراس", "نالیده", "میلادی",
        )

        private var engine: PersianTypingBench.Engine? = null

        @BeforeClass @JvmStatic
        fun checkCompiler() {
            assumeTrue("g++ not found", PersianTypingBench.nativeLibrary(File(System.getProperty("user.dir")!!)) != null)
        }
    }

    private fun engine(): PersianTypingBench.Engine {
        val context = ApplicationProvider.getApplicationContext<AnyApplication>()
        SharedPrefsHelper.setPrefsValue("settings_key_use_contacts_dictionary", false)
        return PersianTypingBench.Engine(context, PersianTypingBench.nativeLibrary(File(System.getProperty("user.dir")!!))!!)
    }

    private fun failures(cases: List<Pair<String, String>>, e: PersianTypingBench.Engine): List<String> = cases.mapNotNull { (typed, want) ->
        e.suggest.resetNextWordSentence()
        val (strip, space) = e.type(typed)
        if (space == want && want in strip.plus(typed)) null else "$typed: space wrote «$space», strip $strip, want «$want»"
    }

    @Test
    fun everydayWordsAndTyposAndCorrectWords() {
        val e = engine()
        assertTrue("at least 40 everyday words and 20 typos", EVERYDAY.size >= 40 && TYPOS.size >= 20)
        val everyday = failures(EVERYDAY, e)
        val typos = failures(TYPOS, e)
        val kept = KEEP.mapNotNull { word ->
            e.suggest.resetNextWordSentence()
            val (_, space) = e.type(word)
            if (space == word) null else "$word: space wrote «$space»"
        }
        assertTrue("everyday words:\n" + everyday.joinToString("\n"), everyday.isEmpty())
        assertTrue("typos:\n" + typos.joinToString("\n"), typos.isEmpty())
        assertTrue("correct words changed:\n" + kept.joinToString("\n"), kept.isEmpty())
    }

    @Test
    fun offensiveWordsAreTypeableButNeverOffered() {
        val e = engine()
        // Typed in full, space keeps it (never "corrected" into another word).
        val (_, space) = e.type("کیر")
        assertTrue("space wrote «$space»", space == "کیر")
        // Never offered while typing another word or after a word.
        val (strip, _) = e.type("کی")
        assertTrue("strip $strip", "کیر" !in strip)
        e.suggest.resetNextWordSentence()
        for (previous in listOf("سلام", "تو", "این", "خیلی")) {
            val next = e.nextWords(previous)
            assertTrue("after $previous: $next", next.none { it == "کیر" || it == "کون" || it == "جنده" })
        }
    }
}
