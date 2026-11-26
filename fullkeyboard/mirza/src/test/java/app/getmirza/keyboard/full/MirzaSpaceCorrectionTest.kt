package app.getmirza.keyboard.full

import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1 second review, D1-R2 (High): Space must not replace a correct Persian word with a near-key neighbour that has no
 * rival in the list (the review's «مسته» → «پسته», «رافق» → «بافق»). The text the field gets is checked after Space.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSpaceCorrectionTest {
    private val kb = KeyboardHarness()

    @After
    fun tearDown() = kb.stop()

    private fun startPersianField() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        kb.start()
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        kb.waitFor("dictionaries") { MirzaTypoFix.fixer != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null }
        kb.open(EditorInfo().apply { packageName = "com.example.notes"; inputType = android.text.InputType.TYPE_CLASS_TEXT })
    }

    @Test
    fun aCorrectWordIsNotReplacedByANeighbourOnSpace() {
        startPersianField()
        kb.type("مسته")
        kb.space()
        assertEquals("مسته ", kb.field.value)
    }

    @Test
    fun aNameIsNotReplacedByANeighbourOnSpace() {
        startPersianField()
        kb.type("رافق")
        kb.space()
        assertEquals("رافق ", kb.field.value)
    }
}
