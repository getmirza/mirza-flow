package app.getmirza.keyboard.full

import android.content.Context
import android.view.View
import android.widget.GridView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.dictionaries.SuggestionsProvider
import com.anysoftkeyboard.keyboards.Keyboard
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 13 Dec 2026: a long press on an emoji in the recent list offers «حذف از پرکاربردها»; the emoji leaves the
 * stored list at once and returns only by being used again. The same long press elsewhere does nothing new.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaEmojiRemoveRecentTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences("mirza_emoji", Context.MODE_PRIVATE)
    private val seeded = listOf("😁", "😂", "👉", "👌", "🤦", "😭")

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        MirzaEmoji::class.java.getDeclaredField("groups").apply { isAccessible = true }
            .set(MirzaEmoji, MirzaEmoji.parse(File("src/main/assets/emoji.tsv").readText()))
        prefs.edit().putString(MirzaEmoji.RECENT, seeded.joinToString(" ")).commit()
        kb.start(emptyMap())
    }

    @After
    fun tearDown() {
        kb.stop()
        prefs.edit().clear().commit()
        Keyboard.sMirzaNumberRowShown = true
        SuggestionsProvider.sMirzaPrebuiltNextWords = null
    }

    // ---- The list and its storage, without a view ----

    @Test
    fun `forget takes the emoji out and keeps the order of the rest`() {
        assertEquals(listOf("😁", "👉", "👌"), MirzaEmoji.forget(listOf("😁", "😂", "👉", "👌"), "😂"))
    }

    @Test
    fun `forgetting an emoji that is not in the list changes nothing`() {
        assertEquals(seeded, MirzaEmoji.forget(seeded, "🐻"))
        assertEquals(seeded, MirzaEmoji.forgetRecent(prefs, "🐻"))
        assertEquals(seeded.joinToString(" "), prefs.getString(MirzaEmoji.RECENT, null))
    }

    @Test
    fun `a removed emoji stays removed in the stored list and returns only when used again`() {
        assertEquals(listOf("😁", "👉", "👌", "🤦", "😭"), MirzaEmoji.forgetRecent(prefs, "😂"))
        // A fresh read of the stored value, as after the keyboard restarts.
        assertEquals("😁 👉 👌 🤦 😭", prefs.getString(MirzaEmoji.RECENT, null))
        assertEquals(listOf("😂", "😁", "👉", "👌", "🤦", "😭"), MirzaEmoji.remember(MirzaEmoji.loadRecent(prefs), "😂"))
    }

    // ---- The emoji page ----

    private fun openRecent(): GridView {
        kb.tap(kb.topBar.view, tr("ایموجی", "Emoji"))
        val page = kb.emojiPanel
        assertTrue("emoji page open", page.isShowing)
        val grid = kb.views(page.view).filterIsInstance<GridView>().single()
        kb.waitFor("recent listed") { grid.adapter.count == seeded.size }
        return grid
    }

    private fun longPress(grid: GridView, position: Int): Boolean =
        grid.onItemLongClickListener.onItemLongClick(grid, grid.getChildAt(position) ?: View(context), position, position.toLong())

    @Test
    fun `a long press on a recent emoji offers the removal and inserts nothing`() {
        val grid = openRecent()
        assertTrue("the long press is handled, so the release is not a tap", longPress(grid, 1))
        kb.idle()
        assertEquals("", kb.field.value)
        val action = kb.emojiPanel.removeAction
        assertNotNull("the one action is on screen", action)
        assertEquals(tr("حذف از پرکاربردها", "Remove from frequently used"), (action as TextView).text.toString())
        assertEquals("nothing is removed before the action is tapped", seeded, MirzaEmoji.loadRecent(prefs))
    }

    @Test
    fun `tapping the action removes the emoji from the row and the stored list at once`() {
        val grid = openRecent()
        longPress(grid, 1)
        kb.emojiPanel.removeAction!!.performClick()
        kb.idle()
        assertEquals(listOf("😁", "👉", "👌", "🤦", "😭"), (0 until grid.adapter.count).map { grid.adapter.getItem(it) })
        assertEquals("😁 👉 👌 🤦 😭", prefs.getString(MirzaEmoji.RECENT, null))
        assertEquals("the removal inserts nothing", "", kb.field.value)
        assertNull("the popup is gone", kb.emojiPanel.removeAction)
    }

    @Test
    fun `dismissing the popup removes nothing`() {
        val grid = openRecent()
        longPress(grid, 2)
        kb.emojiPanel.dismissRemoveAction()
        assertNull(kb.emojiPanel.removeAction)
        assertEquals(seeded, MirzaEmoji.loadRecent(prefs))
        assertEquals(seeded.size, grid.adapter.count)
    }

    @Test
    fun `a normal tap on a recent emoji still inserts it`() {
        val grid = openRecent()
        grid.performItemClick(grid, 2, 2)
        kb.idle()
        assertEquals("👉", kb.field.value)
        assertFalse("a tap opens no popup", kb.emojiPanel.removeAction != null)
        kb.backspace()
    }

    @Test
    fun `a long press on the other groups pins the emoji, and again unpins it`() {
        val grid = openRecent()
        kb.tap(kb.emojiPanel.view, "چهره‌ها")
        kb.waitFor("faces listed") { grid.adapter.count > 50 }
        assertTrue("handled: the emoji is pinned", longPress(grid, 3))
        assertNull("no remove popup outside the recent group", kb.emojiPanel.removeAction)
        assertEquals("the recent list is untouched", seeded, MirzaEmoji.loadRecent(prefs))
        assertTrue("one emoji pinned", prefs.getString(MirzaEmoji.PINNED, "").orEmpty().isNotBlank())
        assertTrue(longPress(grid, 3))
        assertEquals("pressed again: unpinned", "", prefs.getString(MirzaEmoji.PINNED, "").orEmpty())
    }
}
