package app.getmirza.keyboard.full

import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.dictionaries.SuggestionsProvider
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard

/**
 * Owner, 26 Nov 2026 (phone): items 5, 6 and 9. The bar keeps the button that opened a page or row in place, a second
 * tap on it closes the page, the back key hides the keyboard with a page open, and a toggle in the bar's start edge
 * switches between the three suggestions and the tool buttons. Real service, fake field, real views laid out.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaPanelsAndBarTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        // The first open is voice: one tap to the keys, as the person does it.
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
    }

    @After
    fun tearDown() {
        kb.stop()
        SuggestionsProvider.sMirzaPrebuiltNextWords = null
    }

    private val clip get() = tr("کلیپ‌بورد", "Clipboard")
    private val emoji get() = tr("ایموجی", "Emoji")
    private val more get() = tr("بیشتر", "More")
    private val mic get() = tr("حالت صوتی", "Voice mode")
    private val toolsToggle get() = tr("ابزارها", "Tools")
    private val suggestionsToggle get() = tr("پیشنهادها", "Suggestions")

    private fun names(bar: View) = kb.buttons(bar).map(kb::name).toSet()

    /** The keys' container gets a size, as on a phone: the clipboard and emoji pages are as tall as the keys. */
    private fun sizeKeysFrame(heightDp: Int = 300) {
        val w = context.resources.displayMetrics.widthPixels
        val h = (heightDp * context.resources.displayMetrics.density).toInt()
        kb.askContainer.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        kb.askContainer.layout(0, 0, w, h)
    }

    // ---- ک۱: the button that opened a page stays in place and closes it ----

    /**
     * Owner, 26 Nov: "from the same place we entered it, we must be able to go back to the normal state". The clipboard
     * button stays in the bar while its page is open, the page sits below the bar, and a second tap closes it.
     */
    @Test
    fun `ک۱ the clipboard button stays in the bar while its page is open and closes the page on a second tap`() {
        sizeKeysFrame()
        val bar = kb.topBar.view
        kb.tap(bar, clip)
        assertTrue("page open", kb.clipPanel.isShowing)
        assertTrue("the button that opened it is still in the bar", clip in names(bar))
        val density = context.resources.displayMetrics.density
        assertEquals("the page sits under the 46 dp bar: the keys' frame minus the strip", ((300 - 46) * density).toInt(), kb.clipPanel.view.layoutParams.height)
        kb.tap(bar, clip)
        assertFalse("a second tap closes the page", kb.clipPanel.isShowing)
        assertEquals("the keys are back", View.VISIBLE, kb.keysView.visibility)
        assertTrue("the buttons are back", clip in names(bar) && emoji in names(bar))
    }

    /**
     * Owner, 27 Nov («مقایسه کنید», our page beside Samsung's): through the real keyboard, a page full of tiles keeps
     * the keys' height, and the keyboard icon in the page's header goes back to the keys.
     */
    @Test
    fun `ن۵ the clipboard page full of tiles keeps the keys' height, and its keyboard icon goes back to the keys`() {
        MirzaClipStore.setHistoryOn(context, true)
        val store = MirzaClipStore.get(context)
        val now = System.currentTimeMillis()
        for (i in 1..12) store.add("متن شمارهٔ $i ".repeat(i), now + i, false)
        kb.waitFor("saved") { store.items.size == 12 }
        sizeKeysFrame()
        kb.tap(kb.topBar.view, clip)
        val page = kb.clipPanel.view
        val expected = ((300 - 46) * context.resources.displayMetrics.density).toInt()
        assertEquals("the keys' frame minus the strip, whatever is on the page", expected, page.layoutParams.height)
        // The page is not in the harness's keys frame: it is laid out here at the height the keyboard gave it.
        val w = context.resources.displayMetrics.widthPixels
        page.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(page.layoutParams.height, View.MeasureSpec.EXACTLY))
        page.layout(0, 0, w, page.layoutParams.height)
        assertEquals("all twelve are on the page", 12, kb.views(page).count { it.tag is Long })
        assertTrue("and they scroll", kb.views(page).filterIsInstance<android.widget.ScrollView>().single().canScrollVertically(1))
        kb.tap(page, tr("صفحه‌کلید", "Keyboard"))
        assertFalse("the page is closed", kb.clipPanel.isShowing)
        assertEquals("the keys are back", View.VISIBLE, kb.keysView.visibility)
    }

    /** Owner, 26 Nov: the same rule for the emoji page. */
    @Test
    fun `ک۱ the emoji button stays in the bar while its page is open and closes the page on a second tap`() {
        sizeKeysFrame()
        val bar = kb.topBar.view
        kb.tap(bar, emoji)
        assertTrue("page open", kb.emojiPanel.isShowing)
        assertTrue("the button that opened it is still in the bar", emoji in names(bar))
        kb.tap(bar, emoji)
        assertFalse("a second tap closes the page", kb.emojiPanel.isShowing)
        assertTrue("the buttons are back", emoji in names(bar) && clip in names(bar))
    }

    // ---- ظ۲: the back key hides the keyboard, also with a page or row open ----

    /** Owner, 26 Nov: "when we press back, the keyboard must close", also with a Mirza panel open. */
    @Test
    fun `ظ۲ back hides the keyboard while the clipboard page is open, and the page is closed`() {
        sizeKeysFrame()
        kb.tap(kb.topBar.view, clip)
        assertTrue("page open", kb.clipPanel.isShowing)
        kb.back()
        assertTrue("the keyboard asked to hide: ${kb.service.hideCallers}", kb.service.hideRequests >= 1)
        assertFalse("the page is closed, so the next open shows the keys", kb.clipPanel.isShowing)
    }

    @Test
    fun `ظ۲ back hides the keyboard while the emoji page is open, and the page is closed`() {
        sizeKeysFrame()
        kb.tap(kb.topBar.view, emoji)
        assertTrue("page open", kb.emojiPanel.isShowing)
        kb.back()
        assertTrue("the keyboard asked to hide: ${kb.service.hideCallers}", kb.service.hideRequests >= 1)
        assertFalse("the page is closed", kb.emojiPanel.isShowing)
    }

    /** Owner, 26 Nov: the same for the «بیشتر» row and the «میرزا» row; the row goes back to the tool buttons. */
    @Test
    fun `ظ۲ back hides the keyboard while «بیشتر» or «میرزا» is open, and the bar shows the tool buttons again`() {
        val bar = kb.topBar.view
        kb.tap(bar, more)
        kb.back()
        assertTrue("the keyboard asked to hide: ${kb.service.hideCallers}", kb.service.hideRequests >= 1)
        assertTrue("the tool buttons are back", emoji in names(bar) && more in names(bar))
        kb.tap(bar, tr("هوش مصنوعی میرزا", "Mirza AI"))
        kb.back()
        assertTrue("the keyboard asked to hide again: ${kb.service.hideCallers}", kb.service.hideRequests >= 2)
        assertTrue("the tool buttons are back", emoji in names(bar) && more in names(bar))
    }

    @Test
    fun `ظ۲ back with nothing open asks the system to hide the keyboard`() {
        kb.back()
        assertTrue("the keyboard asked to hide: ${kb.service.hideCallers}", kb.service.hideRequests >= 1)
    }

    // ---- پ۲: the toggle at the start edge of the bar shows the tools over the suggestions ----

    private fun suggestingSentence() {
        val table = MirzaNextWords.parse(File("src/main/assets/persian_nextwords.tsv").readText())
        SuggestionsProvider.sMirzaPrebuiltNextWords = MirzaNextWords.Table(table)
        kb.type("سلام")
        kb.space()
        assertEquals("three suggestions: ${kb.service.strip()}", 3, kb.service.strip().size)
    }

    /**
     * Owner, 26 Nov: "tools are unreachable while typing". A toggle at the start edge shows the tool buttons in place of
     * the three suggestions; a second tap shows the suggestions again. The mic stays reachable.
     */
    @Test
    fun `پ۲ the bar toggle shows the tools over the three suggestions, and a second tap shows the suggestions again`() {
        val bar = kb.topBar.view
        suggestingSentence()
        assertEquals("suggestions: only the toggle and the mic", setOf(toolsToggle, mic), names(bar))
        kb.tap(bar, toolsToggle)
        assertEquals("tools: the five buttons and the toggle back to suggestions", setOf(clip, emoji, more, tr("هوش مصنوعی میرزا", "Mirza AI"), mic, suggestionsToggle), names(bar))
        assertEquals("the suggestions are still there", 3, kb.service.strip().size)
        kb.tap(bar, suggestionsToggle)
        assertEquals("back to the suggestions", setOf(toolsToggle, mic), names(bar))
    }

    /** Owner, 26 Nov: "or typing the next letter" returns the suggestions. */
    @Test
    fun `پ۲ typing a letter while the tools are shown brings the suggestions back`() {
        val bar = kb.topBar.view
        suggestingSentence()
        kb.tap(bar, toolsToggle)
        assertTrue("tools shown", emoji in names(bar))
        kb.press('س'.code)
        kb.idle()
        assertTrue("the suggestions are back after a letter", toolsToggle in names(bar) && emoji !in names(bar))
    }

    /** The toggle is only there when suggestions can show; the empty field keeps the five buttons as before. */
    @Test
    fun `پ۲ an empty field has no toggle and all five buttons`() {
        assertEquals(setOf(clip, emoji, more, tr("هوش مصنوعی میرزا", "Mirza AI"), mic), names(kb.topBar.view))
    }

    /**
     * Review of PR #74 (blocker): the framework sends BACK to the keyboard while a field is bound, even with the keyboard
     * dismissed. Then the keyboard must not take it: the app gets its own back.
     */
    @Test
    fun `ظ۲ with the keyboard hidden, back is not consumed and no hide is asked`() {
        assertTrue("shown at the start", kb.service.isInputViewShown)
        kb.service.hideWindow() // the keyboard hides itself, as its close key does
        assertFalse("hidden now", kb.service.isInputViewShown)
        assertFalse("the app gets back", kb.back())
        assertEquals("no hide asked again", 0, kb.service.hideRequests)
    }

    /** Review of PR #74 (should-fix): a hide is asked of the system (requestHideSelf), not forced on the window. */
    @Test
    fun `ظ۲ back asks the system to hide the keyboard, once, with a page open`() {
        sizeKeysFrame()
        kb.tap(kb.topBar.view, clip)
        assertTrue(kb.back())
        assertEquals("one request, from the back key", 1, kb.service.hideRequests)
    }

    /**
     * Review of PR #74 (nit 4): suggestions that arrive while a page is open (here a typed word, as after a paste from the
     * page) keep the bar on the tools, so the open page's button stays visible and the page stays open.
     */
    @Test
    fun `ک۱ suggestions that arrive while a page is open leave the bar on the tools and the page open`() {
        sizeKeysFrame()
        val bar = kb.topBar.view
        kb.tap(bar, clip)
        assertTrue("page open", kb.clipPanel.isShowing)
        val table = MirzaNextWords.parse(File("src/main/assets/persian_nextwords.tsv").readText())
        SuggestionsProvider.sMirzaPrebuiltNextWords = MirzaNextWords.Table(table)
        kb.type("سلام")
        kb.space()
        assertTrue("page still open", kb.clipPanel.isShowing)
        assertTrue("the open page's button stays in the bar", clip in names(bar))
        assertFalse("no suggestion strip over the page's bar", toolsToggle in names(bar))
    }

    /**
     * Review of PR #74 (nit 3): with the toggle on the tools, the tool buttons win over the clipboard chip row, so a copy
     * made meanwhile does not hide the buttons the person asked for.
     */
    @Test
    fun `پ۲ the tools the person asked for win over the clipboard chip`() {
        val bar = kb.topBar.view
        suggestingSentence()
        kb.tap(bar, toolsToggle)
        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("", "متن تازه برای چسباندن"))
        kb.idle()
        assertTrue("the tools stay", clip in names(bar) && emoji in names(bar))
        assertTrue("no chip row", names(bar).none { it.startsWith(tr("چسباندن", "Paste")) })
    }
}
