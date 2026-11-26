package app.getmirza.keyboard.full

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Owner, 26 Nov 2026 (phone): "the clipboard must be card by card, and you must be able to pin inside it". Pinned clips
 * come first; a long press on a card pins or unpins it. The page is a real view tree on a real store on disk.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MirzaClipboardCardsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val system = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private lateinit var dir: File
    private val started = mutableListOf<MirzaClipboard>()

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("clipcards").toFile()
        MirzaClipStore.setHistoryOn(context, true)
        MirzaClipStore.setLastSeen(context, "")
    }

    @After
    fun stopAll() = started.forEach { it.stop() }

    private fun store() = MirzaClipStore(File(dir, "history.txt"), { it.run() }, { it.run() })

    private fun clipboard(store: MirzaClipStore = store()) =
        MirzaClipboard(context, isPrivate = { false }, store = store).also { it.start(); started += it }

    private fun page(clipboard: MirzaClipboard) =
        MirzaClipboardPanel(context, TopBarPalette.LIGHT, clipboard, onPaste = {}, onKeys = {}).apply {
            view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        }

    private fun copy(text: String) {
        system.setPrimaryClip(ClipData.newPlainText("", text))
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun card(v: View, item: ClipItem) = views(v).single { it.tag == item.id }

    private val textField = EditorInfo().apply { inputType = android.text.InputType.TYPE_CLASS_TEXT }

    /**
     * Owner, 26 Nov: pinned clips come first and stay there. «a1» is pinned; a newer copy «d4» goes below it, above
     * the unpinned ones; the page lists the pinned card first.
     */
    @Test
    fun `ک۱ a pinned card is listed first, above newer copies, and stays first after a new copy`() {
        val clipboard = clipboard()
        for (t in listOf("a1", "b2", "c3")) { copy(t); clipboard.onStartInput(textField) }
        system.clearPrimaryClip()
        val page = page(clipboard)
        page.show(800, 0)
        assertEquals(listOf("c3", "b2", "a1"), page.shownItems.map { it.text })
        card(page.view, page.shownItems.first { it.text == "a1" }).performLongClick()
        assertEquals(listOf("a1", "c3", "b2"), page.shownItems.map { it.text })
        copy("d4"); clipboard.onStartInput(textField)
        assertEquals("the pinned card stays first, the newest copy is next", listOf("a1", "d4", "c3", "b2"), page.shownItems.map { it.text })
    }

    /** Owner, 26 Nov: "with pin/unpin on each card (long press or an icon)". A long press on the card toggles its pin. */
    @Test
    fun `ک۱ a long press on a card pins it, and a second long press unpins it`() {
        val clipboard = clipboard()
        copy("x9"); clipboard.onStartInput(textField)
        system.clearPrimaryClip()
        val page = page(clipboard)
        page.show(800, 0)
        val item = page.shownItems.single()
        card(page.view, item).performLongClick()
        assertTrue("pinned after a long press", clipboard.store.items.single().pinned)
        card(page.view, page.shownItems.single()).performLongClick()
        assertFalse("unpinned after a second long press", clipboard.store.items.single().pinned)
    }

    /** The page laid out as on a phone this wide, at the keyboard's height. */
    private fun laidOut(clipboard: MirzaClipboard): MirzaClipboardPanel {
        val page = page(clipboard)
        page.show(800, 0)
        val width = context.resources.displayMetrics.widthPixels
        page.view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY))
        page.view.layout(0, 0, width, 800)
        return page
    }

    /** Where [v] is in the page (left, top); the page is not in a window here, so Android's own answer would be 0, 0. */
    private fun onScreen(v: View): IntArray {
        val at = intArrayOf(0, 0)
        var c: View? = v
        while (c != null) {
            at[0] += c.left - c.scrollX; at[1] += c.top - c.scrollY
            c = c.parent as? View
        }
        return at
    }

    /**
     * Owner, 26 Nov evening: «کلیپ بورد کارتی باشه به جای اینکه سطری باشه» (a grid of cards, as on Samsung's keyboard,
     * not one card per line). On a phone the cards stand two by two, the first at the right; the order is unchanged
     * (pinned first, then newest first), read line by line from the right.
     */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun `ن۵ on a phone the clipboard cards stand in two columns, pinned first then newest, read from the right`() {
        val clipboard = clipboard()
        for (t in listOf("a1", "b2", "c3", "d4", "e5")) { copy(t); clipboard.onStartInput(textField) }
        system.clearPrimaryClip()
        clipboard.store.pin(clipboard.store.items.first { it.text == "b2" }.id, true)
        val page = laidOut(clipboard)
        assertEquals("pinned first, then newest first", listOf("b2", "e5", "d4", "c3", "a1"), page.shownItems.map { it.text })

        val width = page.view.width
        val cards = page.shownItems.map { card(page.view, it) }
        val lines = cards.groupBy { onScreen(it)[1] }.toSortedMap().values.toList()
        assertEquals("two cards on a line, the fifth alone", listOf(2, 2, 1), lines.map { it.size })
        // Line by line from the right: the page's order is the reading order.
        assertEquals(cards, lines.flatMap { line -> line.sortedByDescending { onScreen(it)[0] } })
        for (c in cards) {
            assertTrue("a card is about half the page: ${c.width} of $width", c.width in (width * 2 / 5)..(width / 2))
        }
        assertTrue("the first card is in the right half", onScreen(cards[0])[0] >= width / 2)
        assertTrue("the second card is in the left half", onScreen(cards[1])[0] + cards[1].width <= width / 2)
        assertEquals("cards on one line are the same height", cards[0].height, cards[1].height)
        assertEquals("the pinned card keeps its mark", 1f, views(cards[0]).single { it.tag == "pin" }.alpha)
    }

    /** A long text is cut to a few lines, so one long copy never fills the page. */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun `ن۵ a long text is cut to three lines in its card`() {
        val clipboard = clipboard()
        copy("متن بلند ".repeat(80)); clipboard.onStartInput(textField)
        system.clearPrimaryClip()
        val page = laidOut(clipboard)
        val text = views(card(page.view, page.shownItems.single())).filterIsInstance<android.widget.TextView>().first { it.text.length > 100 }
        assertEquals(3, text.maxLines)
        assertEquals(android.text.TextUtils.TruncateAt.END, text.ellipsize)
    }

    /** A wide screen (a phone on its side, a tablet) fits more cards on a line; a phone held upright always two. */
    @Test
    fun `ن۵ two columns at every phone width, more on a wide screen`() {
        for (w in listOf(320, 360, 393, 412, 480)) assertEquals("$w dp", 2, MirzaClipboardPanel.columnsFor(w))
        assertEquals(3, MirzaClipboardPanel.columnsFor(640))
        assertEquals(4, MirzaClipboardPanel.columnsFor(900))
        assertEquals(4, MirzaClipboardPanel.columnsFor(1280))
    }
}
