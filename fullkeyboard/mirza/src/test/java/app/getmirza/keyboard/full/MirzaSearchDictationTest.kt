package app.getmirza.keyboard.full

import android.view.inputmethod.EditorInfo
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 11 Dec 2026: a name dictated into a contact search got a full stop and nothing was found. A search, filter
 * or person-name field takes the dictated text without its last full stop; every other field keeps it.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSearchDictationTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
    }

    @After
    fun tearDown() = kb.stop()

    private fun dictated(text: String, type: Int, options: Int = 0): String {
        kb.open(EditorInfo().apply { packageName = "com.example.contacts"; inputType = type; imeOptions = options })
        kb.field.appReplace(""); kb.idle()
        kb.service.voicePanel.insertDictation(text)
        kb.idle()
        return kb.field.value
    }

    private val text = EditorInfo.TYPE_CLASS_TEXT
    private val name = text or EditorInfo.TYPE_TEXT_VARIATION_PERSON_NAME
    private val filter = text or EditorInfo.TYPE_TEXT_VARIATION_FILTER

    @Test
    fun `a search, filter or name field takes a name without the full stop`() {
        assertEquals("محمدعلی کیانی", dictated("محمدعلی کیانی. ", text, EditorInfo.IME_ACTION_SEARCH))
        assertEquals("محمدعلی کیانی", dictated("محمدعلی کیانی.", name))
        assertEquals("محمدعلی کیانی", dictated("محمدعلی کیانی.", filter))
    }

    @Test
    fun `other fields, a question mark and an ellipsis are left as they are`() {
        assertEquals("سلام، خوبی.", dictated("سلام، خوبی.", text))
        assertEquals("کجایی؟", dictated("کجایی؟", text, EditorInfo.IME_ACTION_SEARCH))
        assertEquals("خب...", dictated("خب...", text, EditorInfo.IME_ACTION_SEARCH))
    }
}
