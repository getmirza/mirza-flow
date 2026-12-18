package app.getmirza.keyboard.full

import android.app.Application
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.dictation.R as DictR
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Card 108 (feedback, 23 Azar 1405): the button back to the keys had a different sign on each page («اب» on the emoji
 * page, «کیبورد» on the edit page, «صفحه‌کلید» on the Iranian texts, the keyboard icon on the clipboard). Every page now
 * has the clipboard's keyboard icon, and a tap on it goes back to the keys.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "w411dp-h891dp-mdpi")
class MirzaBackToKeysSignTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    private fun check(page: String, root: View, taps: () -> Int) {
        val back = views(root).filter { it.tag == MirzaKeysButton.TAG }
        assertEquals("$page: one way back to the keys", 1, back.size)
        val icon = back.single() as ImageView
        assertEquals("$page: the keyboard icon", DictR.drawable.sol_keyboard, shadowOf(icon.drawable).createdFromResId)
        val texts = views(root).filterIsInstance<TextView>().map { it.text.toString() }
        for (old in listOf("اب", "کیبورد", MirzaIranianTextsPanel.KEYS)) assertFalse("$page: the old word «$old» is gone", old in texts)
        icon.performClick()
        assertEquals("$page: the tap goes back to the keys", 1, taps())
    }

    @Test
    fun `every page shows the same keyboard icon to go back to the keys`() {
        var emoji = 0
        check("emoji", MirzaEmojiPanel(context, TopBarPalette.LIGHT, onEmoji = {}, onDelete = {}, onKeys = { emoji++ }).view) { emoji }
        var edit = 0
        check("edit", MirzaEditPanel(context, TopBarPalette.LIGHT, onAction = {}, onKeys = { edit++ }).view) { edit }
        var iranian = 0
        check("iranian texts", MirzaIranianTextsPanel(context, TopBarPalette.LIGHT, onPick = {}, onKeys = { iranian++ }).view) { iranian }
    }
}
