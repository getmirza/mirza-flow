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
}
