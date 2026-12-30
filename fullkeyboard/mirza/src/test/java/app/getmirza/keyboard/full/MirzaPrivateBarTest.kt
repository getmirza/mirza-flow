package app.getmirza.keyboard.full

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Private mode is never on without a word about it (owner, 30 Dec 2026). */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaPrivateBarTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() = kb.start()

    @After
    fun tearDown() = kb.stop()

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun shown(root: View, tag: String) = views(root).firstOrNull { v ->
        v.tag == tag && generateSequence(v) { it.parent as? View }.takeWhile { it !== root.parent }.all { it.visibility == View.VISIBLE }
    }
    private fun bar() = shown(kb.topBar.view, MirzaPrivateBar.ROW_TAG)
    private fun page() = shown(kb.clipPanel.view, MirzaPrivateBar.PAGE_TAG)
    private fun tap(row: View) = views(row).filterIsInstance<TextView>().single { it.text == MirzaPrivateBar.TURN_OFF }.performClick()
    private fun press(name: String) {
        kb.buttons(kb.topBar.view).first { kb.name(it) == name }.performClick()
        kb.settle()
    }

    @Test
    fun `the line is in the bar while private mode is on, and one tap turns it off`() {
        assertNull(bar())
        press(tr("بیشتر", "More"))
        press(tr("خصوصی", "Private"))
        assertTrue(kb.service.isPrivateNow())
        tap(bar()!!)
        kb.settle()
        assertFalse(kb.service.isPrivateNow())
        assertNull(bar())
    }

    @Test
    fun `the tools are one tap away while the line shows`() {
        kb.service.privateMode(true)
        press(tr("ابزارها", "Tools"))
        assertNull(bar())
        assertTrue(kb.buttons(kb.topBar.view).any { kb.name(it) == tr("ایموجی", "Emoji") })
        press(tr("حالت خصوصی", "Private mode"))
        assertTrue(bar() != null)
    }

    @Test
    fun `the clipboard page says copies are not kept, and after the tap a new copy comes`() {
        kb.service.privateMode(true)
        press(tr("ابزارها", "Tools"))
        press(tr("کلیپ‌بورد", "Clipboard"))
        assertTrue("page open", kb.clipPanel.isShowing)
        tap(page()!!)
        kb.settle()
        assertFalse(kb.service.isPrivateNow())
        assertNull(page())
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", "متن تازه"))
        kb.settle()
        assertTrue(views(kb.clipPanel.view).filterIsInstance<TextView>().any { it.text.toString() == "متن تازه" })
    }

    @Test
    fun `«copy again» is said only where a new copy is kept`() {
        val said = { views(kb.topBar.view).filterIsInstance<TextView>().any { it.text.toString() == MirzaPrivateBar.TURNED_OFF && it.visibility == View.VISIBLE } }
        MirzaClipStore.setHistoryOn(context, false)
        kb.service.privateMode(true)
        tap(bar()!!)
        assertFalse(said())
        MirzaClipStore.setHistoryOn(context, true)
        kb.service.privateMode(true)
        tap(bar()!!)
        assertTrue(said())
    }

    @Test
    fun `nothing is counted while private mode is on`() {
        val privateThen = mutableListOf<Boolean>()
        val old = Monitoring.usageAllowed
        Monitoring.usageAllowed = {
            if (Throwable().stackTrace.any { it.className.contains("MirzaPrivateBar") && it.methodName == "report" }) privateThen += kb.service.isPrivateNow()
            false
        }
        try {
            press(tr("بیشتر", "More"))
            press(tr("خصوصی", "Private"))
            tap(bar()!!)
        } finally {
            Monitoring.usageAllowed = old
        }
        assertEquals("on, then off", listOf(false, false), privateThen)
    }
}
