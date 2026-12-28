package app.getmirza.keyboard.full

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.ServerActionState.Button
import app.getmirza.keyboard.full.ServerActionState.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Review finding (wave 1): the AI row's messages were checked by letter count only. Here the real top bar is measured
 * and laid out with real text measuring at 411 dp (the emulator), 360 dp (many phones) and 320 dp (the smallest
 * common width): every message of [ServerActionState] must show whole, in at most two lines, beside its button.
 * Found: at 360 dp «برای این کار وارد حساب میرزا شوید» was cut off beside «ورود»; at 320 dp four messages were.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w320dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaAiRowWidthTest {

    private fun textViews(group: ViewGroup): List<TextView> = (0 until group.childCount).flatMap {
        when (val child = group.getChildAt(it)) {
            is TextView -> listOf(child)
            is ViewGroup -> textViews(child)
            else -> emptyList()
        }
    }

    @Test
    fun `every server message shows whole beside its button on a narrow phone`() {
        for (width in listOf(411, 360, 320)) check(width)
    }

    private fun check(width: Int) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bar = MirzaTopBar(context, TopBarPalette.LIGHT, onToolbarAction = {}, onOverflowAction = {})
        val height = 46
        // Open the «میرزا» row: one of the bar's left buttons (more, emoji, clipboard, AI).
        val left = (bar.view.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        left.getChildAt(MirzaToolbarSpec.DEFAULT_ACTIONS.indexOf(ToolbarAction.AI)).performClick()
        for (outcome in Outcome.entries - Outcome.SUCCESS) {
            val message = ServerActionState.messageOf(outcome)
            val button = when (outcome) {
                Outcome.SIGNED_OUT, Outcome.SESSION_ENDED -> Button.SIGN_IN
                Outcome.RUNNING -> Button.CANCEL
                else -> Button.NONE
            }
            bar.setAiState(message, canRestore = false, button = button)
            bar.view.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
            )
            bar.view.layout(0, 0, width, height)
            val status = textViews(bar.view).single { it.text.toString() == message }
            val layout = status.layout
            assertTrue("$outcome: not laid out", layout != null && status.width > 0)
            assertTrue("$width dp, $outcome: «$message» in ${layout.lineCount} lines", layout.lineCount <= 2)
            for (line in 0 until layout.lineCount) {
                assertEquals("$width dp, $outcome: «$message» cut off in ${status.width} px", 0, layout.getEllipsisCount(line))
            }
            assertTrue("$width dp, $outcome: taller than the bar", layout.height <= status.height)
            if (button != Button.NONE) {
                val chip = textViews(bar.view).single { it.text.toString() == button.label }
                assertEquals(View.VISIBLE, chip.visibility)
                assertTrue("$outcome: «${button.label}» has room", chip.width > 0 && chip.layout.getEllipsisCount(0) == 0)
            }
        }
    }

    /** V4: the row's actions and the four tone choices show whole, with the close button, at 411, 360 and 320 dp. */
    @Test
    fun `the rewrite actions and the tone choices show whole on a narrow phone`() {
        for (width in listOf(411, 360, 320)) {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val bar = MirzaTopBar(context, TopBarPalette.LIGHT, onToolbarAction = {}, onOverflowAction = {})
            val left = (bar.view.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
            left.getChildAt(MirzaToolbarSpec.DEFAULT_ACTIONS.indexOf(ToolbarAction.AI)).performClick()
            fun laid() {
                bar.view.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(46, View.MeasureSpec.EXACTLY),
                )
                bar.view.layout(0, 0, width, 46)
            }
            fun whole(label: String) {
                val chip = textViews(bar.view).single { it.text.toString() == label && it.visibility == View.VISIBLE }
                val layout = chip.layout
                assertTrue("$width dp: «$label» not laid out", layout != null && chip.width > 0)
                assertTrue("$width dp: «$label» outside the bar", chip.right <= width && chip.left >= 0)
                for (line in 0 until layout.lineCount) assertEquals("$width dp: «$label» cut off", 0, layout.getEllipsisCount(line))
                assertTrue("$width dp: «$label» taller than the bar", layout.height <= chip.height)
            }
            laid()
            for (label in listOf("مرتب کن", "لحن", "ترجمه", "ویراستاری")) whole(label)
            textViews(bar.view).single { it.text.toString() == "لحن" }.performClick()
            laid()
            for (tone in MirzaRewrite.TONES) whole(tone.label)
        }
    }
}
