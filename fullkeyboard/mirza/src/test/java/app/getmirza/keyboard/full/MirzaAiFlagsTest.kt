package app.getmirza.keyboard.full

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.RemoteFlags
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The server may switch each option of the «میرزا» row off on its own (owner, 21 Dec 2026), with no new version. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaAiFlagsTest {
    @After fun reset() { RemoteFlags.values = emptyMap() }

    private fun textViews(group: ViewGroup): List<TextView> = (0 until group.childCount).flatMap {
        when (val child = group.getChildAt(it)) {
            is TextView -> listOf(child)
            is ViewGroup -> textViews(child)
            else -> emptyList()
        }
    }

    private fun shownLabels(off: Map<String, Boolean>): Set<String> {
        RemoteFlags.values = off
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bar = MirzaTopBar(context, TopBarPalette.LIGHT, onToolbarAction = {}, onOverflowAction = {})
        val left = (bar.view.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        left.getChildAt(MirzaToolbarSpec.DEFAULT_ACTIONS.indexOf(ToolbarAction.AI)).performClick()
        return textViews(bar.view).filter { it.visibility == View.VISIBLE && (it.parent as View).visibility == View.VISIBLE }
            .map { it.text.toString() }.toSet()
    }

    @Test fun `all four options show when the server says nothing`() {
        val shown = shownLabels(emptyMap())
        for (label in listOf("لحن", "ترجمه", "ویراستاری", "نویسنده")) assertTrue(label, label in shown)
    }

    @Test fun `each switch hides only its own option`() {
        val by = mapOf("ai_tone" to "لحن", "ai_translate" to "ترجمه", "ai_proofread" to "ویراستاری", "ai_writer" to "نویسنده")
        for ((key, label) in by) {
            val shown = shownLabels(mapOf(key to false))
            assertFalse("$key hides $label", label in shown)
            for ((other, otherLabel) in by) if (other != key) assertTrue("$key keeps $otherLabel", otherLabel in shown)
        }
    }

    @Test fun `the new keys are in the list the signed document may name`() {
        for (key in listOf("ai_tone", "ai_translate", "ai_proofread", "ai_writer")) assertTrue(key, RemoteFlags.ALL.any { it.key == key })
    }
}
