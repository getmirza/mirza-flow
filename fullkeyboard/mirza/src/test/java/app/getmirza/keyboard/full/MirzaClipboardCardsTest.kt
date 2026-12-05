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
 * come first. Owner, 27 Nov 2026 (two screenshots, ours beside Samsung's page: «مقایسه کنید»): three tiles on a line,
 * text up to five lines, and a long press selects a tile (pin and delete are then in the header) instead of pinning it
 * at once. The page is a real view tree on a real store on disk.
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
     * Owner, 5 Dec: pinned clips sit in a separate row at the end of the list. «a1» is pinned; a newer copy «d4»
     * goes at the top of the recent items, and «a1» stays at the end.
     */
    @Test
    fun `ک۱ a pinned card is listed in a separate section at the end and stays there after a new copy`() {
        val clipboard = clipboard()
        for (t in listOf("a1", "b2", "c3")) { copy(t); clipboard.onStartInput(textField) }
        system.clearPrimaryClip()
        val page = page(clipboard)
        page.show(800, 0)
        assertEquals(listOf("c3", "b2", "a1"), page.shownItems.map { it.text })
        pinToggle(page, page.shownItems.first { it.text == "a1" })
        assertEquals(listOf("c3", "b2", "a1"), page.shownItems.map { it.text })
        copy("d4"); clipboard.onStartInput(textField)
        assertEquals("newest unpinned copies first, pinned card at the end", listOf("d4", "c3", "b2", "a1"), page.shownItems.map { it.text })
    }

    /** A long press selects the tile, then the header's pin button pins or unpins it (owner, 27 Nov: as Samsung's page). */
    private fun pinToggle(page: MirzaClipboardPanel, item: ClipItem) {
        card(page.view, item).performLongClick()
        views(page.view).single { it.tag == "select-pin" }.performClick()
    }

    /**
     * Owner, 26 Nov: "with pin/unpin on each card (long press or an icon)". Owner, 27 Nov («مقایسه کنید», beside
     * Samsung's page): the long press selects the card and the pin is in the header; the same two steps unpin it.
     */
    @Test
    fun `ک۱ a long press on a card then the pin button pins it, and the same again unpins it`() {
        val clipboard = clipboard()
        copy("x9"); clipboard.onStartInput(textField)
        system.clearPrimaryClip()
        val page = page(clipboard)
        page.show(800, 0)
        val item = page.shownItems.single()
        pinToggle(page, item)
        assertTrue("pinned after a long press and the pin button", clipboard.store.items.single().pinned)
        pinToggle(page, page.shownItems.single())
        assertFalse("unpinned after the same again", clipboard.store.items.single().pinned)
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
     * not one card per line). Owner, 27 Nov («مقایسه کنید», our page beside Samsung's): three by three, as Samsung's.
     * The first is at the right; the order is unchanged (pinned first, then newest first), read line by line from the
     * right.
     */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun `ن۵ on a phone the clipboard cards stand in three columns, recent first then pinned at the end, read from the right`() {
        val clipboard = clipboard()
        for (t in listOf("a1", "b2", "c3", "d4", "e5")) { copy(t); clipboard.onStartInput(textField) }
        system.clearPrimaryClip()
        clipboard.store.pin(clipboard.store.items.first { it.text == "b2" }.id, true)
        val page = laidOut(clipboard)
        assertEquals("recent unpinned first, then pinned at the end", listOf("e5", "d4", "c3", "a1", "b2"), page.shownItems.map { it.text })

        val width = page.view.width
        val cards = page.shownItems.map { card(page.view, it) }
        val lines = cards.groupBy { onScreen(it)[1] }.toSortedMap().values.toList()
        assertEquals("unpinned on two lines (3, 1), then pinned on its own separate line (1)", listOf(3, 1, 1), lines.map { it.size })
        // Line by line from the right: the page's order is the reading order.
        assertEquals(cards, lines.flatMap { line -> line.sortedByDescending { onScreen(it)[0] } })
        for (c in cards) {
            assertTrue("a card is about a third of the page: ${c.width} of $width", c.width in (width * 3 / 10)..(width / 3))
        }
        assertTrue("the first card is in the right third", onScreen(cards[0])[0] >= width * 3 / 5)
        assertTrue("the third card is in the left third", onScreen(cards[2])[0] + cards[2].width <= width * 2 / 5)
        assertEquals("cards on one line are the same height", cards[0].height, cards[1].height)
        assertEquals("the pinned card keeps its mark", 1f, views(cards[4]).single { it.tag == "pin" }.alpha)
    }

    /** A long text is cut to a few lines, so one long copy never fills the page (owner, 27 Nov: five, as Samsung's tiles). */
    @Test
    @Config(qualifiers = "w360dp-h740dp-xhdpi")
    fun `ن۵ a long text is cut to five lines in its card`() {
        val clipboard = clipboard()
        copy("متن بلند ".repeat(80)); clipboard.onStartInput(textField)
        system.clearPrimaryClip()
        val page = laidOut(clipboard)
        val text = views(card(page.view, page.shownItems.single())).filterIsInstance<android.widget.TextView>().first { it.text.length > 100 }
        assertEquals(5, text.maxLines)
        assertEquals(android.text.TextUtils.TruncateAt.END, text.ellipsize)
    }

    /**
     * A wide screen (a phone on its side, a tablet) fits more cards on a line. Owner, 27 Nov («مقایسه کنید»): a phone
     * held upright three, as Samsung's page; only a narrow one (under 340 dp) two.
     */
    @Test
    fun `ن۵ three columns on a phone, two on a narrow one, more on a wide screen`() {
        assertEquals(2, MirzaClipboardPanel.columnsFor(320))
        for (w in listOf(360, 393, 412, 480)) assertEquals("$w dp", 3, MirzaClipboardPanel.columnsFor(w))
        assertEquals(4, MirzaClipboardPanel.columnsFor(640))
        assertEquals(6, MirzaClipboardPanel.columnsFor(900))
        assertEquals(6, MirzaClipboardPanel.columnsFor(1280))
    }
}
