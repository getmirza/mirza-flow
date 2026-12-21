package app.getmirza.keyboard.full

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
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
    fun tearDown() = kb.stop()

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
        val background = object : ColorDrawable(Color.MAGENTA) {
            var draws = 0
            override fun draw(canvas: Canvas) { draws++ }
        }
        val theme = PreviewPopupTheme().apply {
            setPreviewKeyTextSize(20)
            setPreviewKeyBackground(background)
        }
        val overlay = MirzaKeyPreviewOverlay(activity)

        assertTrue(keys.windowToken != null)
        overlay.showPreviewForKey(key, "س", keys, theme)
        val canvas = Canvas(android.graphics.Bitmap.createBitmap(700, 630, android.graphics.Bitmap.Config.ARGB_8888))
        decor.draw(canvas)
        assertEquals("the existing window draws the bubble", 1, background.draws)
        assertEquals("the bubble ends above its key", key.y + key.height / 4 + key.height, background.bounds.bottom)
        overlay.hidePreviewForKey(key)
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100))
        decor.draw(canvas)
        assertEquals("the bubble was removed", 1, background.draws)
        overlay.destroy()
    }

    @Test
    fun `square and round bubbles sit above the key, the stretched one covers it`() {
        kb.start()
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val keys = View(activity)
        activity.setContentView(FrameLayout(activity).apply {
            addView(keys, FrameLayout.LayoutParams(600, 350).apply { topMargin = 180 })
        })
        val decor = activity.window.decorView
        decor.measure(View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(630, View.MeasureSpec.EXACTLY))
        decor.layout(0, 0, 700, 630)
        val key = kb.service.keys().keys.first { it.primaryCode == 'س'.code }
        val drawn = mutableListOf<android.graphics.Rect>()
        val background = object : android.graphics.drawable.GradientDrawable() {
            override fun draw(canvas: Canvas) { drawn += android.graphics.Rect(bounds) }
        }
        val theme = PreviewPopupTheme().apply {
            setPreviewKeyTextSize(20)
            setPreviewKeyBackground(background)
        }
        val canvas = Canvas(android.graphics.Bitmap.createBitmap(700, 630, android.graphics.Bitmap.Config.ARGB_8888))
        // The overlay starts key.height * 5/4 above the keys: in its coordinates the key's top is at this y.
        val keyTop = key.y + key.height + key.height / 4
        val previous = MirzaKeyPreviewOverlay.sMirzaShape
        try {
            for ((shape, bottom) in listOf(
                MirzaKeyPreviewOverlay.SHAPE_EXTEND to keyTop + key.height,
                MirzaKeyPreviewOverlay.SHAPE_SQUARE to keyTop,
            )) {
                MirzaKeyPreviewOverlay.sMirzaShape = shape
                val overlay = MirzaKeyPreviewOverlay(activity)
                drawn.clear()
                overlay.showPreviewForKey(key, "س", keys, theme)
                decor.draw(canvas)
                assertEquals("shape $shape: one bubble", 1, drawn.size)
                assertEquals("shape $shape: bottom", bottom, drawn[0].bottom)
                assertEquals("shape $shape: one key high above the key", keyTop - key.height, drawn[0].top)
                overlay.destroy()
            }
            // Round: drawn by a copy with round corners, the theme's own drawable is left as it is.
            MirzaKeyPreviewOverlay.sMirzaShape = MirzaKeyPreviewOverlay.SHAPE_ROUND
            val round = MirzaKeyPreviewOverlay(activity)
            drawn.clear()
            round.showPreviewForKey(key, "س", keys, theme)
            decor.draw(canvas)
            assertEquals("round: the theme drawable itself is not drawn", 0, drawn.size)
            assertEquals("round: the theme drawable keeps its corners", 0f, background.cornerRadius)
            round.destroy()
        } finally {
            MirzaKeyPreviewOverlay.sMirzaShape = previous
        }
    }
}
