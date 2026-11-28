package app.getmirza.keyboard.full

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 28 Nov, voice message, the top lines of the two screens, each test from his words, on the real service:
 * 1. "The keyboard key on the voice screen must be where the microphone is on the keys screen, top right: I tap the
 *    same spot to go back."
 * 2. "«⋯» goes to the left edge, on both screens, and means the same on both."
 * 3. "When I come into the voice keyboard, space and the rest must not show."
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaOwner28Test {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private val voiceDots get() = tr("ابزارهای بیشتر", "More tools")
    private val keysDots get() = tr("بیشتر", "More")
    private val closeDots get() = tr("بستن", "Close")
    private val keyboard get() = tr("صفحه‌کلید", "Keyboard")
    private val voiceMode get() = tr("حالت صوتی", "Voice mode")
    private val space get() = tr("فاصله", "Space")
    private val enter get() = tr("اینتر", "Enter")

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
    }

    @After
    fun tearDown() = kb.stop()

    private val root get() = kb.keysView.parent as FrameLayout

    private fun layout() {
        root.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(891, View.MeasureSpec.AT_MOST))
        root.layout(0, 0, 411, root.measuredHeight)
    }

    /** Where [view] is on the keyboard: its middle, x and y (the voice screen's top line is not drawn smaller). */
    private fun middle(view: View): Pair<Float, Float> {
        var x = view.width / 2f
        var y = view.height / 2f
        var v = view
        while (v !== root) {
            x += v.left - v.scrollX
            y += v.top - v.scrollY
            v = v.parent as View
        }
        return x to y
    }

    private fun button(on: View, name: String): View =
        kb.buttons(on).lastOrNull { kb.name(it) == name } ?: error("no «$name»: ${kb.buttons(on).map(kb::name)}")

    private fun names() = kb.buttons(kb.voiceView).map(kb::name)

    @Test
    fun `1 the voice screen's keyboard key is on the keys' microphone, top right`() {
        kb.start() // the first open is voice
        layout()
        val keyboardKey = middle(button(kb.voiceView, keyboard))
        kb.tap(kb.voiceView, keyboard)
        layout()
        val mic = middle(button(kb.topBar.view, voiceMode))
        assertTrue("the keyboard key is at the right: $keyboardKey", keyboardKey.first > 411 * 3 / 4)
        assertEquals("one spot across: keyboard key $keyboardKey, microphone $mic", mic.first, keyboardKey.first, 2f)
        assertEquals("one spot up and down: keyboard key $keyboardKey, microphone $mic", mic.second, keyboardKey.second, 8f)
        // And back: the same spot leads to voice.
        kb.tap(kb.topBar.view, voiceMode)
        assertTrue("on the voice screen again", kb.voiceView.visibility == View.VISIBLE)
    }

    @Test
    fun `2 the three dots are at the left edge of both screens, and on both they open and close more tools`() {
        kb.start()
        layout()
        val voice = middle(button(kb.voiceView, voiceDots))
        assertTrue("voice «⋯» at the left edge: $voice", voice.first < 411 / 8)
        kb.tap(kb.voiceView, voiceDots)
        assertTrue("it opens the tools: ${names()}", space in names())
        kb.tap(kb.voiceView, voiceDots)
        assertFalse("and closes them: ${names()}", space in names())

        kb.tap(kb.voiceView, keyboard)
        layout()
        val keys = middle(button(kb.topBar.view, keysDots))
        // While suggestions can show, the switch between them and the tools (owner, 26 Nov) keeps the very edge.
        val toggle = setOf(tr("ابزارها", "Tools"), tr("پیشنهادها", "Suggestions"), tr("نشانه‌ها", "Symbols"))
        val others = kb.buttons(kb.topBar.view).filter { kb.name(it) != keysDots && kb.name(it) !in toggle }.map { middle(it).first }
        assertTrue("keys «⋯» is the leftmost tool: $keys, others $others", others.all { it > keys.first })
        assertTrue("at the left edge, after the switch at most: $keys", keys.first < 411 / 5)
        kb.tap(kb.topBar.view, keysDots)
        layout()
        val close = middle(button(kb.topBar.view, closeDots))
        assertTrue("its row is open: ${kb.buttons(kb.topBar.view).map(kb::name)}", kb.buttons(kb.topBar.view).any { kb.name(it) == tr("خصوصی", "Private") })
        assertEquals("the same spot closes it", keys.first, close.first, 2f)
        kb.tap(kb.topBar.view, closeDots)
        assertTrue("closed: the buttons again", kb.buttons(kb.topBar.view).any { kb.name(it) == keysDots })
    }

    /** Review TOPROW 1, F1: the voice screen's clipboard list is texts only; a kept screenshot is not pasted as words. */
    @Test
    fun `the voice clipboard list never shows a kept screenshot's name`() {
        kb.start()
        val store = MirzaClipStore.get(context)
        store.addImage("content://media/external/images/media/7", "عکس صفحه", System.currentTimeMillis())
        // The store writes on its own thread.
        val until = System.currentTimeMillis() + 5_000
        while (store.items.none { it.uri != null } && System.currentTimeMillis() < until) Thread.sleep(20)
        kb.settle()
        assertTrue("kept in the store", store.items.any { it.uri != null })
        val list = kb.service.voicePanel.keysClipboard?.invoke().orEmpty()
        assertFalse("no «عکس صفحه»: $list", "عکس صفحه" in list)
    }

    @Test
    fun `3 coming back to the voice screen, the tools, space and enter are closed`() {
        kb.start()
        kb.tap(kb.voiceView, voiceDots)
        assertTrue(space in names())
        // From the keys.
        kb.tap(kb.voiceView, keyboard)
        kb.tap(kb.topBar.view, voiceMode)
        assertFalse("no space after coming from the keys: ${names()}", space in names())
        assertFalse("no enter: ${names()}", enter in names())
        // The keyboard closes and opens again (another field, or the same one tapped again).
        kb.tap(kb.voiceView, voiceDots)
        assertTrue(space in names())
        kb.closeAndOpen()
        assertFalse("no space when the keyboard opens again: ${names()}", space in names())
    }
}
