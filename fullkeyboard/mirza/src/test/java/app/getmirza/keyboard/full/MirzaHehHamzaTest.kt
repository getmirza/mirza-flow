package app.getmirza.keyboard.full

import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * PERSIAN_WEAKNESSES ۹ (plan WP A7): after «جۀ» the bar offered a lone «ۀ». «ۀ» (heh with yeh above, the long press of
 * «ه») is a letter inside the word, as in «نتیجۀ», «درجۀ»: the bar offers whole words, never the lone letter.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaHehHamzaTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() = kb.start()

    @After
    fun tearDown() = kb.stop()

    private fun typeWithHeh(before: String) {
        kb.type(before)
        kb.longPress('ه'.code, 'ۀ')
        kb.idle(500)
    }

    @Test
    fun `after «جۀ» the bar offers no lone «ۀ» and the word is one word`() {
        typeWithHeh("ج")
        assertEquals("جۀ", kb.field.value)
        assertEquals("the word being typed", "جۀ", kb.service.typedNow())
        assertTrue("no lone «ۀ» in the bar: ${kb.service.strip()}", "ۀ" !in kb.service.strip())
    }

    @Test
    fun `«نتیجۀ» typed with the long press stays one word and space keeps it`() {
        typeWithHeh("نتیج")
        assertEquals("نتیجۀ", kb.service.typedNow())
        assertTrue("no lone «ۀ» in the bar: ${kb.service.strip()}", "ۀ" !in kb.service.strip())
        kb.space()
        assertEquals("نتیجۀ ", kb.field.value)
    }
}
