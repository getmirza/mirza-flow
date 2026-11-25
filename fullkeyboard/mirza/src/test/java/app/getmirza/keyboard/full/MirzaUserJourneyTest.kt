package app.getmirza.keyboard.full

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Feature guard G1, step 3: one person's session on ONE keyboard service, so that features that break each other show
 * up (owner, 25 Nov 2026: "so that later tasks do not break earlier features"). The real half-space table and typo
 * fixer are on, as in the app. The field's text is checked after every step.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaUserJourneyTest {
    private val kb = KeyboardHarness()

    @After
    fun tearDown() = kb.stop()

    @Test
    fun `one session types, swipes, corrects, restores, picks, pastes, switches mode, language and symbols`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        kb.start()
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        kb.waitFor("dictionaries") { MirzaTypoFix.fixer != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null }
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.reopen()
        kb.swipeReady()
        val field = kb.field

        // 1. A Persian sentence letter by letter; the half-space is put in on space.
        kb.type("من")
        kb.space()
        kb.type("میروم")
        kb.space()
        assertEquals("1 half-space", "من می‌روم ", field.value)

        // 2. A swiped word.
        kb.swipe("سلام")
        assertEquals("2 swipe", "من می‌روم سلام", field.value)

        // 3. A typo corrected by space (the next letter first ends the swiped word).
        kb.space()
        kb.type("تهارن")
        kb.space()
        assertEquals("3 typo fixed", "من می‌روم سلام تهران ", field.value)

        // 4. One backspace gives the typed word back, and the next space keeps it.
        kb.backspace()
        assertEquals("4 restored", "من می‌روم سلام تهارن", field.value)
        kb.space()
        assertEquals("4 kept", "من می‌روم سلام تهارن ", field.value)

        // 5. A picked suggestion, deleted with one backspace.
        kb.type("خو")
        kb.pick("خوبی")
        assertEquals("5 picked", "من می‌روم سلام تهارن خوبی ", field.value)
        kb.backspace()
        assertEquals("5 deleted whole", "من می‌روم سلام تهارن ", field.value)

        // 6. Copied text pasted from the chip in the top bar; one backspace removes one character.
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "متن کپی"))
        kb.idle()
        val chip = kb.buttons(kb.topBar.view).first { kb.name(it).startsWith("چسباندن") }
        chip.performClick()
        kb.idle()
        assertEquals("6 pasted", "من می‌روم سلام تهارن متن کپی", field.value)
        kb.backspace()
        assertEquals("6 one character", "من می‌روم سلام تهارن متن کپ", field.value)

        // 7. To voice and back to the keys: the text stays as it is.
        kb.tap(kb.topBar.view, tr("حالت صوتی", "Voice mode"))
        assertEquals("7 voice", View.VISIBLE, kb.voiceView.visibility)
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        assertEquals("7 keys", View.VISIBLE, kb.keysView.visibility)
        assertEquals("7 text kept", "من می‌روم سلام تهارن متن کپ", field.value)

        // 8. Another language: English types English letters.
        kb.space()
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue(kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("en"))
        kb.type("ok")
        assertEquals("8 english", "من می‌روم سلام تهارن متن کپ ok", field.value)

        // 9. Back to Persian, the symbols page and back to the letters.
        kb.press(KeyCodes.MODE_ALPHABET)
        kb.press(KeyCodes.MODE_ALPHABET)
        assertTrue(kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("fa"))
        kb.press(KeyCodes.MODE_SYMBOLS)
        kb.press('؟'.code)
        kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
        kb.type("م")
        assertEquals("9 symbol and letter", "من می‌روم سلام تهارن متن کپ ok؟م", field.value)

        // 10. Another half-space word; the cursor on it offers the typed word, and a tap restores only that word.
        // (The voice mode of step 7 dropped the words changed before it: voice text may go in anywhere.)
        kb.space()
        kb.type("میروم")
        kb.space()
        kb.type("خانه")
        assertEquals("10 half-space", "من می‌روم سلام تهارن متن کپ ok؟م می‌روم خانه", field.value)
        kb.putOnScreen() // the engine restarts suggestions at the cursor only while its keys are shown
        val inWord = field.value.lastIndexOf("می‌روم") + 2
        field.setSelection(inWord, inWord)
        kb.idle(500)
        assertEquals("10 offered second", "میروم", kb.service.strip().getOrNull(1))
        kb.pick("میروم")
        assertEquals("10 restored", "من می‌روم سلام تهارن متن کپ ok؟م میروم خانه", field.value)
    }
}
