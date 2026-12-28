package app.getmirza.keyboard.full

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Owner, 27 Nov 2026 (two screenshots, ours 1.0.28 beside Samsung's clipboard page: «مقایسه کنید»). Our page left room
 * for about one text card; Samsung's is one thin header and tiles. The page here is the real view tree on a real store
 * on disk, laid out as on a 411 dp phone; the phone's image library is a fake that counts.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaClipboardTilesTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val system = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private lateinit var dir: File
    private val started = mutableListOf<MirzaClipboard>()
    private val pasted = mutableListOf<String>()
    private val actions = mutableListOf<Pair<ShotAction, Shot?>>()
    private var keys = 0
    private val now = 1_800_000_000_000L
    private val shot = Shot(7, "content://media/external/images/media/7", now - 10_000)

    class FakeSource(private val shot: Shot?) : ShotSource {
        override fun newest(): Shot? = shot
        override fun open(shot: Shot): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun thumbnail(shot: Shot, px: Int): Bitmap? = Bitmap.createBitmap(40, 80, Bitmap.Config.ARGB_8888)
        override fun watch(onChange: () -> Unit): () -> Unit = {}
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("cliptiles").toFile()
        MirzaClipStore.setHistoryOn(context, true)
        MirzaClipStore.setLastSeen(context, "")
        MirzaImageAccess.setDeclined(context, false)
        MirzaImageAccess.setChipDone(context, -1)
        shadowOf(context).denyPermissions(MirzaImageAccess.permission)
    }

    @After
    fun stopAll() = started.forEach { it.stop() }

    private val textField = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }

    private fun clipboard(vararg texts: String): MirzaClipboard {
        val clipboard = MirzaClipboard(context, isPrivate = { false }, store = MirzaClipStore(File(dir, "history.txt"), { it.run() }, { it.run() }))
        clipboard.start(); started += clipboard
        for (t in texts) { system.setPrimaryClip(ClipData.newPlainText("", t)); clipboard.onStartInput(textField) }
        system.clearPrimaryClip()
        return clipboard
    }

    private fun shots() = MirzaShots(context, blocked = { false }, source = FakeSource(shot), io = { it.run() }, now = { now })

    /** The page with a search strip, as the keyboard builds it, laid out [heightPx] tall. */
    private fun page(clipboard: MirzaClipboard, shots: MirzaShots? = null, heightPx: Int = 508): MirzaClipboardPanel {
        val search = MirzaClipSearchBar(context, TopBarPalette.LIGHT, onPick = {}, onClose = {})
        val page = MirzaClipboardPanel(context, TopBarPalette.LIGHT, clipboard, onPaste = { pasted += it }, onKeys = { keys++ }, shots = shots, onShot = { a, s -> actions += a to s }, search = search)
        page.view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        page.show(heightPx, 0)
        shadowOf(Looper.getMainLooper()).idle()
        layout(page, heightPx)
        return page
    }

    private fun layout(page: MirzaClipboardPanel, heightPx: Int = 508) {
        val width = context.resources.displayMetrics.widthPixels
        page.view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY))
        page.view.layout(0, 0, width, heightPx)
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun shown(v: View, root: View): Boolean = v.visibility == View.VISIBLE && (v === root || shown(v.parent as View, root))
    private fun visible(page: MirzaClipboardPanel) = views(page.view).filter { shown(it, page.view) }
    private fun tagged(page: MirzaClipboardPanel, tag: Any) = visible(page).filter { it.tag == tag }
    private fun tile(page: MirzaClipboardPanel, text: String) = tagged(page, page.shownItems.single { it.text == text }.id).single()
    private fun texts(page: MirzaClipboardPanel) = visible(page).filterIsInstance<TextView>().map { it.text.toString() }
    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    /** Where [v] is in the page (left, top); the page is not in a window here. */
    private fun at(v: View): IntArray {
        val at = intArrayOf(0, 0)
        var c: View? = v
        while (c != null) {
            at[0] += c.left - c.scrollX; at[1] += c.top - c.scrollY
            c = c.parent as? View
        }
        return at
    }

    /** The tiles (text and picture) as the eye reads them: line by line, from the right. */
    private fun tilesInReadingOrder(page: MirzaClipboardPanel): List<List<View>> =
        visible(page).filter { it.tag is Long || it.tag == MirzaShotCard.TAG || it.tag == MirzaShotCard.TAG_ASK }
            .groupBy { at(it)[1] }.toSortedMap().values.map { line -> line.sortedByDescending { at(it)[0] } }

    @Test
    fun `ن۵ one thin header with keyboard, title, search and trash, and no bottom row`() {
        val page = page(clipboard("a1", "b2"))
        val header = page.view.getChildAt(0) as ViewGroup
        assertEquals("the header is the first thing on the page", "header", header.tag)
        assertTrue("one thin row: ${header.height}", header.height <= dp(44))
        val buttons = (0 until header.childCount).map { header.getChildAt(it) }.sortedByDescending { at(it)[0] }
        assertEquals("from the right: keyboard, title, search, trash", listOf("keys", "title", "search", "clear"), buttons.map { it.tag })
        assertEquals("کلیپ‌بورد", views(buttons[1]).filterIsInstance<TextView>().first().text.toString())
        // No bottom row: nothing is under the tiles' area, and the old «اب» and text button are gone.
        val last = page.view.getChildAt(page.view.childCount - 1)
        assertTrue("the tiles' area is the last child", views(last).any { it.tag is Long })
        assertEquals("the tiles' area reaches the page's bottom", page.view.height, last.bottom)
        assertFalse(texts(page).toString(), texts(page).any { it == "اب" || it == "پاک کردن همه" })
        // The keyboard icon goes back to the keys.
        tagged(page, "keys").single().performClick()
        assertEquals(1, keys)
    }

    @Test
    fun `ن۵ three tiles on a line at 411 dp, from the right, pinned in a separate row at the end, text up to five lines`() {
        val clipboard = clipboard("a1", "b2", "c3", "d4", "متن بلند ".repeat(80))
        clipboard.store.pin(clipboard.store.items.first { it.text == "b2" }.id, true)
        val page = page(clipboard)
        assertEquals(listOf("متن بلند ".repeat(80), "d4", "c3", "a1", "b2"), page.shownItems.map { it.text })
        val lines = tilesInReadingOrder(page)
        assertEquals("unpinned on two lines (3, 1), then pinned on its own separate line (1)", listOf(3, 1, 1), lines.map { it.size })
        assertEquals("the reading order is the page's order", page.shownItems.map { it.id as Any }, lines.flatten().map { it.tag })
        val pinnedHeader = tagged(page, MirzaClipboardPanel.PINNED_SECTION_TAG).single()
        assertEquals("pinned section label uses RTL", View.LAYOUT_DIRECTION_RTL, pinnedHeader.layoutDirection)
        assertTrue("pinned section label sits below the last unpinned row", at(pinnedHeader)[1] >= at(lines[1][0])[1] + lines[1][0].height)
        assertTrue("pinned section label sits above the pinned row", at(lines[2][0])[1] >= at(pinnedHeader)[1] + pinnedHeader.height)
        val width = page.view.width
        for (t in lines.flatten()) {
            assertTrue("a tile is about a third of the page: ${t.width} of $width", t.width in (width * 3 / 10)..(width / 3))
            assertTrue("square-ish and tall: ${t.width} x ${t.height}", t.height >= t.width * 3 / 4)
        }
        assertEquals("tiles on one line are the same height", lines[0].map { it.height }.toSet().size, 1)
        assertTrue("the first tile is at the right edge", at(lines[0][0])[0] > width * 2 / 3 - dp(8))
        val long = views(lines[0][0]).filterIsInstance<TextView>().single()
        assertEquals(5, long.maxLines)
        assertEquals(android.text.TextUtils.TruncateAt.END, long.ellipsize)
        assertTrue("five lines are drawn: ${long.lineCount}", long.lineCount == 5)
        val pinnedTile = lines.last().single()
        assertEquals("the pinned tile has one small pin mark", 1, views(pinnedTile).count { it.tag == "pin" })
        assertTrue("no other tile has it", lines.flatten().dropLast(1).none { t -> views(t).any { it.tag == "pin" } })
    }

    @Test
    fun `ن۵ two tiles on a narrow phone, three on a phone, more on a wide screen`() {
        for (w in listOf(280, 320, 339)) assertEquals("$w dp", 2, MirzaClipboardPanel.columnsFor(w))
        for (w in listOf(340, 360, 393, 411, 480)) assertEquals("$w dp", 3, MirzaClipboardPanel.columnsFor(w))
        assertTrue(MirzaClipboardPanel.columnsFor(891) > 3)
        assertEquals(6, MirzaClipboardPanel.columnsFor(1280))
    }

    @Test
    fun `ن۵ a tile has no pin or delete button of its own, and a tap pastes`() {
        val page = page(clipboard("a1", "b2"))
        for (item in page.shownItems) {
            val tile = tagged(page, item.id).single()
            assertTrue("nothing to tap inside a tile", views(tile).none { it !== tile && it.isClickable })
        }
        tile(page, "a1").performClick()
        assertEquals(listOf("a1"), pasted)
    }

    @Test
    fun `ک۱ a long press selects tiles, and the header pins and deletes the selected ones`() {
        val clipboard = clipboard("a1", "b2", "c3", "d4")
        val page = page(clipboard)
        tile(page, "a1").performLongClick()
        assertEquals("the header is the selection's now", listOf("select-close", "select-count", "select-pin", "select-delete"),
            (page.view.getChildAt(0) as ViewGroup).let { h -> (0 until h.childCount).map { h.getChildAt(it).tag } })
        assertTrue(tile(page, "a1").isSelected)
        // In select mode a tap selects more, and pastes nothing.
        tile(page, "c3").performClick()
        assertEquals(emptyList<String>(), pasted)
        assertEquals("۲ مورد", (tagged(page, "select-count").single() as TextView).text.toString())
        tagged(page, "select-pin").single().performClick()
        assertEquals(setOf("a1", "c3"), clipboard.store.items.filter { it.pinned }.map { it.text }.toSet())
        assertEquals("pinned last", listOf("d4", "b2", "c3", "a1"), page.shownItems.map { it.text })
        assertEquals("select mode ended", 1, tagged(page, "keys").size)
        // Delete two; a tap on a selected tile takes it out of the selection first.
        tile(page, "d4").performLongClick()
        tile(page, "b2").performClick()
        tile(page, "a1").performClick()
        tile(page, "a1").performClick()
        tagged(page, "select-delete").single().performClick()
        assertEquals(listOf("c3", "a1"), page.shownItems.map { it.text })
        assertEquals(listOf("c3", "a1"), clipboard.store.items.map { it.text })
        // Unpin through the same button; the last deselect leaves select mode.
        tile(page, "a1").performLongClick()
        assertEquals("برداشتن سنجاق", tagged(page, "select-pin").single().contentDescription)
        tagged(page, "select-pin").single().performClick()
        assertFalse(clipboard.store.items.first { it.text == "a1" }.pinned)
        tile(page, "a1").performLongClick()
        tile(page, "a1").performClick()
        assertEquals("nothing selected: the page's own header", 1, tagged(page, "keys").size)
        assertEquals(emptyList<String>(), pasted)
    }

    @Test
    fun `ک۱ delete all in the header asks first and keeps the pinned`() {
        val clipboard = clipboard("a1", "b2", "c3")
        clipboard.store.pin(clipboard.store.items.first { it.text == "a1" }.id, true)
        val page = page(clipboard)
        val trash = tagged(page, "clear").single()
        assertEquals("پاک کردن همه", trash.contentDescription)
        trash.performClick()
        assertTrue(texts(page).contains("همه جز سنجاق‌شده‌ها پاک شود؟"))
        assertEquals("nothing is deleted yet", 3, clipboard.store.items.size)
        visible(page).filterIsInstance<TextView>().first { it.text == "نه" }.performClick()
        assertEquals(3, page.shownItems.size)
        tagged(page, "clear").single().performClick()
        visible(page).filterIsInstance<TextView>().first { it.text == "پاک کن" }.performClick()
        assertEquals(listOf("a1"), page.shownItems.map { it.text })
        assertTrue("only pinned left: no trash", tagged(page, "clear").isEmpty())
        assertTrue("only pinned left: no pinned section divider", tagged(page, MirzaClipboardPanel.PINNED_SECTION_TAG).isEmpty())
    }

    /**
     * Owner, 28 Nov: every tile one size, the screenshot among the texts by its time (not apart, before them), and three
     * ways on it: a tap on the tile sends the whole picture, a pencil crops it («ویرایش»), a bookmark keeps it.
     */
    @Test
    fun `ک۵ the newest screenshot is a tile like the others among them by time, a tap sends it, its pencil crops it`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard("a1", "b2", "c3")
        clipboard.store.pin(clipboard.store.items.first { it.text == "a1" }.id, true)
        val page = page(clipboard, shots())
        val lines = tilesInReadingOrder(page)
        assertEquals("screenshot (newer than texts) and unpinned texts first, then pinned on its own row at the end",
            listOf<Any>(MirzaShotCard.TAG, page.shownItems[0].id, page.shownItems[1].id, page.shownItems[2].id), lines.flatten().map { it.tag })
        assertEquals("unpinned row (3), then pinned row (1)", listOf(3, 1), lines.map { it.size })
        val first = lines[0][0]
        assertEquals("a tile like the others", lines[0][1].width, first.width)
        assertEquals(lines[0][1].height, first.height)
        val picture = views(first).filterIsInstance<ImageView>().single { it.tag == "thumb" }
        assertNotNull("the picture is drawn", picture.drawable)
        assertEquals("the picture fills its tile", first.width, picture.width)
        assertEquals("the picture fills its tile", first.height, picture.height)
        assertEquals("two buttons on the tile: edit and the bookmark", listOf("edit", "mark"),
            views(first).filter { it !== first && it.isClickable }.map { it.tag })
        first.performClick()
        assertEquals(ShotAction.SEND to shot, actions.last())
        views(first).single { it.tag == "edit" }.performClick()
        assertEquals(ShotAction.CROP to shot, actions.last())
        // The long press still offers «بریدن» in the header.
        tagged(page, MirzaShotCard.TAG).single().performLongClick()
        assertTrue(texts(page).contains("بریدن"))
        tagged(page, "crop").single().performClick()
        assertEquals(ShotAction.CROP to shot, actions.last())
        assertEquals("the header is the page's again", 1, tagged(page, "keys").size)
    }

    @Test
    fun `ک۵ the bookmark keeps the screenshot as a pinned picture, which sends, crops, and lets go`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard("a1", "b2")
        val page = page(clipboard, shots())
        val sent = actions.size
        views(tagged(page, MirzaShotCard.TAG).single()).single { it.tag == "mark" }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        layout(page)
        assertEquals("nothing is sent by the bookmark", sent, actions.size)
        val kept = page.shownItems.last()
        assertEquals("kept, pinned, last", shot.uri, kept.uri)
        assertTrue(kept.pinned)
        assertEquals(ClipKind.IMAGE, kept.kind)
        assertTrue("shown once: the kept item, not the newest screenshot again", tagged(page, MirzaShotCard.TAG).isEmpty())
        val tile = tagged(page, kept.id).single()
        assertNotNull("the kept tile is a picture", views(tile).filterIsInstance<ImageView>().single { it.tag == "thumb" }.drawable)
        tile.performClick()
        assertEquals(ShotAction.SEND, actions.last().first)
        assertEquals(shot.uri, actions.last().second?.uri)
        views(tile).single { it.tag == "edit" }.performClick()
        assertEquals(ShotAction.CROP, actions.last().first)
        assertEquals("the bookmark says it is kept", "برداشتن سنجاق", views(tile).single { it.tag == "mark" }.contentDescription)
        views(tile).single { it.tag == "mark" }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        // Owner, 28 Nov: a screenshot is a copy too; let go, it stays among the copies and expires like them.
        val after = clipboard.store.items.single { it.uri == shot.uri }
        assertFalse("let go: no longer pinned", after.pinned)
        assertTrue("expires like a copy", MirzaClipHistory.prune(clipboard.store.items, after.copiedAt + MirzaClipHistory.EXPIRY_MS + 1).none { it.uri == shot.uri })
    }

    /** Review TOPROW 1, F2 and F4: with every pin used, the bookmark keeps nothing, says why, and counts no pin. */
    @Test
    fun `ک۵ with every pin used the bookmark keeps nothing and says why`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard(*(1..MirzaClipHistory.MAX_PINNED).map { "سنجاق $it" }.toTypedArray())
        clipboard.store.items.forEach { clipboard.store.pin(it.id, true) }
        val page = page(clipboard, shots())
        views(tagged(page, MirzaShotCard.TAG).single()).single { it.tag == "mark" }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("nothing kept", clipboard.store.items.none { it.uri != null })
        assertEquals("one pin past the cap is never made", MirzaClipHistory.MAX_PINNED, clipboard.store.items.count { it.pinned })
        assertEquals("it says why", "جای سنجاق تازه نیست؛ یکی را بردارید.", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        // The history itself: a picture already stored is not pinned past the cap either.
        val full = clipboard.store.items + ClipItem(999, "عکس صفحه", ClipKind.IMAGE, now, uri = shot.uri)
        assertEquals(MirzaClipHistory.MAX_PINNED, MirzaClipHistory.addImage(full, shot.uri, "عکس صفحه", now).count { it.pinned })
    }

    /**
     * Review TOPROW 1, F3: a screenshot never stays for ever unpinned. Owner, 28 Nov: unpinned from the header it stays
     * among the copies and expires like them.
     */
    @Test
    fun `ک۵ a kept screenshot unpinned from the header stays as a copy and expires like the copies`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard("a1")
        clipboard.store.addImage(shot.uri, "عکس صفحه", shot.takenAt)
        val page = page(clipboard, shots())
        val kept = page.shownItems.single { it.uri != null }
        tagged(page, kept.id).single().performLongClick()
        tagged(page, "select-pin").single().performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val after = clipboard.store.items.single { it.uri != null }
        assertFalse("unpinned", after.pinned)
        assertTrue("expires like a copy", MirzaClipHistory.prune(clipboard.store.items, after.copiedAt + MirzaClipHistory.EXPIRY_MS + 1).none { it.uri != null })
    }

    /** Owner, 28 Nov: "why only the last screenshot? A screenshot is a copy too; it goes back as new ones come." */
    @Test
    fun `ک۵ every screenshot read becomes its own tile, among the copies by time`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard("a1")
        val first = Shot(8, "content://media/external/images/media/8", now - 60_000)
        val second = Shot(9, "content://media/external/images/media/9", now - 5_000)
        val source = object : ShotSource by FakeSource(null) { var shot: Shot? = first; override fun newest() = shot }
        val shots = MirzaShots(context, blocked = { false }, source = source, io = { it.run() }, now = { now })
        shots.onSeen = { clipboard.store.addShot(it.uri, "عکس صفحه", it.takenAt) }
        shots.refresh(); shadowOf(Looper.getMainLooper()).idle()
        source.shot = second
        shots.refresh(); shadowOf(Looper.getMainLooper()).idle()
        shots.refresh(); shadowOf(Looper.getMainLooper()).idle() // read again: not added twice
        assertEquals("both screenshots, newest first, none twice", listOf(second.uri, first.uri), clipboard.store.items.mapNotNull { it.uri })
        assertTrue("not pinned: they expire like copies", clipboard.store.items.filter { it.uri != null }.none { it.pinned })
        val page = page(clipboard, shots)
        assertEquals("two picture tiles and the text", 2, visible(page).count { it.tag == "thumb" })
    }

    /** Owner, 19 Dec 2026: three screenshots taken with the keyboard closed; only the last reached the clipboard. */
    @Test
    fun `ک۵ screenshots taken while the keyboard was closed are all added`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard("a1")
        val s1 = Shot(8, "content://media/external/images/media/8", now - 300_000)
        val s2 = Shot(9, "content://media/external/images/media/9", now - 200_000)
        val s3 = Shot(10, "content://media/external/images/media/10", now - 100_000)
        val all = mutableListOf(s1)
        val source = object : ShotSource by FakeSource(null) {
            override fun newest() = all.lastOrNull()
            override fun since(afterId: Long, limit: Int) = all.filter { it.id > afterId }.take(limit)
        }
        val shots = MirzaShots(context, blocked = { false }, source = source, io = { it.run() }, now = { now })
        shots.onSeen = { clipboard.store.addShot(it.uri, "عکس صفحه", it.takenAt) }
        shots.refresh(); shadowOf(Looper.getMainLooper()).idle()
        all += listOf(s2, s3) // taken while the keyboard was closed: one read afterwards
        shots.refresh(); shadowOf(Looper.getMainLooper()).idle()
        shots.refresh(); shadowOf(Looper.getMainLooper()).idle()
        assertEquals("all three, newest first, none twice", listOf(s3.uri, s2.uri, s1.uri), clipboard.store.items.mapNotNull { it.uri })
    }

    /** Review TOPROW 1, F8: a pinned text with two digit buttons is still one tile size, nothing cut off. */
    @Test
    fun `ن۵ a pinned long number with two buttons keeps the tile size`() {
        MirzaClipVariants.digitHook = { text, _ -> Digits.pasteChoices(text, DigitShape.LATIN) }
        try {
            val clipboard = clipboard("سلام", "۰۹۱۲۳۴۵۶۷۸۹ - ".repeat(30))
            clipboard.store.pin(clipboard.store.items.first { it.text != "سلام" }.id, true)
            val page = page(clipboard)
            val tiles = tilesInReadingOrder(page).flatten()
            assertEquals(setOf(dp(MirzaClipboardPanel.TILE_DP)), tiles.map { it.height }.toSet())
            val pinned = tiles.last()
            assertEquals("two buttons", 2, views(pinned).count { it.tag == "shape" })
            assertEquals("the pin mark", 1, views(pinned).count { it.tag == "pin" })
            for (v in views(pinned).filter { shown(it, pinned) && it !== pinned }) {
                assertTrue("ends inside its tile", at(v)[1] + v.height <= at(pinned)[1] + pinned.height)
            }
        } finally {
            MirzaClipVariants.digitHook = null
        }
    }

    @Test
    fun `ک۵ a kept screenshot does not show in private mode`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard("a1")
        clipboard.store.addImage(shot.uri, "عکس صفحه", shot.takenAt)
        var blocked = true
        val page = page(clipboard, MirzaShots(context, blocked = { blocked }, source = FakeSource(shot), io = { it.run() }, now = { now }))
        assertEquals(listOf("a1"), page.shownItems.map { it.text })
        assertTrue(visible(page).none { it.tag == "thumb" })
    }

    /** Owner, 28 Nov: "all cards one size, mixed together"; a long text no longer makes its line taller. */
    @Test
    fun `ن۵ every tile is one size, a long text, a short text and a picture`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val page = page(clipboard("کوتاه", "متن بلند ".repeat(80), "۰۹۱۲۳۴۵۶۷۸۹", "6037 9911 2345 6786"), shots())
        val tiles = tilesInReadingOrder(page).flatten()
        assertEquals(5, tiles.size)
        assertEquals("one height: ${tiles.map { it.height }}", setOf(dp(MirzaClipboardPanel.TILE_DP)), tiles.map { it.height }.toSet())
        assertTrue("one width, to a pixel of rounding: ${tiles.map { it.width }}", tiles.maxOf { it.width } - tiles.minOf { it.width } <= 1)
        // Nothing is cut off at the tile's bottom: every child ends inside its tile.
        for (t in tiles) for (v in views(t).filter { shown(it, t) && it !== t }) {
            assertTrue("«${(v as? TextView)?.text}» ends inside its tile", at(v)[1] + v.height <= at(t)[1] + t.height)
        }
    }

    /** Owner, 28 Nov: a card that has other shapes (Persian or English digits, ...) shows their buttons on itself. */
    @Test
    fun `ک۲ the other shapes of a text are buttons on its own tile, one tap pastes`() {
        MirzaClipVariants.digitHook = { text, _ -> Digits.pasteChoices(text, DigitShape.LATIN) }
        try {
            val page = page(clipboard("سلام", "۰۹۱۲۳۴۵۶۷۸۹", "6037 9911 2345 6786"))
            fun shapes(text: String) = views(tile(page, text)).filter { it.tag == "shape" && shown(it, page.view) }.map { it as TextView }
            assertTrue("a plain word has none", shapes("سلام").isEmpty())
            val digits = shapes("۰۹۱۲۳۴۵۶۷۸۹")
            assertEquals("two buttons: the field's digits first, then as copied", listOf("123", "۱۲۳"), digits.map { it.text.toString() })
            // «با فاصله» is the text as copied: the tile itself pastes it.
            assertEquals(listOf("بی‌فاصله"), shapes("6037 9911 2345 6786").map { it.text.toString() })
            digits[0].performClick()
            assertEquals(listOf("09123456789"), pasted)
            shapes("6037 9911 2345 6786")[0].performClick()
            assertEquals("6037991123456786", pasted.last())
            assertEquals("no selecting first: the page's header stays", 1, tagged(page, "keys").size)
        } finally {
            MirzaClipVariants.digitHook = null
        }
    }

    @Test
    fun `ک۵ in select mode a tap on the screenshot tile sends nothing (review O27F 1, nit 2)`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard("a1", "b2")
        val page = page(clipboard, shots())
        tile(page, "a1").performLongClick()
        val before = actions.size
        tagged(page, MirzaShotCard.TAG).single().performClick()
        assertEquals("no screenshot is sent while tiles are selected", before, actions.size)
        assertTrue("the selection stays", tile(page, "a1").isSelected)
    }

    @Test
    fun `ک۵ the first-use access offer is one small tile, not a card as wide as the page`() {
        val page = page(clipboard("a1", "b2"), shots())
        val lines = tilesInReadingOrder(page)
        assertEquals(MirzaShotCard.TAG_ASK, lines[0][0].tag)
        assertEquals("the offer and two texts share one line", 3, lines[0].size)
        assertEquals(lines[0][1].width, lines[0][0].width)
        assertEquals(lines[0][1].height, lines[0][0].height)
        tagged(page, "allow").single().performClick()
        assertEquals(ShotAction.ALLOW to null, actions.last())
        tagged(page, "not-now").single().performClick()
        assertTrue(tagged(page, MirzaShotCard.TAG_ASK).isEmpty())
    }

    @Test
    fun `ک۲ the kind filters and the other shapes take no row until asked for`() {
        val page = page(clipboard("کد ورود شما 482913 است", "6037 9911 2345 6786", "سلام"))
        fun extra() = views(page.view).single { it.tag == "extra" }
        assertEquals("no row of chips by default", View.GONE, extra().visibility)
        assertTrue(tagged(page, "variant").isEmpty())
        val area = page.view.getChildAt(page.view.childCount - 1)
        assertEquals("the tiles start right under the header", page.view.getChildAt(0).bottom, area.top)
        // The title opens the kind filters.
        tagged(page, "title").single().performClick()
        visible(page).first { it.contentDescription == "کارت" && it.isClickable }.performClick()
        assertEquals(listOf(ClipKind.CARD), page.shownItems.map { it.kind })
        assertEquals("the title says which kind is shown", "کارت", views(tagged(page, "title").single()).filterIsInstance<TextView>().first().text.toString())
        tagged(page, "title").single().performClick()
        assertEquals("closed again, the filter stays", View.GONE, extra().visibility)
        assertEquals(1, page.shownItems.size)
        // One selected tile shows its other shapes.
        tile(page, "6037 9911 2345 6786").performLongClick()
        visible(page).first { it.tag == "variant" && (it as TextView).text == "بی‌فاصله" }.performClick()
        assertEquals(listOf("6037991123456786"), pasted)
        assertEquals("select mode ended", 1, tagged(page, "keys").size)
    }

    @Test
    fun `ن۵ the page keeps the height it is given and many tiles scroll`() {
        val page = page(clipboard(*(1..20).map { "متن شمارهٔ $it" }.toTypedArray()))
        assertEquals(508, page.view.layoutParams.height)
        assertEquals(508, page.view.height)
        val scroll = views(page.view).filterIsInstance<android.widget.ScrollView>().single()
        assertTrue("the tiles are taller than the page: ${scroll.getChildAt(0).height}", scroll.getChildAt(0).height > scroll.height)
        assertTrue(scroll.canScrollVertically(1))
        // Selecting and filtering never change the height.
        tile(page, "متن شمارهٔ 20").performLongClick()
        layout(page)
        assertEquals(508, page.view.height)
        assertTrue("at least six tiles are in view, as on Samsung's page", tilesInReadingOrder(page).flatten().count { at(it)[1] < page.view.height } >= 6)
    }

    @Test
    fun `ا۵ every tile and header button has a persian name, and select mode is reachable without a long press`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard("سلام دنیا", "6037 9911 2345 6786", "b2")
        clipboard.store.pin(clipboard.store.items.first { it.text == "b2" }.id, true)
        val page = page(clipboard, shots())
        val persian = Regex("[\\u0600-\\u06FF]")
        fun checkNames(state: String) {
            val unnamed = visible(page).filter { it.isClickable && it !== page.view }
                .filter { v -> (v.contentDescription ?: (v as? TextView)?.text).let { it == null || !persian.containsMatchIn(it) } }
            assertTrue("$state: no name for ${unnamed.map { it.tag }}", unnamed.isEmpty())
        }
        checkNames("page")
        assertEquals("سلام دنیا", tile(page, "سلام دنیا").contentDescription)
        assertEquals("کارت: 6037 9911 2345 6786", tile(page, "6037 9911 2345 6786").contentDescription)
        assertEquals("b2، سنجاق‌شده", tile(page, "b2").contentDescription)
        assertEquals("فرستادن عکس صفحه", tagged(page, MirzaShotCard.TAG).single().contentDescription)
        assertEquals(listOf("صفحه‌کلید", "جست‌وجو", "پاک کردن همه"), listOf("keys", "search", "clear").map { tagged(page, it).single().contentDescription })
        // The screenshot's «بریدن» as a screen-reader action.
        act(tagged(page, MirzaShotCard.TAG).single(), "بریدن")
        assertEquals(ShotAction.CROP to shot, actions.last())
        // «انتخاب» as a screen-reader action enters select mode.
        act(tile(page, "سلام دنیا"), "انتخاب")
        assertEquals(1, tagged(page, "select-pin").size)
        assertEquals("سلام دنیا، انتخاب‌شده", tile(page, "سلام دنیا").contentDescription)
        checkNames("select mode")
        assertEquals(listOf("بستن انتخاب", "سنجاق", "پاک کردن"), listOf("select-close", "select-pin", "select-delete").map { tagged(page, it).single().contentDescription })
        tagged(page, "select-close").single().performClick()
        tagged(page, "clear").single().performClick()
        checkNames("delete all")
    }

    /** Performs the screen reader's custom action named [label] on [v]. */
    private fun act(v: View, label: String) {
        val info = v.createAccessibilityNodeInfo()
        val action = info.actionList.firstOrNull { it.label == label } ?: error("no action «$label» in ${info.actionList.map { it.label }}")
        assertTrue(v.performAccessibilityAction(action.id, null))
        shadowOf(Looper.getMainLooper()).idle()
    }

    // ---- alpha74, owner 4 Dec: «چرا نمی‌توانم درست یک مورد را سنجاق کنم یا بردارم؟» ----

    private val secretLike = "Xk7pQ2vL9!"

    @Test
    fun `a pin that is refused says why`() {
        val clipboard = clipboard("a1")
        // The owner's case: the current system clip, not in the history (copied while the keyboard was closed), selected alone.
        clipboard.stop()
        system.setPrimaryClip(ClipData.newPlainText("", secretLike))
        val page = page(clipboard)
        val sys = visible(page).first { v -> v.tag is Long && views(v).any { it is TextView && it.text.toString() == secretLike } }
        sys.performLongClick()
        val pin = tagged(page, "select-pin").single()
        pin.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the system clip is the one selected", listOf(MirzaClipboardPanel.SYSTEM_ID), page.shownItems.filter { it.text == secretLike }.map { it.id })
        assertEquals("این متن شبیه رمز است؛ نگه داشته نمی‌شود.", org.robolectric.shadows.ShadowToast.getTextOfLatestToast())
        assertTrue(clipboard.store.items.none { it.text == secretLike })
    }

    @Test
    fun `a copied markdown image link from another app can be pinned`() {
        val link = "![pasted-image.jpeg](t3-context://v1/image/3f2a9c1e-77b0-4d2e-9a51-0c6e8b2d4f10)"
        val clipboard = clipboard("a1")
        system.setPrimaryClip(ClipData.newPlainText("", link))
        clipboard.onStartInput(textField)
        assertTrue(clipboard.canPinSystemClip())
        assertTrue(clipboard.pinSystemClip())
        assertTrue(clipboard.store.items.any { it.text == link && it.pinned })
    }

    @Test
    fun `in select mode a screenshot shows no buttons that only select`() {
        shadowOf(context).grantPermissions(MirzaImageAccess.permission)
        val clipboard = clipboard("a1")
        clipboard.store.addShot(shot.uri, "عکس صفحه", shot.takenAt)
        val page = page(clipboard, shots())
        assertTrue("the buttons show outside select mode", tagged(page, "mark").isNotEmpty())
        tile(page, "a1").performLongClick()
        assertTrue("no bookmark in select mode", tagged(page, "mark").isEmpty())
        assertTrue("no pencil in select mode", tagged(page, "edit").isEmpty())
    }

    @Test
    fun `the header says unpin in words, not with the pin icon`() {
        val clipboard = clipboard("a1", "b2")
        val page = page(clipboard)
        tile(page, "a1").performLongClick()
        assertTrue("pin is the icon", tagged(page, "select-pin").single() is ImageView)
        tagged(page, "select-pin").single().performClick()
        tile(page, "a1").performLongClick()
        val unpin = tagged(page, "select-pin").single()
        assertTrue("unpin is a word", unpin is TextView && unpin.text.toString() == "برداشتن سنجاق")
    }

    @Test
    fun `a tile's Latin text reads left to right, Persian right to left`() {
        val link = "![pasted-image.jpeg](t3-context://v1/image/3f2a9c1e)"
        val page = page(clipboard("سلام دوست من", link))
        fun textOf(t: String) = views(tile(page, t)).filterIsInstance<TextView>().first { it.text.toString() == t }
        assertEquals(View.TEXT_DIRECTION_LTR, textOf(link).textDirection)
        assertEquals(View.TEXT_DIRECTION_RTL, textOf("سلام دوست من").textDirection)
    }
}
