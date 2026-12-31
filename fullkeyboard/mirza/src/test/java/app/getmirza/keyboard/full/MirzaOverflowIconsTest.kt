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
import app.getmirza.qalam.tr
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
            // Upright, floating is not offered (it is for sideways only).
            val offered = MirzaToolbarSpec.OVERFLOW_ACTIONS - OverflowAction.FLOATING
            assertEquals("one entry per action", offered.size + 1, chips.size)
            for (chip in chips) {
                val icon = chip.compoundDrawablesRelative[1]
                assertTrue("«${chip.text}» has an icon above its label", icon != null && icon.bounds.width() > 0)
                if (chip.text.isNotEmpty()) {
                    assertTrue("«${chip.text}» has a screen-reader name", !chip.contentDescription.isNullOrBlank())
                }
            }
            val labels = chips.map { it.text.toString() }
            val expected = mapOf(
                OverflowAction.ONE_HANDED to tr("یک‌دستی", "1-hand"), OverflowAction.UNDO to tr("برگرد", "Undo"),
                OverflowAction.REDO to tr("دوباره", "Redo"), OverflowAction.INCOGNITO to tr("خصوصی", "Private"),
                OverflowAction.TEXT_SELECT to tr("انتخاب", "Select"), OverflowAction.CODE_PAGE to tr("کد", "Code"),
                OverflowAction.IRANIAN_TEXTS to tr("شعر و پیام", "Verses"), OverflowAction.SETTINGS to tr("تنظیمات", "Settings"),
                OverflowAction.REPORT_PROBLEM to tr("گزارش", "Report"), OverflowAction.WHATS_NEW to tr("تازه‌ها", "New"),
            )
            for (action in offered) {
                assertTrue("$action is in the row with its label: $labels", expected.getValue(action) in labels)
            }
            // The icons differ (undo and redo share one, drawn mirrored): no entry is a copy of another's look.
            val undo = chips.first { it.text.toString() == expected.getValue(OverflowAction.UNDO) }.compoundDrawablesRelative[1]!!
            val redo = chips.first { it.text.toString() == expected.getValue(OverflowAction.REDO) }.compoundDrawablesRelative[1]!!
            assertTrue("redo is the undo icon drawn mirrored", redo is android.graphics.drawable.DrawableWrapper && undo !is android.graphics.drawable.DrawableWrapper)
            // Each icon is tinted with the bar's icon colour, the digit entry with the accent.
            for (chip in chips) {
                val tint = chip.compoundDrawableTintList?.defaultColor
                val want = if (chip.text.isEmpty()) palette.accent else palette.icon
                assertEquals("«${chip.text}» icon colour", want, tint)
            }
        }
    }
}
