package app.getmirza.keyboard.full

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.ime.AnySoftKeyboardSuggestions
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewWithExtraDraw
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 6 Dec 2026: a corrected word is only corrected in place; the engine's «pop text on correction» (the word
 * floating enlarged over the keys) is off for everyone, also for a phone that stored a value for it.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaNoPopTextTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    /** The engine's last pop (set whenever it queues one), read where the test cannot see the draw itself. */
    private fun lastPop(): Any? = generateSequence<Class<*>>(kb.service.javaClass) { it.superclass }
        .first { it.simpleName == "AnySoftKeyboardPopText" }
        .getDeclaredField("mLastTextPop").apply { isAccessible = true }.get(kb.service)

    private fun queuedDraws(): List<*> {
        val view = kb.service.inputView as? AnyKeyboardViewWithExtraDraw ?: return emptyList<Any>()
        return AnyKeyboardViewWithExtraDraw::class.java.getDeclaredField("mExtraDraws").apply { isAccessible = true }
            .get(view) as List<*>
    }

    private fun start() {
        kb.start()
        MirzaTypoFix.install(context)
        MirzaHalfSpace.install(context)
        kb.waitFor("dictionaries") {
            MirzaTypoFix.fixer != null && MirzaTypoFix.realWords != null && AnySoftKeyboardSuggestions.sMirzaSuggestionRewriter != null
        }
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.reopen()
    }

    @After
    fun tearDown() = kb.stop()

    private fun assertCorrectedWithoutPop() {
        kb.type("کناب")
        kb.space()
        assertTrue("«کناب» was corrected in place: ${kb.field.value}", kb.field.value.contains("کتاب "))
        assertNull("no pop text was made", lastPop())
        assertEquals("no pop text is queued to draw", 0, queuedDraws().size)
    }

    @Test
    fun `a corrected word floats no text over the keys`() {
        start()
        assertCorrectedWithoutPop()
    }

    @Test
    fun `a stored pop text value of an older install is ignored`() {
        SharedPrefsHelper.setPrefsValue(R.string.settings_key_pop_text_option, "any_key")
        start()
        assertCorrectedWithoutPop()
        kb.type("سلام")
        assertNull("no pop text on a key press either", lastPop())
    }
}
