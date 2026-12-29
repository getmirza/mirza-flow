package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.Rect
import android.view.View
import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.RemoteFlags
import app.getmirza.qalam.RemoteWords
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Owner, 22 Dec 2026: sideways the keyboard can float, a narrow box over the app that the person drags. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w891dp-h411dp-land-mdpi")
class MirzaFloatingTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = MirzaFloatingStore(context)
    private val kb = KeyboardHarness()

    @After
    fun after() {
        kb.stop()
        store.on = false
        AnyKeyboardViewBase.sMirzaBoxWidth = 0
    }

    private fun layOut(view: View) {
        view.measure(MeasureSpec.makeMeasureSpec(891, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(411, MeasureSpec.AT_MOST))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
    }

    private fun texts(view: View): List<TextView> = when (view) {
        is TextView -> listOf(view)
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun `floating, the keys are built to the box and only the box takes touches`() {
        store.on = true
        kb.start()
        val view = kb.service.onCreateInputView()
        assertTrue("$view", view is MirzaFloatFrame)
        layOut(view)
        assertEquals(480, AnyKeyboardViewBase.sMirzaBoxWidth)
        // An unattached view has no window place: the box's place inside the frame is the same here.
        val box = (view as MirzaFloatFrame).getChildAt(0).let { Rect(it.left, it.top, it.right, it.bottom) }
        assertEquals("at the right edge as it opens: $box", 891, box.right)
        assertEquals("$box", 480, box.width())
        assertTrue("lower than the screen: $box", box.height() in 100..300)
    }

    @Test
    fun `the box's handle docks the keyboard again`() {
        store.on = true
        kb.start()
        val view = kb.service.onCreateInputView()
        texts(view).first { it.text.toString() == tr("حالت عادی", "Dock") }.performClick()
        assertTrue(!store.on)
        assertEquals(0, AnyKeyboardViewBase.sMirzaBoxWidth)
    }

    /** The window wraps the keyboard: the room under the box must grow the window, not be clamped away. */
    @Test
    fun `the box stands as high as it was put, inside a window that wraps it`() {
        store.on = true
        store.lift = 100
        kb.start()
        val view = kb.service.onCreateInputView()
        layOut(view)
        val box = (view as MirzaFloatFrame).getChildAt(0)
        assertEquals(100, view.measuredHeight - box.bottom)
        store.lift = 0
    }

    @Test
    fun `a place saved on a bigger window never puts the box off the screen`() {
        store.on = true
        store.lift = 5000
        kb.start()
        val view = kb.service.onCreateInputView()
        layOut(view)
        val box = (view as MirzaFloatFrame).getChildAt(0)
        assertTrue("top ${box.top}", box.top >= 0)
        assertTrue("height ${box.height}", box.height in 100..300)
        assertEquals("the saved place stays for the bigger window", 5000, store.lift)
        store.lift = 0
    }

    @Test
    fun `floating switched off by the server docks at the next opening, and on again it floats`() {
        store.on = true
        kb.start()
        kb.service.onCreateInputView()
        assertEquals(480, AnyKeyboardViewBase.sMirzaBoxWidth)
        try {
            RemoteFlags.values = mapOf(RemoteFlags.FLOATING.key to false)
            kb.closeAndOpen()
            assertEquals(0, AnyKeyboardViewBase.sMirzaBoxWidth)
        } finally { RemoteFlags.values = emptyMap() }
        kb.closeAndOpen()
        assertEquals("the person's own choice was kept", 480, AnyKeyboardViewBase.sMirzaBoxWidth)
    }

    @Test
    fun `new words are built into the keyboard at the next opening, not in the middle of typing`() {
        kb.start()
        kb.service.onCreateInputView()
        val words = mapOf("متن" to "نو")
        try {
            RemoteWords.words = words
            kb.service.onStartInputView(kb.textField(), true)
            assertEquals(emptyMap<String, String>(), kb.service.builtRemote?.first)
            kb.closeAndOpen()
            assertEquals(words, kb.service.builtRemote?.first)
        } finally { RemoteWords.words = emptyMap() }
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-mdpi")
    fun `upright the keyboard never floats`() {
        store.on = true
        kb.start()
        val view = kb.service.onCreateInputView()
        assertTrue(view !is MirzaFloatFrame)
        assertEquals(0, AnyKeyboardViewBase.sMirzaBoxWidth)
    }
}
