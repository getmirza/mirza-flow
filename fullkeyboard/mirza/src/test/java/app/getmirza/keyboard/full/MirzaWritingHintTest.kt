package app.getmirza.keyboard.full

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.robolectric.annotation.Config

/** «یادآوری غلط‌های نگارشی» (owner, 30 Dec 2026): offered for one tap, never written by itself. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaWritingHintTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val words = setOf("می\u200cشود", "نمی\u200cدانم", "کتاب\u200cها", "کتاب")
    private lateinit var real: (String) -> Boolean

    @Before
    fun setUp() {
        real = MirzaWritingHint.listed
        MirzaWritingHint.listed = { it in words }
        kb.start()
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaWritingHint.listed = real
    }

    private fun fixed(text: String) = MirzaWritingHint.find(text)?.let { text.removeSuffix(it.old) + it.new }

    @Test
    fun `the mistakes found`() {
        assertEquals("من می\u200cشود ", fixed("من می شود "))
        assertEquals("نمی\u200cدانم ", fixed("نمی دانم "))
        assertEquals("آن کتاب\u200cها.", fixed("آن کتاب ها."))
        assertEquals("سلام،", fixed("سلام ،"))
        assertEquals("خوبی؟ ", fixed("خوبی ؟ "))
        assertEquals("سلام، خوبی ", fixed("سلام،خوبی "))
    }

    @Test
    fun `correct text is left alone`() {
        for (text in listOf("می ناب ", "رسمی شود ", "سلام، خوبی ", "می\u200cشود ", "see you ,", "۱۲،۵ ", "سلام. خوبی ", "ها ", "a.ir ", "لباس تر "))
            assertNull(text, MirzaWritingHint.find(text))
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun row() = views(kb.topBar.view).firstOrNull { it.tag == MirzaWritingHint.ROW_TAG && it.visibility == View.VISIBLE }
    private fun tap(label: String) {
        views(row()!!).filterIsInstance<TextView>().single { it.text == label }.performClick()
        kb.settle()
    }
    private fun writeMistake() {
        kb.type("می")
        kb.space()
        kb.type("شود")
        kb.space()
    }

    @Test
    fun `offered after the space, written only by a tap`() {
        writeMistake()
        assertEquals("می شود ", kb.field.value)
        assertNotNull(row())
        tap(MirzaWritingHint.APPLY)
        assertEquals("می\u200cشود ", kb.field.value)
        assertNull(row())
    }

    @Test
    fun `typing on passes it over, and three times in a row ends the reminders of that kind`() {
        repeat(3) {
            writeMistake()
            assertNotNull("time ${it + 1}", row())
            kb.type("و")
            assertNull(row())
            kb.space()
        }
        writeMistake()
        assertNull(row())
        MirzaWritingHint.setOn(context, true)
        writeMistake()
        assertNotNull(row())
    }

    @Test
    fun `stop on the line ends it at once, and the switch turns all off`() {
        writeMistake()
        tap(MirzaWritingHint.CLOSE)
        assertNull(row())
        writeMistake()
        assertNull(row())
        MirzaWritingHint.setOn(context, false)
        kb.type("سلام")
        kb.space()
        kb.type("،")
        assertNull(row())
    }

    @Test
    fun `the real list - the plural is found, the spoken «ها» and a wine are left alone`() {
        val file = java.io.File(System.getProperty("user.dir")!!, "src/main/assets/persian_words.tsv")
        val fixer = PersianTypoFixer(PersianLexicon.parse(file.readText()))
        MirzaWritingHint.listed = { fixer.known(it) }
        assertEquals("کتاب\u200cها ", fixed("کتاب ها "))
        assertEquals("می\u200cشود ", fixed("می شود "))
        assertNull(MirzaWritingHint.find("دیر نکنی ها "))
        assertNull(MirzaWritingHint.find("می ناب "))
    }

    @Test
    fun `a word selected after the line came is not replaced`() {
        writeMistake()
        val apply = views(row()!!).filterIsInstance<TextView>().single { it.text == MirzaWritingHint.APPLY }
        kb.field.setSelection(0, 2)
        apply.performClick()
        kb.settle()
        assertEquals("می شود ", kb.field.value)
    }

    @Test
    fun `nothing in private mode`() {
        kb.service.privateMode(true)
        writeMistake()
        assertNull(row())
    }
}
