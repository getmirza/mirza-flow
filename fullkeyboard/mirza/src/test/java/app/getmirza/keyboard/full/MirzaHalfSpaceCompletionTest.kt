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
 * the suggestion engine, owned by the thread «کیبورد ۲» (WP Q), so these tests wait for it. With the patch applied the
 * five tests marked "the A4 half-space patch" pass (run on 26 Nov 2026); the other four need more of WP Q.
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

    @Ignore("BROKEN until WP Q (review A4-5): the spec's completion is «کتاب‌ها»; the patch offers the most common word, «کتاب‌های»")
    @Test
    fun `letters after a typed half-space offer the spec's word kitab-ha itself`() {
        kb.type("کتاب${z}ه")
        assertTrue("strip: ${kb.service.strip()}", "کتاب${z}ها" in kb.service.strip())
    }

    @Ignore("BROKEN until the A4 half-space patch lands with WP Q (review A4-5): a typo fix takes away or moves a typed half-space")
    @Test
    fun `space never takes away or moves a half-space the person typed`() {
        kb.type("کت${z}اب${z}ها")
        kb.space()
        assertEquals("کت${z}اب${z}ها ", kb.field.value)
        kb.type("کت${z}ابها")
        kb.space()
        assertEquals("کت${z}اب${z}ها کت${z}ابها ", kb.field.value)
    }

    @Ignore("BROKEN until the A4 half-space patch lands with WP Q (review 2 A4-5): two typed half-spaces in a row become one")
    @Test
    fun `space never merges two half-spaces the person typed in a row`() {
        kb.type("کتاب$z${z}ها")
        kb.space()
        assertEquals("کتاب$z${z}ها ", kb.field.value)
    }

    @Ignore("BROKEN until WP Q (review A4-6, not in the patch): the restart scan stops at the half-space and composes only «خوام»")
    @Test
    fun `the cursor back in a committed half-space word composes the whole word`() {
        kb.type("می${z}خوام")
        kb.space()
        kb.field.setSelection(7, 7) // the end of «می‌خوام», before the space
        kb.idle()
        assertEquals("strip: ${kb.service.strip()}", "می${z}خوام", kb.service.strip().firstOrNull())
    }

    @Ignore("BROKEN until WP Q (review A4-6, not in the patch): a swipe after a typed half-space starts with a regular space")
    @Test
    fun `a swipe right after a typed half-space joins the word`() {
        kb.swipeReady()
        kb.type("می$z")
        kb.swipe("خوبی")
        assertTrue("field: «${kb.field.value}»", kb.field.value.startsWith("می${z}خوبی"))
    }

    @Ignore("BROKEN until WP Q (review A4-6, not in the patch): the half-space key after a swiped word must take the space after it")
    @Test
    fun `the half-space key right after a swiped word joins to it`() {
        kb.swipeReady()
        kb.swipe("سلام")
        kb.type(z)
        assertEquals("سلام$z", kb.field.value)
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
