package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import org.junit.After
import org.junit.Assert.assertEquals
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
}
