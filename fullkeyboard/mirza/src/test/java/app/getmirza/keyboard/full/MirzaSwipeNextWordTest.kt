package app.getmirza.keyboard.full

import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.test.SharedPrefsHelper
import com.menny.android.anysoftkeyboard.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 14 Dec 2026 (item C, «sometimes no suggestions»): a swiped word followed by the space key left the bar
 * without next words, while the same word typed and followed by space showed them (seen on the emulator with 1.1.1
 * and 1.1.2-alpha4). The space confirmed the swipe (next words set), then the engine handled the space as a
 * separator with no word and set an empty strip over them.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaSwipeNextWordTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        SharedPrefsHelper.setPrefsValue(R.string.settings_key_gesture_typing, true)
        kb.start()
        runCatching { kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) } // the first open is voice
        kb.reopen()
        kb.swipeReady()
    }

    @After
    fun tearDown() = kb.stop()

    @Test
    fun `space after a swiped word shows the same next words as after the typed word`() {
        // The pair «سلام مسلم» learned from the keys, so «سلام» has a next word.
        repeat(4) { kb.type("سلام"); kb.space(); kb.type("مسلم"); kb.space() }
        kb.type("سلام")
        kb.space()
        val afterTyped = kb.service.strip()
        assertTrue("typed «سلام» + space offers «مسلم»: $afterTyped", "مسلم" in afterTyped)

        kb.swipe("سلام")
        assertEquals("the swipe wrote «سلام»", "سلام", kb.service.typedNow())
        kb.space()
        assertEquals("swiped «سلام» + space", afterTyped, kb.service.strip())
    }
}
