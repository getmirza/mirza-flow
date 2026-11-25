package app.getmirza.keyboard.full

import android.app.Application
import android.inputmethodservice.InputMethodService
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import app.getmirza.qalam.VoicePanel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Review finding (wave 1), spec ظ۳: the height test checked only [VoicePanel.stageHeight]. Here the real voice panel
 * is built, measured and laid out: in the full keyboard's fixed frame it takes the frame's height and the microphone
 * sits in its middle; measured freely (the voice keyboard) it keeps its own, smaller height.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
class VoicePanelLayoutTest {
    class Ims : InputMethodService()

    private fun panelView(): View {
        val ims = Robolectric.buildService(Ims::class.java).create().get()
        return VoicePanel(ims, onShowKeys = {}, rebuild = {}).apply { onCreate() }.createView() // as the service does
    }

    private fun all(view: View): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()

    /** The microphone: the middle cell of the row whose sides are settings and delete. */
    private fun microphone(root: View): View {
        val settings = all(root).single { it is ImageView && it.contentDescription?.toString() in setOf("تنظیمات", "Settings") }
        val row = settings.parent.parent as ViewGroup
        return (row.getChildAt(1) as ViewGroup).getChildAt(0)
    }

    private fun centreY(view: View, root: View): Int {
        var y = view.top + view.height / 2
        var p = view.parent as View
        while (p !== root) { y += p.top; p = p.parent as View }
        return y
    }

    @Test
    fun `in the keys frame the voice panel fills it and the microphone sits in the middle`() {
        val panel = panelView()
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        // The keys' frame is taller than the voice content (the owner's phone: about twice).
        val frameHeight = panel.measuredHeight * 2
        val frame = FrameLayout(panel.context).apply {
            addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        frame.measure(
            View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(frameHeight, View.MeasureSpec.EXACTLY),
        )
        frame.layout(0, 0, 411, frameHeight)
        assertEquals("fills the keys' frame", frameHeight, panel.height)
        val mic = microphone(panel)
        assertTrue("microphone is laid out", mic.width > 0 && mic.height > 0)
        val y = centreY(mic, panel)
        val middle = frameHeight / 2
        assertTrue("microphone centre $y, frame middle $middle", kotlin.math.abs(y - middle) <= frameHeight / 8)
    }

    @Test
    fun `measured freely, as the voice keyboard does, it keeps its own height`() {
        val panel = panelView()
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val own = panel.measuredHeight
        assertTrue("has a height: $own", own > 0)
        val roomy = FrameLayout(panel.context).apply {
            addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        roomy.measure(
            View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(own * 3, View.MeasureSpec.AT_MOST),
        )
        assertEquals("no taller than its content when the parent allows more", own, panel.measuredHeight)
    }
}
