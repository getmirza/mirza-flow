package app.getmirza.keyboard.full

import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Owner, 26 Dec 2026: in T3 Code space accepts the grey suggestion but the caret stays after its first letter. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaAcceptedSuggestionTest {
    private val kb = KeyboardHarness()

    @Before fun setUp() {
        shadowOf(RuntimeEnvironment.getApplication())
            .grantPermissions("app.getmirza.keyboard.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
        kb.start()
        openIn("com.t3tools.t3code")
    }

    private fun openIn(app: String) {
        kb.open(kb.textField().apply { packageName = app })
        kb.idle()
    }
    @After fun tearDown() = kb.stop()

    private fun settle() = repeat(20) { kb.idle(100); Thread.sleep(10) }

    @Test
    fun `a suggestion put in by a space leaves the caret at its end`() {
        kb.space()
        kb.field.appReplace("tell me a joke", cursor = 1)
        settle()
        assertEquals(14, kb.field.cursor)
    }

    @Test
    fun `a space at the start of a text leaves the caret where it is`() {
        kb.field.appReplace("hello world", cursor = 0)
        kb.idle()
        kb.space()
        settle()
        assertEquals(1, kb.field.cursor)
    }

    @Test
    fun `in another app the caret is left where the app put it`() {
        openIn("com.example.notes")
        kb.space()
        kb.field.appReplace("tell me a joke", cursor = 1)
        settle()
        assertEquals(1, kb.field.cursor)
    }
}
