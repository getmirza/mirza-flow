package app.getmirza.keyboard.full

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewOverlay
import com.anysoftkeyboard.keyboards.views.preview.PreviewPopupTheme
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaPreviewSpeedTest {
    private val kb = KeyboardHarness()

    @After
    fun tearDown() {
        MirzaKeyPreviewOverlay.sMirzaStyle = null
        kb.stop()
    }

    @Test
    fun `press feedback draws in the keyboard window and clears on hide`() {
        kb.start()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val keys = View(activity)
        val frame = FrameLayout(activity).apply {
            addView(keys, FrameLayout.LayoutParams(600, 350).apply { topMargin = 180 })
        }
        activity.setContentView(frame)
        val decor = activity.window.decorView
        decor.measure(View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(630, View.MeasureSpec.EXACTLY))
        decor.layout(0, 0, 700, 630)
        val key = kb.service.keys().keys.first { it.primaryCode == 'س'.code }
        val theme = PreviewPopupTheme().apply {
            setPreviewKeyTextSize(20)
            setPreviewKeyTextColor(Color.WHITE)
        }
        MirzaKeyPreviewOverlay.sMirzaStyle = MirzaKeyPreviewStyles.SAMSUNG
        val overlay = MirzaKeyPreviewOverlay(activity)

        assertTrue(keys.windowToken != null)
        overlay.showPreviewForKey(key, "س", keys, theme)
        // What the keyboard's own window paints: the box and the letter in it.
        var boxes = 0
        val letters = ArrayList<String>()
        val canvas = object : Canvas(android.graphics.Bitmap.createBitmap(700, 630, android.graphics.Bitmap.Config.ARGB_8888)) {
            override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, rx: Float, ry: Float, paint: android.graphics.Paint) { boxes++ }
            override fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: android.graphics.Paint) { letters += text.subSequence(start, end).toString() }
        }
        decor.draw(canvas)
        assertEquals("the existing window draws the box", 1, boxes)
        assertEquals("and the letter", listOf("س"), letters)
        val box = overlay.boundsInKeyboard(key)!!
        assertTrue("the box ends above its key: $box, key top ${key.y}", box.bottom < key.y)
        // Owner, 21 Dec 2026: the box goes 10 ms after the finger lifts (HIDE_DELAY_MS), no fade.
        overlay.hidePreviewForKey(key)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(MirzaKeyPreviewOverlay.HIDE_DELAY_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
        assertEquals("the box is gone after the hold", 0, overlay.shownCount())
        decor.draw(canvas)
        assertEquals("and is not painted again", 1, boxes)
        overlay.destroy()
    }
}
