package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec ع۳–ع۵ (B2): the digit converter. Persian, Arabic-Indic and Latin digits; «٫» and «٬»; nothing else changes. */
class MirzaDigitsTest {

    @Test
    fun `digits of every shape convert both ways and nothing else changes`() {
        val table = listOf(
            // text, to Latin, to Persian
            Triple("۰۹۱۲۳۴۵۶۷۸۹", "09123456789", "۰۹۱۲۳۴۵۶۷۸۹"),
            Triple("09123456789", "09123456789", "۰۹۱۲۳۴۵۶۷۸۹"),
            Triple("٠١٢٣٤٥٦٧٨٩", "0123456789", "۰۱۲۳۴۵۶۷۸۹"),
            Triple("۱۲٬۵۰۰ تومان", "12,500 تومان", "۱۲٬۵۰۰ تومان"),
            Triple("3.75", "3.75", "۳٫۷۵"),
            Triple("۳٫۷۵", "3.75", "۳٫۷۵"),
            Triple("1,234,567.5", "1,234,567.5", "۱٬۲۳۴٬۵۶۷٫۵"),
            // A "." or "," that is not between two digits is punctuation: never touched.
            Triple("سلام, خوبی. ۵ تا", "سلام, خوبی. 5 تا", "سلام, خوبی. ۵ تا"),
            Triple("www.site.ir/page2", "www.site.ir/page2", "www.site.ir/page۲"),
            Triple("کد: ۴۸۲۹, ok.", "کد: 4829, ok.", "کد: ۴۸۲۹, ok."),
            // Persian digits with a Latin dot (often typed so): one number, one shape.
            Triple("۱.۵", "1.5", "۱٫۵"),
            // Text without digits is returned as it is.
            Triple("سلام دنیا، hello!", "سلام دنیا، hello!", "سلام دنیا، hello!"),
            Triple("", "", ""),
            // Half-space, Arabic letters, emoji and other marks are untouched.
            Triple("می‌روم ۲ بار 😀 «۳»", "می‌روم 2 بار 😀 «3»", "می‌روم ۲ بار 😀 «۳»"),
        )
        for ((text, latin, persian) in table) {
            assertEquals("to Latin: $text", latin, Digits.toLatin(text))
            assertEquals("to Persian: $text", persian, Digits.toPersian(text))
            assertEquals("same length: $text", text.length, Digits.toLatin(text).length)
            assertEquals("same length: $text", text.length, Digits.toPersian(text).length)
        }
    }

    @Test
    fun `a text in one shape round-trips exactly`() {
        val latin = listOf("09123456789", "12,500", "3.75", "1,234,567.5", "a,b. c 1, 2", "+98 912 123 4567", "1402/09/04 12:30", "hello")
        for (t in latin) assertEquals(t, Digits.toLatin(Digits.toPersian(t)))
        val persian = listOf("۰۹۱۲۳۴۵۶۷۸۹", "۱۲٬۵۰۰", "۳٫۷۵", "ساعت ۱۲:۳۰، ۱۴۰۲/۰۹/۰۴", "سلام, خوبی. ۵ تا", "سلام")
        for (t in persian) assertEquals(t, Digits.toPersian(Digits.toLatin(t)))
    }

    @Test
    fun `which texts need converting for a shape`() {
        assertTrue(Digits.needsConversion("۰۹۱۲", DigitShape.LATIN))
        assertFalse(Digits.needsConversion("0912", DigitShape.LATIN))
        assertTrue(Digits.needsConversion("0912", DigitShape.PERSIAN))
        assertFalse(Digits.needsConversion("۰۹۱۲", DigitShape.PERSIAN))
        // ع۵: Arabic-Indic digits are not Persian digits; pasted into Persian text they are offered as Persian.
        assertTrue(Digits.needsConversion("٤٥٦", DigitShape.PERSIAN))
        assertTrue(Digits.needsConversion("٤٥٦", DigitShape.LATIN))
        assertFalse(Digits.needsConversion("سلام", DigitShape.LATIN))
        assertEquals(DigitShape.LATIN, Digits.toggleTarget("قیمت ۱۲٬۵۰۰"))
        assertEquals(DigitShape.LATIN, Digits.toggleTarget("٤٥٦ and 7"))
        assertEquals(DigitShape.PERSIAN, Digits.toggleTarget("price 12,500"))
        assertNull(Digits.toggleTarget("بدون عدد"))
    }

    @Test
    fun `paste choices put the field's shape first, then the text as copied, with plain labels`() {
        val choices = Digits.pasteChoices("۰۹۱۲۳۴۵۶۷۸۹", DigitShape.LATIN)
        assertEquals(listOf("09123456789", "۰۹۱۲۳۴۵۶۷۸۹"), choices.map { it.text })
        assertEquals(listOf("0912…", "۰۹۱۲…"), choices.map { it.label })
        val reverse = Digits.pasteChoices("6037991123456786", DigitShape.PERSIAN)
        assertEquals(listOf("۶۰۳۷۹۹۱۱۲۳۴۵۶۷۸۶", "6037991123456786"), reverse.map { it.text })
        // ع۵: Arabic-Indic into Persian text: Persian first, the original kept.
        assertEquals(listOf("۴۵۶", "٤٥٦"), Digits.pasteChoices("٤٥٦", DigitShape.PERSIAN).map { it.text })
        // A number with its marks is offered too (owner, 4 Dec: digits, spaces, «+» and signs only).
        assertEquals(listOf("+98 912 345 6789", "+۹۸ ۹۱۲ ۳۴۵ ۶۷۸۹"), Digits.pasteChoices("+۹۸ ۹۱۲ ۳۴۵ ۶۷۸۹", DigitShape.LATIN).map { it.text })
        assertEquals(listOf("12,500.75", "۱۲٬۵۰۰٫۷۵"), Digits.pasteChoices("۱۲٬۵۰۰٫۷۵", DigitShape.LATIN).map { it.text })
        assertEquals(listOf("۱۴۰۵/۰۹/۱۳ - ۲۱:۳۰", "1405/09/13 - 21:30"), Digits.pasteChoices("1405/09/13 - 21:30", DigitShape.PERSIAN).map { it.text })
        // A number wrapped in invisible direction marks or with no-break spaces (contacts, messengers) is still a number.
        assertEquals("\u202a+98 912 345 6789\u202c", Digits.pasteChoices("\u202a+۹۸ ۹۱۲ ۳۴۵ ۶۷۸۹\u202c", DigitShape.LATIN).first().text)
        assertEquals("12\u00a0500", Digits.pasteChoices("۱۲\u00a0۵۰۰", DigitShape.LATIN).first().text)
        // Owner, 4 Dec: a copied text with words in it is pasted as it is; no digit choice.
        assertTrue(Digits.pasteChoices("ساعت ۵", DigitShape.LATIN).isEmpty())
        assertTrue(Digits.pasteChoices("کد تأیید شما ۱۲۳۴۵ است", DigitShape.LATIN).isEmpty())
        assertTrue(Digits.pasteChoices("Order 12345", DigitShape.PERSIAN).isEmpty())
        // Nothing to offer: already in the field's shape, no digits, or the field wants no shape (a password field).
        assertTrue(Digits.pasteChoices("09123456789", DigitShape.LATIN).isEmpty())
        assertTrue(Digits.pasteChoices("سلام", DigitShape.LATIN).isEmpty())
        assertTrue(Digits.pasteChoices("۰۹۱۲۳۴۵۶۷۸۹", null).isEmpty())
    }
}
