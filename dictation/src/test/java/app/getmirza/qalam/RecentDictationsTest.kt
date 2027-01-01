package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentDictationsTest {
    @Test
    fun `the better text takes the place of the phone's first one`() {
        var list = RecentDictations.pushItem(emptyList(), "سلم دنیا")
        list = RecentDictations.pushItem(list, "سلام دنیا", "سلام دنیا", instead = "سلم دنیا") // the server's words
        list = RecentDictations.pushItem(list, "سلام، دنیا.", "سلام دنیا", instead = "سلم دنیا") // tidied
        assertEquals(listOf(RecentDictations.Item("سلام، دنیا.", "سلام دنیا")), list)
    }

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

    // P0 review 1, finding 2: a dictation is one item, its raw words with it, so the raw copies do not push each other out.
    @Test fun `the written text and its raw words are one item - six later dictations leave a long raw text in the list`() {
        var list = emptyList<RecentDictations.Item>()
        list = RecentDictations.pushItem(list, "متن خام بلند") // heard, before cleanup
        list = RecentDictations.pushItem(list, "متن پاک‌نویس بلند.", "متن خام بلند") // then written
        assertEquals(listOf(RecentDictations.Item("متن پاک‌نویس بلند.", "متن خام بلند")), list)
        for (n in 1..6) {
            list = RecentDictations.pushItem(list, "خام $n")
            list = RecentDictations.pushItem(list, "پاک $n.", "خام $n")
        }
        assertEquals(7, list.size)
        assertTrue("متن خام بلند" in RecentDictations.texts(list))
        assertEquals(listOf("پاک 6.", "خام 6", "پاک 5."), RecentDictations.texts(list).take(3))
    }

    @Test fun `raw text written as it is stays one item with one text, and a cancelled dictation keeps its raw words`() {
        var list = RecentDictations.pushItem(emptyList(), "خام")
        list = RecentDictations.pushItem(list, "خام", "خام") // the cleanup answer was dropped: the raw text was written
        assertEquals(listOf("خام"), RecentDictations.texts(list))
        list = RecentDictations.pushItem(list, "لغوشده") // heard only
        repeat(RecentDictations.MAX - 1) { list = RecentDictations.pushItem(list, "پاک $it.", "خام $it") }
        assertEquals(RecentDictations.MAX, list.size)
        assertTrue("لغوشده" in RecentDictations.texts(list))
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
