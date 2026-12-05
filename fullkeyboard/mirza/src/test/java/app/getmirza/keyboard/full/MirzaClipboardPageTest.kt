package app.getmirza.keyboard.full

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.PersistableBundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Mirza's clipboard page and «ready» chip (spec ک۱–ک۴, ک۸) on a real view tree. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class MirzaClipboardPageTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val system = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private lateinit var dir: File
    private var privateMode = false
    private val pasted = mutableListOf<String>()

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("clip").toFile()
        MirzaClipStore.setHistoryOn(context, true)
        MirzaClipStore.setLastSeen(context, "")
    }

    /** A store that works at once on the test thread, in a temp folder. */
    private fun store() = MirzaClipStore(File(dir, "history.txt"), { it.run() }, { it.run() })

    /** A keyboard clipboard that hears copies (the service starts it), so what is copied now is saved. */
    private val started = mutableListOf<MirzaClipboard>()
    private fun clipboard(store: MirzaClipStore = store()) =
        MirzaClipboard(context, isPrivate = { privateMode }, store = store).also { it.start(); started += it }

    @org.junit.After
    fun stopAll() = started.forEach { it.stop() }

    private fun page(clipboard: MirzaClipboard) =
        MirzaClipboardPanel(context, TopBarPalette.LIGHT, clipboard, onPaste = { pasted += it }, onKeys = {}).apply {
            view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0)
        }

    private fun copy(text: String, sensitive: Boolean = false) {
        val clip = ClipData.newPlainText("", text)
        if (sensitive) clip.description.extras = PersistableBundle().apply { putBoolean(MirzaClipboard.EXTRA_IS_SENSITIVE, true) }
        system.setPrimaryClip(clip)
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun texts(v: View) = views(v).filterIsInstance<TextView>().filter { it.visibility == View.VISIBLE }.map { it.text.toString() }
    private fun tagged(v: View, tag: Any) = views(v).filter { it.tag == tag }

    private val textField = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }

    /**
     * Owner, 25 Nov (1.0.14-alpha15, Samsung): "it does not show the clipboard at all". The engine's list was in memory
     * only and empty after the keyboard's process restarted, so its button only asked for a toast Android hid.
     * After a fresh start, with text in the system clipboard, the page must list that text.
     */
    @Test
    fun `clipboard button shows the system clip after a fresh start`() {
        copy("سلام، این متن کپی شده")
        val page = page(clipboard())
        page.show(800, 0)
        assertTrue(page.isShowing)
        assertEquals(listOf("سلام، این متن کپی شده"), page.shownItems.map { it.text })
        assertTrue(texts(page.view).contains("سلام، این متن کپی شده"))
        // The real top-bar button is driven in MirzaBackspaceTest `C5 the real clipboard button ...`.
    }

    @Test
    fun `an empty clipboard says so in one plain sentence`() {
        system.clearPrimaryClip()
        val page = page(clipboard())
        page.show(800, 0)
        assertTrue(page.shownItems.isEmpty())
        assertTrue(texts(page.view).contains("هر چه کپی کنید، این‌جا می‌آید."))
    }

    @Test
    fun `items survive closing the keyboard, newest first, and a tap pastes`() {
        val first = clipboard()
        copy("اولی"); first.onStartInput(textField)
        copy("دومی"); first.onStartInput(textField)
        first.stop()
        // A new keyboard process reads the same file.
        system.clearPrimaryClip()
        val page = page(clipboard())
        page.show(800, 0)
        assertEquals(listOf("دومی", "اولی"), page.shownItems.map { it.text })
        tagged(page.view, page.shownItems[1].id).single().performClick()
        assertEquals(listOf("اولی"), pasted)
    }

    @Test
    fun `pin, delete one, and delete all asks first and keeps pinned`() {
        val clipboard = clipboard()
        for (t in listOf("a1", "b2", "c3")) { copy(t); clipboard.onStartInput(textField) }
        system.clearPrimaryClip()
        val page = page(clipboard)
        page.show(800, 0)
        // Owner, 27 Nov 2026 («مقایسه کنید», beside Samsung's page): no pin or delete icon on a tile; a long press
        // selects it and the header pins or deletes. Pin «a1».
        val a = page.shownItems.first { it.text == "a1" }
        tagged(page.view, a.id).single().performLongClick()
        tagged(page.view, "select-pin").single().performClick()
        assertTrue(clipboard.store.items.first { it.text == "a1" }.pinned)
        // Delete «b2».
        val b = page.shownItems.first { it.text == "b2" }
        tagged(page.view, b.id).single().performLongClick()
        tagged(page.view, "select-delete").single().performClick()
        // Owner, 5 Dec 2026: pinned clips sit in a separate row at the end of the list, after the newer unpinned «c3».
        assertEquals(listOf("c3", "a1"), page.shownItems.map { it.text })
        // «پاک کردن همه» (owner, 27 Nov: the trash in the header, as on Samsung's page) first asks.
        views(page.view).first { it.contentDescription == "پاک کردن همه" && it.isClickable }.performClick()
        assertTrue(texts(page.view).contains("همه جز سنجاق‌شده‌ها پاک شود؟"))
        assertEquals(2, page.shownItems.size)
        views(page.view).filterIsInstance<TextView>().first { it.text == "پاک کن" }.performClick()
        assertEquals(listOf("a1"), page.shownItems.map { it.text })
    }

    @Test
    fun `a code and a card show their kind, filter and smart paste`() {
        val clipboard = clipboard()
        for (t in listOf("کد ورود شما 482913 است", "6037 9911 2345 6786", "سلام")) { copy(t); clipboard.onStartInput(textField) }
        system.clearPrimaryClip()
        val page = page(clipboard)
        page.show(800, 0)
        assertEquals(listOf(ClipKind.TEXT, ClipKind.CARD, ClipKind.CODE), page.shownItems.map { it.kind })
        val all = views(page.view)
        assertTrue(all.any { it.contentDescription == "کارت" })
        assertTrue(all.any { it.contentDescription == "کد" })
        // Filter: cards only. Owner, 27 Nov («مقایسه کنید», beside Samsung's page): the filters take no row by
        // default; the title opens them.
        tagged(page.view, "title").single().performClick()
        views(page.view).first { it.contentDescription == "کارت" && it.isClickable }.performClick()
        assertEquals(listOf(ClipKind.CARD), page.shownItems.map { it.kind })
        // The card's other shape: no spaces. The shapes show for the one selected tile (a long press).
        tagged(page.view, page.shownItems.single().id).single().performLongClick()
        views(page.view).first { it.tag == "variant" && (it as TextView).text == "بی‌فاصله" }.performClick()
        assertEquals(listOf("6037991123456786"), pasted)
    }

    @Test
    fun `private mode saves nothing and shows no chip`() {
        privateMode = true
        val clipboard = clipboard()
        copy("در حالت خصوصی")
        clipboard.onStartInput(textField)
        assertTrue(clipboard.store.items.isEmpty())
        assertNull(clipboard.chip.shown)
        assertFalse(File(dir, "history.txt").exists())
        // Private mode ends, the keyboard reopens with the same clip: it is still not saved.
        privateMode = false
        clipboard.onStartInput(textField)
        assertTrue(clipboard.store.items.isEmpty())
    }

    @Test
    fun `a password is never saved and its chip shows dots`() {
        val clipboard = clipboard()
        copy("secret-123", sensitive = true)
        clipboard.onStartInput(textField)
        assertTrue(clipboard.store.items.isEmpty())
        assertTrue(clipboard.chip.shown!!.masked)
        // Copied while a password field was open: not saved either.
        clipboard.onStartInput(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD })
        copy("another-secret")
        clipboard.onStartInput(textField)
        assertTrue(clipboard.store.items.isEmpty())
        // The page never lists a password.
        val page = page(clipboard)
        copy("secret-123", sensitive = true)
        page.show(800, 0)
        assertTrue(page.shownItems.isEmpty())
    }

    // «History off» is tested through the real settings switch: MirzaBackspaceTest `C5 the real settings switch ...`.

    @Test
    fun `a deleted item does not come back when the keyboard reopens`() {
        val clipboard = clipboard()
        copy("پاکش کن"); clipboard.onStartInput(textField)
        clipboard.store.delete(clipboard.store.items.single().id)
        clipboard.onStartInput(textField)
        assertTrue(clipboard.store.items.isEmpty())
    }

    /** Emulator, 25 Nov: deleting the item that is also the system clip brought it straight back as the current clip. */
    @Test
    fun `deleting the current clip removes it from the page`() {
        val clipboard = clipboard()
        copy("الان کپی شد"); clipboard.onStartInput(textField)
        val page = page(clipboard)
        page.show(800, 0)
        val item = page.shownItems.single()
        // Owner, 27 Nov («مقایسه کنید»): delete is in the header for the selected tile.
        tagged(page.view, item.id).single().performLongClick()
        tagged(page.view, "select-delete").single().performClick()
        assertTrue(page.shownItems.isEmpty())
        assertFalse(system.hasPrimaryClip() && system.primaryClip!!.getItemAt(0).text?.isNotEmpty() == true)
    }

    /** Emulator, 25 Nov (dark): the chip showed «0912 123 4567» as «4567 123 0912». Digits-only text stays left to right. */
    @Test
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun `a phone number in the chip and on the page keeps its order`() {
        val chipView = MirzaClipChipView(context, TopBarPalette.DARK, onPaste = {}, onClose = {})
        chipView.bind(MirzaClipChip.Shown("0912 123 4567", ClipKind.PHONE, masked = false))
        copy("0912 123 4567")
        val page = page(clipboard())
        page.show(800, 0)
        for (root in listOf(chipView.view, page.view)) {
            root.visibility = View.VISIBLE
            root.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST))
            root.layout(0, 0, 1080, root.measuredHeight)
            val label = views(root).filterIsInstance<TextView>().first { it.text.toString() == "0912 123 4567" }
            assertEquals(android.text.Layout.DIR_LEFT_TO_RIGHT, label.layout.getParagraphDirection(0))
        }
    }

    @Test
    fun `the clip time is read as wall time`() {
        assertEquals(1_700_000_000_000L, MirzaClipboard.wallTime(1_700_000_000_000L, now = 1_800_000_000_000L, sinceBoot = 5_000))
        assertEquals(1_800_000_000_000L - 4_000, MirzaClipboard.wallTime(1_000, now = 1_800_000_000_000L, sinceBoot = 5_000))
        assertEquals(42L, MirzaClipboard.wallTime(0, now = 42, sinceBoot = 5_000))
    }

    @Test
    fun `the chip shows in the top bar, one tap pastes, typing hides it`() {
        val clipboard = clipboard()
        val bar = MirzaTopBar(context, TopBarPalette.LIGHT, onToolbarAction = {}, onOverflowAction = {})
        val chipView = MirzaClipChipView(context, TopBarPalette.LIGHT, onPaste = { clipboard.takeChip()?.let { pasted += it } }, onClose = { clipboard.dismissChip() })
        bar.setClipRow(chipView.view)
        clipboard.onChipChanged = { shown -> shown?.let(chipView::bind); bar.showClip(shown != null) }

        copy("6037-9911-2345-6786")
        clipboard.onStartInput(textField)
        assertEquals(View.VISIBLE, chipView.view.visibility)
        assertEquals("6037-9911-2345-6786", chipView.labelText.toString())
        chipView.tapPill()
        assertEquals(listOf("6037-9911-2345-6786"), pasted)
        assertEquals(View.GONE, chipView.view.visibility)

        // A new copy: chip again; a key press hides it, and word suggestions come first.
        copy("تازه")
        clipboard.onStartInput(textField)
        assertNotNull(clipboard.chip.shown)
        bar.setSuggestionsVisible(true)
        assertEquals(View.GONE, chipView.view.visibility)
        bar.setSuggestionsVisible(false)
        clipboard.onTyping()
        assertEquals(View.GONE, chipView.view.visibility)
    }
}
