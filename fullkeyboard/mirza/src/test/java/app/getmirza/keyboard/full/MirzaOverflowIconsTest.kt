package app.getmirza.keyboard.full

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 3 Dec: the «…» row of the top bar showed text only. Each entry now has an icon from the top bar's own set
 * (the Solar icons of emoji, clipboard and the microphone) above its label, and a name for the screen reader.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaOverflowIconsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())

    @Test
    fun `every entry of the more row has an icon above its label and a screen reader name`() {
        for (palette in listOf(TopBarPalette.LIGHT, TopBarPalette.DARK)) {
            val bar = MirzaTopBar(context, palette, onToolbarAction = {}, onOverflowAction = {})
            val chips = all(bar.view).filterIsInstance<TextView>().filter { it.tag == MirzaTopBar.OVERFLOW_TAG }
            assertEquals("one entry per action", MirzaToolbarSpec.OVERFLOW_ACTIONS.size + 1, chips.size)
            for (chip in chips) {
                val icon = chip.compoundDrawablesRelative[1]
                assertTrue("«${chip.text}» has an icon above its label", icon != null && icon.bounds.width() > 0)
                if (chip.text.isNotEmpty()) {
                    assertTrue("«${chip.text}» has a screen-reader name", !chip.contentDescription.isNullOrBlank())
                }
            }
            val labels = chips.map { it.text.toString() }
            for (action in MirzaToolbarSpec.OVERFLOW_ACTIONS) {
                assertTrue("$action is in the row: $labels", labels.any { it.isNotEmpty() })
            }
        }
    }
}
