package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

/** Trello «نقطه و ویرگول زائد دیکته», 21 Dec 2026. Every text here is made up. */
class DictationMarksTest {
    private fun tidy(text: String) = DictationMarks.tidy(text).text

    @Test
    fun `a mark doubled where two pieces of the recogniser meet is written once`() {
        assertEquals("سلام، خوبی", tidy("سلام،، خوبی"))
        assertEquals("سلام. خوبی", tidy("سلام.. خوبی"))
        assertEquals("رفتی؟", tidy("رفتی؟؟"))
        assertEquals("hello, there", tidy("hello,, there"))
    }

    @Test
    fun `a mark with a space and another mark after it is one mark`() {
        assertEquals("فردا میام. بعد", tidy("فردا میام. . بعد"))
        assertEquals("فردا میام، بعد", tidy("فردا میام، ، بعد"))
        assertEquals("the stop of the sentence stays, the comma of the pause goes", "فردا میام. بعد", tidy("فردا میام، . بعد"))
        assertEquals("فردا میام. بعد", tidy("فردا میام.، بعد"))
        assertEquals("the question stays, the stop of the pause goes", "میای؟ بگو", tidy("میای؟. بگو"))
        assertEquals("میای؟ بگو", tidy("میای. ؟ بگو"))
    }

    @Test
    fun `a mark the recogniser put before the first word is not written`() {
        assertEquals("سلام دنیا.", tidy(". سلام دنیا."))
        assertEquals("سلام دنیا", tidy("، سلام دنیا"))
        assertEquals("سلام", tidy(".، سلام"))
    }

    @Test
    fun `one mark between words and at the end stays, whoever put it`() {
        for (text in listOf("سلام، خوبی؟", "فردا میام.", "عالی بود!", "Hello, world.", "نه. بله.", "Ref AB١٢, علي?")) {
            assertEquals(text, tidy(text))
        }
    }

    @Test
    fun `numbers, addresses, short forms, three dots, quotes and brackets stay as they are`() {
        val literal = listOf(
            "قیمت ۳.۵ میلیون و 1,000 تومان",
            "نسخه‌ی 1.2.8 ساعت ۱۰:۳۰",
            "برو به getmirza.app/blog?x=1.",
            "نامه به a.b@example.com رسید.",
            "e.g., this and etc., that",
            "U.S.A. is far.",
            "خب... بعدش چی؟",
            "خب… بعدش",
            "واقعا؟...",
            "چی؟!",
            "گفت: «سلام.» و رفت.",
            "(مثل این.)، بعد",
            "«تمام شد.».",
            "فایل .env و .net",
        )
        for (text in literal) assertEquals(text, tidy(text))
    }

    @Test
    fun `a dictation that is only marks stays as it is`() {
        assertEquals(".", tidy("."))
        assertEquals("؟!", tidy("؟!"))
        assertEquals("", tidy(""))
    }

    @Test
    fun `lines stay apart, and a second pass changes nothing`() {
        assertEquals("خط یک.\n، خط دو", tidy("خط یک.\n، خط دو"))
        for (text in listOf("سلام،، خوبی.. . بعد؟.", ". سلام،.", "خب... بعدش،، چی")) {
            assertEquals(tidy(text), tidy(tidy(text)))
        }
    }

    @Test
    fun `the count is of marks taken out, never the text`() {
        assertEquals(0, DictationMarks.tidy("سلام، خوبی؟").removed)
        assertEquals(1, DictationMarks.tidy("سلام،، خوبی").removed)
        assertEquals(3, DictationMarks.tidy(". سلام،، خوبی. . بعد").removed)
    }
}
