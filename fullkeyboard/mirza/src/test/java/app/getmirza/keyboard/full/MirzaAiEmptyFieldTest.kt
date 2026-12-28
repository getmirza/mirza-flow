package app.getmirza.keyboard.full

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A user, 20 Dec 2026: the AI row needs a text. In an empty field only «نویسنده» is offered, and a line says why. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w360dp-h640dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaAiEmptyFieldTest {
    private val line = "برای کارهای دیگر، یک متن اولیه بنویسید"

    private fun textViews(group: ViewGroup): List<TextView> = (0 until group.childCount).flatMap {
        when (val child = group.getChildAt(it)) {
            is TextView -> listOf(child)
            is ViewGroup -> textViews(child)
            else -> emptyList()
        }
    }

    private fun shown(bar: MirzaTopBar, text: String) =
        textViews(bar.view).any { it.text.toString() == text && it.visibility == View.VISIBLE && (it.parent as View).visibility == View.VISIBLE }

    @Test
    fun `an empty field offers only the writer and says why, a field with text offers all`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bar = MirzaTopBar(context, TopBarPalette.LIGHT, onToolbarAction = {}, onOverflowAction = {})
        val left = (bar.view.getChildAt(0) as ViewGroup).getChildAt(0) as ViewGroup
        left.getChildAt(MirzaToolbarSpec.DEFAULT_ACTIONS.indexOf(ToolbarAction.AI)).performClick()
        for (label in listOf("لحن", "ترجمه", "ویراستاری", "نویسنده")) assertTrue("«$label» with text", shown(bar, label))
        assertFalse("no line with text", shown(bar, line))

        bar.setFieldEmpty(true)
        assertTrue("the writer stays", shown(bar, "نویسنده"))
        for (label in listOf("لحن", "ترجمه", "ویراستاری")) assertFalse("«$label» hidden when empty", shown(bar, label))
        assertTrue("the line says why", shown(bar, line))

        bar.setFieldEmpty(false)
        for (label in listOf("لحن", "ترجمه", "ویراستاری", "نویسنده")) assertTrue("«$label» back", shown(bar, label))
        assertFalse("the line is gone", shown(bar, line))
    }
}
