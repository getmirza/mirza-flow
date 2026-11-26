package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Spec م۹ «آمار من»: words written by voice and key presses saved (picked suggestions, swiped words), counted on the
 * phone only, never in private mode or a sensitive field, shown on the typing page with a reset. The real service on
 * a fake field, the real voice insert path and the real settings page.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaStatsTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        kb.start()
        MirzaStats.reset(context)
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
    }

    @After
    fun tearDown() {
        MirzaStats.reset(context)
        kb.stop()
    }

    /** A pick of «سلام» after «سل» (2 letters and the space), a swipe of «سلام» (4 letters in one), 4 dictated words. */
    private fun useTheKeyboard() {
        kb.type("سل")
        kb.pick("سلام")
        kb.swipeReady()
        kb.swipe("سلام")
        kb.service.voicePanel.insertDictation("امروز هوا خیلی خوب")
    }

    @Test
    fun `م۹ picked, swiped and dictated words are counted and kept when the keyboard closes`() {
        useTheKeyboard()
        kb.closeAndOpen()
        assertEquals(MirzaStats.Counts(voiceWords = 4, suggestionKeys = 3, swipeKeys = 3), MirzaStats.read(context))
        useTheKeyboard()
        kb.closeAndOpen()
        assertEquals("added to the saved counts", MirzaStats.Counts(8, 6, 6), MirzaStats.read(context))
    }

    @Test
    fun `م۹ nothing is counted in private mode`() {
        kb.service.privateMode(true)
        useTheKeyboard()
        kb.closeAndOpen()
        assertEquals(MirzaStats.Counts(0, 0, 0), MirzaStats.read(context))
    }

    @Test
    fun `م۹ nothing is counted in a password or e-mail field`() {
        for (type in listOf(
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
        )) {
            kb.open(EditorInfo().apply { packageName = "org.telegram.messenger"; inputType = type })
            kb.service.voicePanel.insertDictation("امروز هوا خیلی خوب")
            kb.type("سل")
            kb.pick("سلام")
        }
        kb.service.onFinishInputView(true)
        assertEquals(MirzaStats.Counts(0, 0, 0), MirzaStats.read(context))
    }

    @Test
    fun `م۹ the typing page shows my stats and the reset sets them to zero`() {
        useTheKeyboard()
        kb.closeAndOpen()
        val page = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[1].view!!
        val row = kb.views(page).single { it.contentDescription?.toString()?.startsWith(tr("آمار من", "My stats")) == true }
        val shown = row.contentDescription.toString()
        assertTrue("dictated words: $shown", shown.contains(MirzaStats.number(4)))
        assertTrue("keys saved: $shown", shown.contains(MirzaStats.number(6)))
        kb.views(page).single { it.contentDescription == tr("صفر کردن آمار", "Reset my stats") }.performClick()
        assertEquals(MirzaStats.Counts(0, 0, 0), MirzaStats.read(context))
        val after = kb.views(page).single { it.contentDescription?.toString()?.startsWith(tr("آمار من", "My stats")) == true }
        assertTrue("the row shows zero: ${after.contentDescription}", after.contentDescription.toString().contains(MirzaStats.number(0)))
    }
}
