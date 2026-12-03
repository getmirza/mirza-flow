package app.getmirza.keyboard.full

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * K3 (spec ص۹): with «مثل خودم» the tone choices are five. The real bar, measured with real text at 411, 360 and
 * 320 dp: every choice shows whole beside the close button (as MirzaAiRowWidthTest does for the four).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaToneBarWidthTest {
    private fun textViews(group: ViewGroup): List<TextView> = (0 until group.childCount).flatMap {
        when (val child = group.getChildAt(it)) {
            is TextView -> listOf(child)
            is ViewGroup -> textViews(child)
            else -> emptyList()
        }
    }

    @Test
    fun `K3-32 the four tones and «مثل خودم» show whole on a narrow phone`() {
        for (width in listOf(411, 360, 320)) {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val bar = MirzaTopBar(context, TopBarPalette.LIGHT, onToolbarAction = {}, onOverflowAction = {}, ownToneOffered = { true })
            val left = (bar.view.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
            left.getChildAt(MirzaToolbarSpec.DEFAULT_ACTIONS.indexOf(ToolbarAction.AI)).performClick()
            textViews(bar.view).single { it.text.toString() == "لحن" }.performClick()
            bar.view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(46, View.MeasureSpec.EXACTLY),
            )
            bar.view.layout(0, 0, width, 46)
            for (tone in MirzaRewrite.TONES + MirzaRewrite.OWN) {
                val chip = textViews(bar.view).single { it.text.toString() == tone.label && it.visibility == View.VISIBLE }
                val layout = chip.layout
                assertTrue("$width dp: «${tone.label}» not laid out", layout != null && chip.width > 0)
                assertTrue("$width dp: «${tone.label}» outside the bar", chip.right <= width && chip.left >= 0)
                for (line in 0 until layout.lineCount) assertEquals("$width dp: «${tone.label}» cut off", 0, layout.getEllipsisCount(line))
                assertTrue("$width dp: «${tone.label}» taller than the bar", layout.height <= chip.height)
            }
        }
    }
}
