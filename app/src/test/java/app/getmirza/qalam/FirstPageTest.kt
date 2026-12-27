package app.getmirza.qalam

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Owner, 27 Dec: the name «میرزا قلم» stays, and a new user reads next to it what the app does.
 * QALAM_RENDER_DIR keeps the pictures to look at.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = android.app.Application::class)
class FirstPageTest {
    private val line = "میرزا قلم: ضبط جلسه و تبدیل به متن"

    @Before fun qalam() { AppIdentity.tagline = AppName(QALAM_TAGLINE_FA, QALAM_TAGLINE_EN) }
    @After fun reset() { AppIdentity.tagline = null }

    private fun View.all(): List<View> = listOf(this) + ((this as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { g.getChildAt(it).all() } } ?: emptyList())
    private fun View.texts() = all().filterIsInstance<TextView>()

    private fun draw(name: String, view: View) {
        System.getenv("QALAM_RENDER_DIR")?.let { dir ->
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    /** The page in a [heightDp] window less the phone's own bars; the way in without an account must be on it without scrolling. */
    private fun firstPage(name: String, widthDp: Int, heightDp: Int) {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val prefs = Prefs(activity)
        val screen = OnboardingScreen(activity, prefs, MirzaApi(prefs), {}, {}, {}, keyboardStep = false, onePage = true)
        val root = FrameLayout(activity).apply { layoutDirection = View.LAYOUT_DIRECTION_RTL; addView(screen.view) }
        activity.setContentView(root)
        val (w, h) = activity.dp(widthDp) to activity.dp(heightDp - BARS_DP)
        repeat(2) {
            root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, w, h)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
        draw(name, root)
        val says = root.texts().single { it.text.toString() == line }
        assertEquals("the description is on one line", 1, says.lineCount)
        val skip = root.texts().single { it.text.toString() == "فعلاً بدون ورود" }
        val at = Rect(0, 0, skip.width, skip.height).also { root.offsetDescendantRectToMyCoords(skip, it) }
        assertTrue("«${skip.text}» ends at ${at.bottom} of $h", at.bottom <= h)
        screen.destroy()
    }

    @Config(qualifiers = "fa-w411dp-h891dp-xhdpi") @Test fun `an ordinary phone`() = firstPage("first-page", 411, 891)

    @Config(qualifiers = "fa-w360dp-h640dp-xhdpi") @Test fun `a short phone still shows the way in without an account`() = firstPage("first-page-short", 360, 640)

    @Config(qualifiers = "fa-w411dp-h891dp-xhdpi") @Test fun `the end of the settings says it, and the keyboard has none`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        assertTrue(QALAM_TAGLINE_FA in activity.versionBlock("0.30.0", null).texts().map { it.text.toString() })
        AppIdentity.tagline = null
        assertEquals(1, activity.versionBlock("0.30.0", null).texts().size)
    }

    /** The status bar and three-button navigation. */
    private companion object { const val BARS_DP = 72 }
}
