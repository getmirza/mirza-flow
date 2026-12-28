package app.getmirza.keyboard.full

import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewWithMiniKeyboard
import com.anysoftkeyboard.keyboards.views.preview.KeyPreviewsController
import com.anysoftkeyboard.keyboards.views.preview.PreviewPopupTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Cards 113 and 105 (14 Dec): guards for the key preview, the long-press popup and the hide (back) button, driven by
 * touches on the real key view. None of these failed on 14 Dec; they keep what was checked from breaking later.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaKeyPopupGuardTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.attachWindow()
    }

    @After
    fun tearDown() = kb.stop()

    private fun view() = kb.service.inputView as AnyKeyboardViewWithMiniKeyboard
    private fun now() = SystemClock.uptimeMillis()
    private fun touch(down: Long, action: Int, key: Keyboard.Key) = view().dispatchTouchEvent(
        MotionEvent.obtain(down, now(), action, Keyboard.Key.getCenterX(key).toFloat(), Keyboard.Key.getCenterY(key).toFloat(), 0),
    )
    private fun engineField(name: String): Any? =
        com.anysoftkeyboard.ime.AnySoftKeyboardBase::class.java.getDeclaredField(name).apply { isAccessible = true }.get(kb.service)

    /** Holds [key] until its popup opens. */
    private fun hold(key: Keyboard.Key): Long {
        val down = now()
        touch(down, MotionEvent.ACTION_DOWN, key)
        kb.idle(1500)
        assertTrue("the popup of ${key.label} opens", view().isPopupKeyboardShowing)
        return down
    }

    private val previews = mutableListOf<String>()
    private inner class Recorder : KeyPreviewsController {
        override fun hidePreviewForKey(key: Keyboard.Key) {}
        override fun showPreviewForKey(key: Keyboard.Key, icon: Drawable, parentView: View, theme: PreviewPopupTheme) { previews += "<icon>" }
        override fun showPreviewForKey(key: Keyboard.Key, label: CharSequence, parentView: View, theme: PreviewPopupTheme) { previews += label.toString() }
        override fun cancelAllPreviews() {}
        override fun destroy() {}
    }

    /** Every character key of the page shown: a tap shows its own label (or its character) in the preview. */
    private fun assertPreviewsShowTheKey(page: String) {
        (kb.service.inputView as AnyKeyboardViewBase).setKeyPreviewController(Recorder())
        for (key in kb.service.keys().keys) {
            if (key.primaryCode <= 0 || key.primaryCode == KeyCodes.SPACE || key.primaryCode == KeyCodes.ENTER || key.icon != null) continue
            previews.clear()
            val down = now()
            touch(down, MotionEvent.ACTION_DOWN, key)
            kb.idle(20)
            touch(down, MotionEvent.ACTION_CANCEL, key)
            kb.idle(20)
            val own = setOfNotNull(key.label?.toString(), String(Character.toChars(key.primaryCode)))
            assertTrue("$page: the preview of «${key.label}» shows $previews", previews.isNotEmpty() && previews.first() in own)
        }
    }

    @Test
    fun `113 a tap on a letter, digit or sign shows that key in the preview, on the letters and both sign pages`() {
        assertPreviewsShowTheKey("letters")
        kb.press(KeyCodes.MODE_SYMBOLS); kb.settle()
        assertPreviewsShowTheKey("signs")
        kb.press(KeyCodes.SHIFT); kb.settle()
        assertPreviewsShowTheKey("signs 2")
    }

    @Test
    fun `113 no long-press popup of the Persian letters offers the same character twice`() {
        val mini = AnyKeyboardViewWithMiniKeyboard::class.java.getDeclaredMethod("getMiniKeyboard").apply { isAccessible = true }
        for (key in kb.service.keys().keys.filter { it.popupCharacters != null }) {
            val down = hold(key)
            val codes = (mini.invoke(view()) as AnyKeyboardViewBase).keyboard!!.keys.map { it.primaryCode }
            assertEquals("popup of «${key.label}»: ${key.popupCharacters}", codes.distinct(), codes)
            view().dismissPopupKeyboard()
            touch(down, MotionEvent.ACTION_CANCEL, key)
            kb.idle()
        }
    }

    @Test
    fun `105 after a long-press popup is used, the Back gesture and the hide button close the keyboard`() {
        val key = kb.service.keys().keys.first { it.primaryCode == '.'.code } // «.», its popup of marks
        val down = hold(key)
        assertTrue("while the popup is open, Back is held for it", engineField("mBackCallbackToken") != null)
        touch(down, MotionEvent.ACTION_UP, key)
        kb.idle()
        assertFalse("the popup closes with the finger", view().isPopupKeyboardShowing)
        assertNull("no Back handler of the popup is left behind", engineField("mBackCallbackToken"))
        kb.backGesture()
        assertEquals("the Back gesture hides the keyboard: ${kb.service.hideCallers}", 1, kb.service.hideRequests)
        assertTrue(kb.back())
        assertEquals("the hide button hides it too: ${kb.service.hideCallers}", 2, kb.service.hideRequests)
    }

    @Test
    fun `105 with a popup still open, the first Back closes the popup and the second hides the keyboard`() {
        hold(kb.service.keys().keys.first { it.primaryCode == '.'.code })
        assertTrue(kb.back())
        assertFalse("the first press closes the popup", view().isPopupKeyboardShowing)
        assertEquals("and keeps the keyboard", 0, kb.service.hideRequests)
        kb.backGesture()
        assertEquals("the second press hides the keyboard", 1, kb.service.hideRequests)
    }

    /**
     * Owner, 14 Dec: «انتخاب علائم رو منوی بالای نقطه هم چون هایلایت نداره سخته». In the popup of «.», the sign under
     * the finger is the one drawn pressed, and it moves with the finger; the popup themes paint a pressed key blue.
     */
    @Test
    fun `the sign under the finger in the popup of the dot is lit, and the light follows the finger`() {
        val dot = kb.service.keys().keys.first { it.primaryCode == '.'.code }
        val down = hold(dot)
        val miniView = AnyKeyboardViewWithMiniKeyboard::class.java.getDeclaredMethod("getMiniKeyboard")
            .apply { isAccessible = true }.invoke(view()) as AnyKeyboardViewBase
        val keys = miniView.keyboard!!.keys
        assertTrue("the popup has several signs", keys.size > 2)
        fun origin(name: String) = AnyKeyboardViewWithMiniKeyboard::class.java.getDeclaredField(name)
            .apply { isAccessible = true }.getInt(view())
        val ox = origin("mMiniKeyboardOriginX")
        val oy = origin("mMiniKeyboardOriginY")
        // The popup lifts a touch a little (vertical correction), so the lit sign is the one the lift types.
        val seen = mutableListOf<Keyboard.Key>()
        var x = 0f
        var y = 0f
        for (target in listOf(keys.last(), keys.first(), keys[keys.size / 2])) {
            x = (ox + Keyboard.Key.getCenterX(target)).toFloat()
            y = (oy + Keyboard.Key.getCenterY(target)).toFloat()
            view().dispatchTouchEvent(MotionEvent.obtain(down, now(), MotionEvent.ACTION_MOVE, x, y, 0))
            kb.idle(30)
            val lit = keys.filter { it.pressed }
            assertEquals("one sign is lit: ${lit.map { it.label }}", 1, lit.size)
            seen += lit[0]
        }
        assertEquals("the light follows the finger: ${seen.map { it.label }}", 3, seen.distinct().size)
        view().dispatchTouchEvent(MotionEvent.obtain(down, now(), MotionEvent.ACTION_UP, x, y, 0))
        kb.idle()
        assertTrue(
            "the lift types the lit sign «${seen.last().label}»: «${kb.field.value}»",
            kb.field.value.endsWith(String(Character.toChars(seen.last().primaryCode))),
        )
        assertTrue("nothing stays lit after the lift", keys.none { it.pressed })
        val ctx = view().context
        for (name in listOf("mirza_dark_popup_key", "mirza_light_popup_key", "mirza_hc_dark_popup_key", "mirza_hc_light_popup_key")) {
            val res = ctx.resources.getIdentifier(name, "drawable", ctx.packageName)
            assertTrue("$name exists", res != 0)
            val d = androidx.core.content.ContextCompat.getDrawable(ctx, res)!!
            d.state = intArrayOf(android.R.attr.state_pressed)
            val shape = d.current as android.graphics.drawable.GradientDrawable
            assertEquals("$name: pressed is the blue highlight", 0xFF3366FF.toInt(), shape.color!!.defaultColor)
        }
    }
}
