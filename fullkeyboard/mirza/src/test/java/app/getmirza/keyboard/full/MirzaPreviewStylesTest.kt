package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.view.View
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewOverlay
import com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewStyle
import com.anysoftkeyboard.keyboards.views.preview.PreviewPopupTheme
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Owner, 21 Dec 2026 (card «شکل جعبه‌ی حرف هنگام لمس»): the touched-letter box is a shape of its own above the key, one
 * per layout template, of a size that does not follow the key; the letter is in its middle; it goes with the finger.
 * The numbers are [MirzaKeyPreviewStyles]; how the box looks on a real phone is checked by the owner from photos.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, shadows = [ShadowTestWordList::class])
class MirzaPreviewStylesTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val templates = MirzaKeyboardProfile.Template.entries
    private val prefs = listOf("mirza_detected_preset", "mirza_space_language", "mirza_persian_full_layout", "mirza_key_borders", "mirza_preview_template", "mirza_high_contrast")

    private fun clearPrefs() {
        DirectBootAwareSharedPreferences.create(context).edit().apply { prefs.forEach { remove(it) } }.apply()
    }

    @Before
    fun setUp() = clearPrefs()

    @After
    fun tearDown() {
        runCatching { kb.stop() }
        clearPrefs()
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        MirzaSpaceLanguage.load(context)
        MirzaPersianLayout.load(context)
        MirzaKeyBorders.load(context)
        MirzaKeyPreviewOverlay.sMirzaStyle = null
    }

    private fun box(style: MirzaKeyPreviewStyle, keyX: Int, keyWidth: Int, density: Float = 3f, keyTop: Int = 900, viewWidth: Int = 1080, minTop: Int = 0) =
        Rect().also { style.place(it, density, keyX, keyTop, keyWidth, viewWidth, minTop) }

    @Test
    fun `each template has its own box`() {
        val rows = templates.map { MirzaKeyPreviewStyles.of(it) }
        assertEquals("one row per template", templates.size, rows.toSet().size)
        for (a in rows.indices) for (b in a + 1 until rows.size) {
            val x = rows[a]
            val y = rows[b]
            val same = x.shape == y.shape && x.widthDp == y.widthDp && x.heightDp == y.heightDp && x.cornerDp == y.cornerDp
            assertTrue("${templates[a]} and ${templates[b]} differ in shape, size or corner", !same)
            assertNotEquals("${templates[a]} and ${templates[b]}: letter size", x.textSp, y.textSp)
            assertNotEquals("${templates[a]} and ${templates[b]}: dark colour", x.backgroundDark, y.backgroundDark)
        }
        val google = MirzaKeyPreviewStyles.GOOGLE
        assertEquals("Google: a circle", google.widthDp / 2, google.cornerDp)
        assertEquals(google.widthDp, google.heightDp)
        val samsung = MirzaKeyPreviewStyles.SAMSUNG
        assertTrue("Samsung: a box a little taller than wide, small corners", samsung.heightDp > samsung.widthDp && samsung.cornerDp < samsung.widthDp / 4)
        assertEquals("Apple: the balloon", MirzaKeyPreviewStyle.SHAPE_BALLOON, MirzaKeyPreviewStyles.APPLE.shape)
        for (t in templates) {
            val s = MirzaKeyPreviewStyles.of(t)
            assertTrue("$t: every colour of both themes is set", listOf(s.backgroundDark, s.textDark, s.backgroundLight, s.textLight).all { Color.alpha(it) == 255 })
            assertTrue("$t: the letter can be read, dark", contrast(s.backgroundDark, s.textDark) >= 4.5)
            assertTrue("$t: the letter can be read, light", contrast(s.backgroundLight, s.textLight) >= 4.5)
        }
    }

    private fun luminance(color: Int): Double {
        fun channel(v: Int): Double = (v / 255.0).let { if (it <= 0.03928) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }
        return 0.2126 * channel(Color.red(color)) + 0.7152 * channel(Color.green(color)) + 0.0722 * channel(Color.blue(color))
    }

    private fun contrast(a: Int, b: Int): Double = (maxOf(luminance(a), luminance(b)) + 0.05) / (minOf(luminance(a), luminance(b)) + 0.05)

    @Test
    fun `the box has one size whatever the key's width, and stands above the key, centred on it`() {
        for (t in templates) {
            val s = MirzaKeyPreviewStyles.of(t)
            // A narrow key (11 in a row) and a wide one (9 in a row) of a 360 dp phone at 3 px per dp.
            val narrow = box(s, keyX = 400, keyWidth = 98)
            val wide = box(s, keyX = 400, keyWidth = 120)
            assertEquals("$t: width", narrow.width(), wide.width())
            assertEquals("$t: height", narrow.height(), wide.height())
            assertEquals("$t: the table's width", Math.round(s.widthDp * 3), narrow.width())
            assertEquals("$t: the table's height", Math.round(s.heightDp * 3), narrow.height())
            assertTrue("$t: wider than the key, not the key pulled upwards", narrow.width() > 98)
            assertEquals("$t: centred on the key", 400 + 98 / 2, narrow.centerX())
            assertEquals("$t: the table's gap above the key", 900 - Math.round(s.gapAboveKeyDp * 3), narrow.bottom)
            assertTrue("$t: wholly above the key", narrow.bottom <= 900)
        }
    }

    @Test
    fun `at the screen's edges the box stays inside, and it never leaves the top of the window`() {
        for (t in templates) {
            val s = MirzaKeyPreviewStyles.of(t)
            assertTrue("$t keeps the box on the screen", s.clampToScreenEdge)
            val margin = Math.round(s.edgeMarginDp * 3)
            val first = box(s, keyX = 0, keyWidth = 98)
            val last = box(s, keyX = 1080 - 98, keyWidth = 98)
            assertEquals("$t: first key", margin, first.left)
            assertEquals("$t: last key", 1080 - margin, last.right)
            assertEquals("$t: the size is kept at the edge", first.width(), last.width())
            // Landscape: a short keyboard near the top of the window.
            val top = box(s, keyX = 400, keyWidth = 98, keyTop = 40, minTop = 10)
            assertEquals("$t: held at the window's top", 10, top.top)
            assertEquals("$t: its height is kept", first.height(), top.height())
        }
    }

    @Test
    fun `the letter is in the middle of the box and stays inside it at a large font scale`() {
        val paint = Paint().apply { textSize = 84f }
        val baseline = MirzaKeyPreviewOverlay::class.java.getDeclaredMethod("baseline", Int::class.java, Int::class.java, Paint::class.java)
            .apply { isAccessible = true }.invoke(null, 100, 250, paint) as Float
        assertEquals("the font's line is centred between the box's top and bottom", 175f, baseline + (paint.ascent() + paint.descent()) / 2, 0.01f)
        for (t in templates) {
            val s = MirzaKeyPreviewStyles.of(t)
            assertEquals("$t: the table's size at the normal font scale", s.textSp * 3, s.textPx(3f, 3f))
            val huge = s.textPx(3f, 3f * 2f)
            assertTrue("$t: at double font scale the letter is still inside the box", huge <= 0.75f * minOf(s.widthDp, s.heightDp) * 3)
        }
    }

    @Test
    fun `a 10 ms hold and no fade when the finger lifts`() {
        assertEquals(10L, MirzaKeyPreviewOverlay.HIDE_DELAY_MS)
        val r = context.resources
        assertEquals("the engine's dismiss delay", 0, r.getInteger(com.menny.android.anysoftkeyboard.R.integer.preview_dismiss_delay))
        assertEquals("the engine's fade-out", 0, r.getInteger(com.menny.android.anysoftkeyboard.R.integer.preview_out_animation_duration))
    }

    /** A keyboard view stand-in on a window, as in MirzaPreviewSpeedTest. */
    private fun onWindow(): Pair<View, View> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val keys = View(activity)
        activity.setContentView(FrameLayout(activity).apply { addView(keys, FrameLayout.LayoutParams(600, 350).apply { topMargin = 250 }) })
        val decor = activity.window.decorView
        decor.measure(View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY))
        decor.layout(0, 0, 700, 700)
        return keys to decor
    }

    @Test
    fun `on the keyboard each template draws its shape with the letter in its middle, and a release clears it at once`() {
        kb.start()
        val (keys, decor) = onWindow()
        val key = kb.service.keys().keys.first { it.primaryCode == 'س'.code }
        val density = context.resources.displayMetrics.density
        val theme = PreviewPopupTheme().apply { setPreviewKeyTextSize(20); setPreviewKeyTextColor(Color.WHITE) }
        for (t in templates) {
            val style = MirzaKeyPreviewStyles.of(t)
            MirzaKeyPreviewOverlay.sMirzaStyle = style
            val overlay = MirzaKeyPreviewOverlay(context)
            overlay.showPreviewForKey(key, "س", keys, theme)
            val box = overlay.boundsInKeyboard(key)!!
            assertEquals("$t: the table's width on the keyboard", maxOf(Math.round(style.widthDp * density), if (t == MirzaKeyboardProfile.Template.APPLE) key.width else 0), box.width())
            assertEquals("$t: above the key by the table's gap", key.y - Math.round(style.gapAboveKeyDp * density), box.bottom)

            var roundBoxes = 0
            var paths = 0
            var fill = 0
            var textX = Float.NaN
            var textColor = 0
            val canvas = object : Canvas(android.graphics.Bitmap.createBitmap(700, 700, android.graphics.Bitmap.Config.ARGB_8888)) {
                override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, rx: Float, ry: Float, paint: Paint) { roundBoxes++; fill = paint.color }
                override fun drawPath(path: Path, paint: Paint) { paths++; fill = paint.color }
                override fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: Paint) {
                    textX = x
                    textColor = paint.color
                    assertEquals("$t: the letter is drawn about its own middle", Paint.Align.CENTER, paint.textAlign)
                }
            }
            decor.draw(canvas)
            if (style.shape == MirzaKeyPreviewStyle.SHAPE_BALLOON) assertEquals("$t: one balloon", 1 to 0, paths to roundBoxes)
            else assertEquals("$t: one box", 0 to 1, paths to roundBoxes)
            assertEquals("$t: the dark theme's colour (the theme's letters are white)", style.backgroundDark, fill)
            assertEquals("$t: the dark theme's letter colour", style.textDark, textColor)
            assertEquals("$t: the letter at the box's middle", box.exactCenterX(), textX, 0.5f)

            overlay.hidePreviewForKey(key)
            assertEquals("$t: still there at the moment of the lift (10 ms hold)", 1, overlay.shownCount())
            org.robolectric.shadows.ShadowLooper.idleMainLooper(MirzaKeyPreviewOverlay.HIDE_DELAY_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            assertEquals("$t: gone after the 10 ms hold", 0, overlay.shownCount())
            overlay.destroy()
        }
    }

    @Test
    fun `keys that show no letter still show none`() {
        kb.start()
        val (keys, _) = onWindow()
        val theme = PreviewPopupTheme().apply { setPreviewKeyTextSize(20) }
        MirzaKeyPreviewOverlay.sMirzaStyle = MirzaKeyPreviewStyles.GOOGLE
        val overlay = MirzaKeyPreviewOverlay(context)
        val all: List<Keyboard.Key> = kb.service.keys().keys
        for (key in all.filter { it.primaryCode <= 0 }) {
            overlay.showPreviewForKey(key, "x", keys, theme)
            assertEquals("no box for the key ${key.primaryCode}", 0, overlay.shownCount())
        }
        overlay.destroy()
    }

    @Test
    fun `the box is the one of the template the settings match, and of the last such template for a custom layout`() {
        fun shown() = MirzaKeyPreviewOverlay.sMirzaStyle
        // Nothing ever matched a template: Google's box.
        MirzaKeyboardProfile.setForTests(context, MirzaKeyboardProfile.Preset.SAMSUNG)
        MirzaSpaceLanguage.set(context, true)
        MirzaPersianLayout.set(context, true)
        MirzaKeyBorders.set(context, false)
        DirectBootAwareSharedPreferences.create(context).edit().remove("mirza_preview_template").apply()
        assertEquals(null, MirzaKeyboardProfile.currentTemplate(context))
        assertEquals(MirzaKeyboardProfile.Template.GOOGLE, MirzaKeyPreviewStyles.template(context))

        for (t in templates) {
            MirzaKeyboardProfile.applyTemplate(context, t)
            assertEquals(t, MirzaKeyboardProfile.currentTemplate(context))
            assertTrue("$t: its own box", shown() === MirzaKeyPreviewStyles.of(t))
        }
        // Samsung, then one setting changed by hand: «سفارشی» keeps Samsung's box.
        MirzaKeyboardProfile.applyTemplate(context, MirzaKeyboardProfile.Template.SAMSUNG)
        MirzaSpaceLanguage.set(context, false)
        assertEquals(null, MirzaKeyboardProfile.currentTemplate(context))
        assertEquals(MirzaKeyboardProfile.Template.SAMSUNG, MirzaKeyPreviewStyles.template(context))
        assertTrue(shown() === MirzaKeyPreviewStyles.SAMSUNG)
        // After a restart too.
        MirzaKeyPreviewOverlay.sMirzaStyle = null
        MirzaKeyboardProfile.refreshSoftIcons(context)
        assertTrue(shown() === MirzaKeyPreviewStyles.SAMSUNG)

        // High contrast: the same box in black and white with an edge.
        MirzaHighContrast.set(context, true)
        val strong = shown()!!
        assertEquals(MirzaKeyPreviewStyles.SAMSUNG.widthDp, strong.widthDp)
        assertEquals(MirzaKeyPreviewStyles.SAMSUNG.heightDp, strong.heightDp)
        assertEquals(Color.BLACK, strong.backgroundDark)
        assertEquals(Color.WHITE, strong.borderDark)
        assertEquals(Color.BLACK, strong.borderLight)
        assertTrue(strong.borderDp >= 1f)
        MirzaHighContrast.set(context, false)
        assertTrue(shown() === MirzaKeyPreviewStyles.SAMSUNG)
    }
}
