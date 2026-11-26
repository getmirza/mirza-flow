package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Ignore
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * WP A4, spec پ۳: completion of half-space words before the word ends, with a half-space typed in the middle. The
 * cause and the fix are in keyboard/progress/A4.md (patch A4-halfspace-proposal.patch): the Persian keyboard does not
 * count the half-space as a letter of the word, and the typo fixer takes the typed half-space away. The fix touches
 * the suggestion engine, owned by the thread «کیبرد ۲» (WP Q), so these tests wait for it. With the patch they pass
 * (26 Nov 2026, the whole :mirza suite green).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi", shadows = [ShadowTestWordList::class])
class MirzaHalfSpaceCompletionTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val z = "‌"

    @Before
    fun setUp() {
        kb.start(emptyMap())
        AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter = null
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        kb.waitFor("dictionaries") { MirzaTypoFix.fixer != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null }
        kb.reopen()
    }

    @After
    fun tearDown() = kb.stop()

    @Ignore("BROKEN until the A4 half-space patch lands with WP Q: today the strip shows only «خو، خوبی» and space writes «می‌خوبی»")
    @Test
    fun `a half-space typed in the middle keeps the whole word and space never changes it`() {
        kb.type("می${z}خو")
        assertTrue("strip: ${kb.service.strip()}", "می${z}خوام" in kb.service.strip())
        kb.space()
        assertEquals("می${z}خو ", kb.field.value)
    }

    @Ignore("BROKEN until the A4 half-space patch lands with WP Q: today the strip shows only «ه» and the half-space word is not offered")
    @Test
    fun `letters after a typed half-space bring the half-space word`() {
        kb.type("کتاب${z}ه")
        assertTrue("strip: ${kb.service.strip()}", kb.service.strip().any { it.startsWith("کتاب${z}ها") })
        kb.space()
        assertEquals("کتاب${z}ه ", kb.field.value)
    }

    @Ignore("BROKEN until the A4 half-space patch lands with WP Q: «کتابه» is a listed word, so no completion is offered")
    @Test
    fun `a listed word that begins a half-space word offers it and space keeps the typed word`() {
        kb.type("کتابه")
        assertTrue("strip: ${kb.service.strip()}", kb.service.strip().any { it.startsWith("کتاب${z}ها") })
        kb.space()
        assertEquals("کتابه ", kb.field.value)
    }
}
