package app.getmirza.keyboard.full

import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * D1 second review, D1-R1 (High): a token typed in a plain text field (a verification code, a recovery phrase) must
 * not reach the auto-dictionary storage on Space before it is promoted. The check reads the storage files on disk
 * after the real keyboard service committed the word with Space.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSecretLearningTest {
    private val kb = KeyboardHarness()
    private val token = "ژفقشذ" // letters of the Persian keys, not a word

    @After
    fun tearDown() = kb.stop()

    private fun field(inputType: Int, imeOptions: Int = 0) = EditorInfo().apply {
        packageName = "com.example.notes"
        this.inputType = inputType
        this.imeOptions = imeOptions
    }

    /** True when any auto-dictionary storage file on disk holds [text] (raw bytes, SQLite pages and write-ahead log). */
    private fun storedOnDisk(text: String): Boolean {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val needle = String(text.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        val roots = listOf(context.getDatabasePath("probe").parentFile!!, context.filesDir, context.noBackupFilesDir, context.cacheDir)
        return roots.any { root -> root.walkTopDown().filter { it.isFile }.any { String(it.readBytes(), Charsets.ISO_8859_1).contains(needle) } }
    }

    private fun typeAndSpace(info: EditorInfo, token: String = this.token) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        kb.start()
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        kb.waitFor("dictionaries") { MirzaTypoFix.fixer != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null }
        kb.open(info)
        kb.type(token)
        kb.space()
        kb.settle()
    }

    @Test
    fun aPlainTextCodeIsNotStoredOnSpace() {
        typeAndSpace(field(android.text.InputType.TYPE_CLASS_TEXT))
        assertTrue("the code reached the field", kb.field.value.startsWith(token))
        assertFalse("a plain text code was written to the learning storage on disk", storedOnDisk(token))
    }

    @Test
    fun aPasswordStoresNothingOnSpace() {
        typeAndSpace(field(android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD))
        assertFalse(storedOnDisk(token))
    }

    @Test
    fun aNumericCodeStoresNothingOnSpace() {
        val digits = "۴۸۲۹۱۵" // the Persian digits the number key types
        typeAndSpace(field(android.text.InputType.TYPE_CLASS_NUMBER), digits)
        assertTrue("the digits reached the field", kb.field.value.startsWith(digits))
        assertFalse(storedOnDisk(digits))
    }

    @Test
    fun aFieldThatAsksForNoLearningStoresNothingOnSpace() {
        typeAndSpace(field(android.text.InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        assertFalse(storedOnDisk(token))
    }
}
