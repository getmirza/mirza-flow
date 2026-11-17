package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

class RecentDictationsTest {
    @Test fun `newest first, no blanks, a repeat moves to the top, at most ten`() {
        var list = emptyList<String>()
        list = RecentDictations.push(list, " سلام ")
        list = RecentDictations.push(list, "   ")
        list = RecentDictations.push(list, "دوم")
        list = RecentDictations.push(list, "سلام")
        assertEquals(listOf("سلام", "دوم"), list)
        repeat(15) { list = RecentDictations.push(list, "متن $it") }
        assertEquals(RecentDictations.MAX, list.size)
        assertEquals("متن 14", list.first())
    }

    @Test fun `password, PIN and incognito fields are private, ordinary text is not`() {
        val text = android.text.InputType.TYPE_CLASS_TEXT
        val number = android.text.InputType.TYPE_CLASS_NUMBER
        org.junit.Assert.assertTrue(RecentDictations.isPrivateField(text or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD, 0))
        org.junit.Assert.assertTrue(RecentDictations.isPrivateField(text or android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD, 0))
        org.junit.Assert.assertTrue(RecentDictations.isPrivateField(text or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, 0))
        org.junit.Assert.assertTrue(RecentDictations.isPrivateField(number or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD, 0))
        org.junit.Assert.assertTrue(RecentDictations.isPrivateField(text, android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING))
        org.junit.Assert.assertFalse(RecentDictations.isPrivateField(text or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE, android.view.inputmethod.EditorInfo.IME_ACTION_SEND))
        org.junit.Assert.assertFalse(RecentDictations.isPrivateField(number, 0))
    }
}
