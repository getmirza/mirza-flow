package app.getmirza.keyboard.full

import android.view.View
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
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
 * Spec ک۱ (search) and ک۲ (address kind) on the real keyboard: the real service on a fake field, its clipboard page,
 * search strip and keys, and the real store.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaClipSearchTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val address = "تهران، خیابان آزادی، کوچه پنجم، پلاک ۱۲"

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaClipStore.setHistoryOn(context, true)
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).clearPrimaryClip()
        val store = MirzaClipStore.get(context)
        val now = System.currentTimeMillis()
        for ((i, t) in listOf("سلام علی، فردا میام", "Meeting at 5 with Sara", "شماره من ۰۹۱۲۱۲۳۴۵۶۷", address).withIndex()) store.add(t, now + i, false)
        kb.waitFor("saved") { store.items.size == 4 }
        sizeKeysFrame()
    }

    @After
    fun tearDown() = kb.stop()

    private fun sizeKeysFrame(heightDp: Int = 300) {
        val w = context.resources.displayMetrics.widthPixels
        val h = (heightDp * context.resources.displayMetrics.density).toInt()
        kb.askContainer.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        kb.askContainer.layout(0, 0, w, h)
    }

    private fun openSearch() {
        kb.tap(kb.topBar.view, tr("کلیپ‌بورد", "Clipboard"))
        assertTrue("page open", kb.clipPanel.isShowing)
        kb.tap(kb.clipPanel.view, tr("جست‌وجو", "Search"))
    }

    private fun results() = kb.clipSearch.results.map { it.text }

    @Test
    fun `ک۱ the keys type into the clipboard search, not into the field, and a tap on a result pastes it`() {
        kb.field.appReplace("")
        kb.idle()
        openSearch()
        assertTrue("search strip open", kb.clipSearch.isOpen)
        assertFalse("the page makes room for the keys", kb.clipPanel.isShowing)
        assertEquals("the keys are shown under the strip", View.VISIBLE, kb.keysView.visibility)
        assertEquals("every text item before a letter", 4, results().size)
        kb.type("sara")
        assertEquals("sara", kb.clipSearch.queryText)
        assertEquals(listOf("Meeting at 5 with Sara"), results())
        assertEquals("nothing reached the field", "", kb.field.value)
        repeat(4) { kb.backspace() }
        assertEquals("", kb.clipSearch.queryText)
        kb.type("علي") // Arabic yeh finds the Persian one
        assertEquals(listOf("سلام علی، فردا میام"), results())
        repeat(3) { kb.backspace() }
        kb.type("0912")
        assertEquals("latin digits find persian ones", listOf("شماره من ۰۹۱۲۱۲۳۴۵۶۷"), results())
        assertEquals("", kb.field.value)
        kb.views(kb.clipSearch.view).first { it.tag == kb.clipSearch.results.single().id }.performClick()
        kb.idle()
        assertEquals("the tap pasted the item", "شماره من ۰۹۱۲۱۲۳۴۵۶۷", kb.field.value)
        assertFalse("the strip closed", kb.clipSearch.isOpen)
        assertFalse("and the page", kb.clipPanel.isShowing)
        kb.type("س")
        assertEquals("the keys write into the field again", "شماره من ۰۹۱۲۱۲۳۴۵۶۷س", kb.field.value)
    }

    @Test
    fun `ک۱ closing the search goes back to the clipboard page and forgets the query`() {
        openSearch()
        kb.type("sara")
        kb.tap(kb.clipSearch.view, tr("بستن جست‌وجو", "Close search"))
        assertFalse(kb.clipSearch.isOpen)
        assertTrue("back on the page", kb.clipPanel.isShowing)
        assertEquals("the page lists all again", 4, kb.clipPanel.shownItems.size)
        kb.tap(kb.clipPanel.view, tr("جست‌وجو", "Search"))
        assertEquals("a new search starts empty", "", kb.clipSearch.queryText)
        kb.press(KeyCodes.ENTER)
        assertFalse("enter closes the search", kb.clipSearch.isOpen)
        assertEquals("enter wrote nothing", "", kb.field.value)
    }

    @Test
    fun `ک۱ search drops a removed history result and a stale tap cannot paste it`() {
        openSearch()
        kb.type("sara")
        val item = kb.clipSearch.results.single()
        val result = kb.views(kb.clipSearch.view).single { it.tag == item.id }
        val store = MirzaClipStore.get(context)
        store.delete(item.id)
        kb.waitFor("removed item no longer appears in search") {
            kb.settle()
            results().isEmpty()
        }
        result.performClick()
        kb.idle()
        assertEquals("", kb.field.value)
        assertTrue(kb.clipSearch.isOpen)
        assertEquals(emptyList<String>(), results())
    }

    @Test
    fun `ک۲ an address shows its own icon and filter on the clipboard page`() {
        kb.tap(kb.topBar.view, tr("کلیپ‌بورد", "Clipboard"))
        val item = kb.clipPanel.shownItems.single { it.text == address }
        assertEquals(ClipKind.ADDRESS, item.kind)
        val card = kb.views(kb.clipPanel.view).single { it.tag == item.id }
        assertTrue("the card has the address icon", kb.views(card).any { it.contentDescription == tr("نشانی", "Address") })
        // Owner, 27 Nov («مقایسه کنید», beside Samsung's page): the filters take no row by default; the title opens them.
        kb.views(kb.clipPanel.view).single { it.tag == "title" }.performClick()
        kb.tap(kb.clipPanel.view, tr("نشانی", "Address"))
        assertEquals("the filter shows only the address", listOf(address), kb.clipPanel.shownItems.map { it.text })
    }
}
