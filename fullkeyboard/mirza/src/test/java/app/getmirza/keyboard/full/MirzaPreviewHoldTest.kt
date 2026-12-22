package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.views.preview.MirzaKeyPreviewOverlay
import com.anysoftkeyboard.keyboards.views.preview.PreviewPopupTheme
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper

/**
 * Owner, 22 Dec 2026: «ماندن حرف بالای کلید» in «چیدمان و کلیدها», how long the touched-letter box stays after the
 * finger lifts. «فوری» is no time at all, «کمی» (10 ms) is the default and what the keyboard did before.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi", shadows = [ShadowTestWordList::class])
class MirzaPreviewHoldTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun forget() {
        DirectBootAwareSharedPreferences.create(context).edit().remove("mirza_preview_hold").commit()
        MirzaPreviewHold.load(context)
    }

    @Before
    fun setUp() {
        forget()
        kb.start()
    }

    @After
    fun tearDown() {
        MirzaKeyPreviewOverlay.sMirzaStyle = null
        kb.stop()
        forget()
    }

    /** Shows the box of a letter key, lifts the finger, and gives the box's count after each of [afterMs]. */
    private fun shownAfterRelease(vararg afterMs: Long): List<Int> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val keys = View(activity)
        activity.setContentView(FrameLayout(activity).apply { addView(keys, FrameLayout.LayoutParams(600, 350).apply { topMargin = 180 }) })
        val decor = activity.window.decorView
        decor.measure(View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(630, View.MeasureSpec.EXACTLY))
        decor.layout(0, 0, 700, 630)
        val key = kb.service.keys().keys.first { it.primaryCode == 'س'.code }
        val theme = PreviewPopupTheme().apply { setPreviewKeyTextSize(20); setPreviewKeyTextColor(Color.WHITE) }
        MirzaKeyPreviewOverlay.sMirzaStyle = MirzaKeyPreviewStyles.SAMSUNG
        val overlay = MirzaKeyPreviewOverlay(activity)
        overlay.showPreviewForKey(key, "س", keys, theme)
        assertEquals("the box is shown while the finger is down", 1, overlay.shownCount())
        overlay.hidePreviewForKey(key)
        val counts = ArrayList<Int>()
        var passed = 0L
        for (ms in afterMs) {
            ShadowLooper.idleMainLooper(ms - passed, TimeUnit.MILLISECONDS)
            passed = ms
            counts += overlay.shownCount()
        }
        overlay.destroy()
        return counts
    }

    @Test
    fun `with no choice made the box stays 10 ms, as before the setting`() {
        assertEquals(MirzaPreviewHold.Choice.SHORT, MirzaPreviewHold.get(context))
        assertEquals(10L, MirzaPreviewHold.Choice.SHORT.ms)
        assertEquals(10L, MirzaKeyPreviewOverlay.sMirzaHideDelayMs)
        assertEquals(listOf(1, 1, 0), shownAfterRelease(0, 9, 10))
    }

    @Test
    fun `each choice keeps the box for its own time`() {
        assertEquals(listOf(0L, 10L, 40L, 80L), MirzaPreviewHold.Choice.entries.map { it.ms })
        MirzaPreviewHold.set(context, MirzaPreviewHold.Choice.INSTANT)
        assertEquals("«فوری»: gone with the finger, before any time passes", listOf(0), shownAfterRelease(0))
        MirzaPreviewHold.set(context, MirzaPreviewHold.Choice.MEDIUM)
        assertEquals(listOf(1, 1, 0), shownAfterRelease(10, 39, 40))
        MirzaPreviewHold.set(context, MirzaPreviewHold.Choice.LONG)
        assertEquals(listOf(1, 1, 0), shownAfterRelease(40, 79, 80))
    }

    @Test
    fun `a second tap on the same key keeps its box for the whole time`() {
        MirzaPreviewHold.set(context, MirzaPreviewHold.Choice.LONG)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val keys = View(activity)
        activity.setContentView(FrameLayout(activity).apply { addView(keys, FrameLayout.LayoutParams(600, 350).apply { topMargin = 180 }) })
        val key = kb.service.keys().keys.first { it.primaryCode == 'س'.code }
        val theme = PreviewPopupTheme().apply { setPreviewKeyTextSize(20); setPreviewKeyTextColor(Color.WHITE) }
        MirzaKeyPreviewOverlay.sMirzaStyle = MirzaKeyPreviewStyles.SAMSUNG
        val overlay = MirzaKeyPreviewOverlay(activity)
        overlay.showPreviewForKey(key, "س", keys, theme)
        overlay.hidePreviewForKey(key)
        ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS)
        overlay.showPreviewForKey(key, "س", keys, theme)
        ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
        overlay.hidePreviewForKey(key)
        ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS) // 90 ms after the first release, 20 after the second
        assertEquals("the first release's wait does not take the second tap's box", 1, overlay.shownCount())
        ShadowLooper.idleMainLooper(60, TimeUnit.MILLISECONDS)
        assertEquals(0, overlay.shownCount())
        overlay.destroy()
    }

    @Test
    fun `the setting is on the layout page with short Persian names, is kept, and reports only its time`() {
        assertEquals(listOf("فوری", "کمی", "بیشتر", "طولانی"), MirzaPreviewHold.Choice.entries.map { it.fa })
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val page = MirzaKeysSettings.sections(activity)[2].view!!
        val title = kb.views(page).indexOfFirst { (it as? TextView)?.text?.toString() == tr("ماندن حرف بالای کلید", "Letter stays above key") }
        assertTrue("«ماندن حرف بالای کلید» on the page", title >= 0)
        val names = kb.views(page).mapNotNull { (it as? TextView)?.text?.toString() }
        for (c in MirzaPreviewHold.Choice.entries) assertEquals("«${c.fa}» names one choice on the page", 1, names.count { it == tr(c.fa, c.en) })
        fun tap(label: String) {
            kb.views(page).drop(title).first { (it as? TextView)?.text?.toString() == label }.performClick()
            ShadowLooper.idleMainLooper()
        }
        tap(tr("فوری", "Instant"))
        assertEquals(MirzaPreviewHold.Choice.INSTANT, MirzaPreviewHold.get(context))
        assertEquals(0L, MirzaKeyPreviewOverlay.sMirzaHideDelayMs)
        tap(tr("طولانی", "Long"))
        assertEquals(MirzaPreviewHold.Choice.LONG, MirzaPreviewHold.get(context))
        // After a restart of the app the choice is read again.
        MirzaKeyPreviewOverlay.sMirzaHideDelayMs = MirzaKeyPreviewOverlay.HIDE_DELAY_MS
        MirzaPreviewHold.load(context)
        assertEquals(80L, MirzaKeyPreviewOverlay.sMirzaHideDelayMs)
        assertEquals(mapOf("ms" to 80L), MirzaPreviewHold.props(MirzaPreviewHold.Choice.LONG))
    }
}
