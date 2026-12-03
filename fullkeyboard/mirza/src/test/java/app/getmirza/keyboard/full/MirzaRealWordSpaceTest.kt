package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1 second review, D1-R2 (High): space must not replace a real Persian word that the shipped list lacks
 * («وقتی مسته رانندگی نمی‌کنه» became «پسته», the name «رافق» became «بافق»), and a joined form that is itself a word
 * («پژوهش میدانی») is not changed into the half-space verb («می‌دانی»). The other spelling stays in the strip. Real
 * typos are still corrected («کناب» → «کتاب»). The real service with the shipped half-space, typo and real-word tables.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaRealWordSpaceTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        kb.start()
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        kb.waitFor("dictionaries") {
            MirzaTypoFix.fixer != null && MirzaTypoFix.realWords != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null
        }
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.reopen()
    }

    @After
    fun tearDown() = kb.stop()

    /** Types [word] and returns the strip just before space. */
    private fun typeWord(word: String): List<String> {
        kb.type(word)
        return kb.service.strip()
    }

    private fun write(vararg words: String) = words.forEach { kb.type(it); kb.space() }

    @Test
    fun `a real word the list lacks stays as typed and its near word is offered`() {
        val strip = typeWord("مسته")
        assertTrue("«پسته» offered: $strip", "پسته" in strip)
        kb.space()
        assertEquals("مسته ", kb.field.value)
    }

    @Test
    fun `the owner's sentence keeps its words`() {
        write("وقتی", "مسته", "رانندگی", "نمیکنه")
        assertEquals("وقتی مسته رانندگی نمی‌کنه ", kb.field.value)
    }

    @Test
    fun `a name the list lacks stays as typed`() {
        val strip = typeWord("رافق")
        assertTrue("«بافق» offered: $strip", "بافق" in strip)
        kb.space()
        kb.type("تقی")
        kb.space()
        assertEquals("رافق تقی ", kb.field.value)
    }

    @Test
    fun `a real typo is still corrected`() {
        write("کناب")
        assertEquals("کتاب ", kb.field.value)
    }

    @Test
    fun `K4 review 1 - two typos kept by mistake are corrected again`() {
        write("مهربه", "مهملی")
        assertEquals("مهریه مخملی ", kb.field.value)
    }

    @Test
    fun `K4 review 1 - a second accepted spelling of a name or loanword stays as typed`() {
        write("الزایمر", "اپارتمان", "ادولف")
        assertEquals("الزایمر اپارتمان ادولف ", kb.field.value)
    }

    @Test
    fun `a typo of a common word is corrected even though the corpus has it`() {
        // In the real-word table (seen 10+ times), but over 200 points below the fix: «خیلیی», «قفط», «ایارن».
        write("خیلیی", "قفط", "ایارن")
        assertEquals("خیلی فقط ایران ", kb.field.value)
    }

    @Test
    fun `an ambiguous half-space form stays and the bar offers the other form`() {
        val strip = typeWord("میدانی")
        assertTrue("«می‌دانی» offered: $strip", "می‌دانی" in strip)
        kb.space()
        assertEquals("میدانی ", kb.field.value)
    }

    @Test
    fun `the reviewer's phrase with the ambiguous form stays`() {
        write("پژوهش", "میدانی")
        assertEquals("پژوهش میدانی ", kb.field.value)
    }

    @Test
    fun `an unambiguous half-space form is still written on space`() {
        write("میروم")
        assertEquals("می‌روم ", kb.field.value)
    }

    /** D1b review 1, F1: hand-reviewed real words Space replaced at 716e89e stay; the near word is offered. */
    @Test
    fun `reviewed real words space used to replace stay as typed`() {
        for ((word, near) in listOf("باهش" to "باشه", "مدراس" to "مدارس", "نالیده" to "نادیده")) {
            val strip = typeWord(word)
            assertTrue("«$near» offered for «$word»: $strip", near in strip)
            kb.space()
        }
        assertEquals("باهش مدراس نالیده ", kb.field.value)
    }

    /** D1b review 1, F1: corpus typos the review dropped from the real-word table are fixed again. */
    @Test
    fun `reviewed corpus typos are fixed again`() {
        write("پیچده", "یقیین", "مالیکت")
        assertEquals("پیچیده یقین مالکیت ", kb.field.value)
    }

    /** D1b review 1, F2: joined forms that are not words get their half-space on Space again («میگی» class). */
    @Test
    fun `joined verbs and compounds that are not words get the half-space`() {
        write("میگی", "میشی", "میری", "دانشآموزی", "روبهروی")
        assertEquals("می‌گی می‌شی می‌ری دانش‌آموزی روبه‌روی ", kb.field.value)
    }

    /** D1b review 1, F2: a joined word whose half-space form is not a word stays, and the bogus form is not offered. */
    @Test
    fun `a joined word with no half-space form stays and nothing bogus is offered`() {
        for ((word, bogus) in listOf("میلادی" to "می‌لادی", "میامی" to "می‌امی", "مینی" to "می‌نی")) {
            val strip = typeWord(word)
            assertFalse("«$bogus» offered: $strip", bogus in strip)
            kb.space()
        }
        assertEquals("میلادی میامی مینی ", kb.field.value)
    }

    /** D1b review 1, F2: the keyboard's bar-only list is the reviewed list of halfspace.py. */
    @Test
    fun `the bar-only list is the reviewed list`() {
        val script = java.io.File(System.getProperty("user.dir")!!, "../addons/languages/persian/pack/dictionary/tools/halfspace.py").readText()
        val listed = Regex("""BAR_ONLY = \{([^}]*)\}""").find(script)!!.groupValues[1]
        assertEquals(Regex("\"([^\"]+)\"").findAll(listed).map { it.groupValues[1] }.toSet(), MirzaHalfSpace.BAR_ONLY)
        val pairs = MirzaHalfSpace.parse(java.io.File(System.getProperty("user.dir")!!, "src/main/assets/persian_halfspace.tsv").readText())
        for (w in MirzaHalfSpace.BAR_ONLY) assertTrue("$w has a pair", w in pairs)
    }
}
