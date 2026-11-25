package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/** Spec ک۲: the clipboard sorts each item into a kind; Persian and Latin digits, Iranian phone, card and IBAN shapes. */
class MirzaClipClassifierTest {

    // A valid Iranian card number (Luhn) and IBAN (mod 97), made up for the test.
    private val card = "6037991123456786"
    private val iban = "IR820540102680020817909002"

    /** The digit shapes depend on an open field (B2); a keyboard service from another test class may have left its hook. */
    @Before
    fun noField() {
        MirzaClipVariants.digitHook = null
    }

    @Test
    fun `each text gets its kind`() {
        val table = listOf(
            // one-time codes
            "12345" to ClipKind.CODE,
            "۴۸۲۹۱۷" to ClipKind.CODE,
            "1234" to ClipKind.CODE,
            "کد تأیید شما: ۵۸۲۹۱۳\nبانک ملت" to ClipKind.CODE,
            "Your verification code is 739201" to ClipKind.CODE,
            "رمز پویا 81726354 برای خرید" to ClipKind.CODE,
            // phones
            "09121234567" to ClipKind.PHONE,
            "۰۹۱۲۱۲۳۴۵۶۷" to ClipKind.PHONE,
            "0912 123 4567" to ClipKind.PHONE,
            "+989121234567" to ClipKind.PHONE,
            "+98 912 123 4567" to ClipKind.PHONE,
            "00989121234567" to ClipKind.PHONE,
            "9121234567" to ClipKind.PHONE,
            "021-88776655" to ClipKind.PHONE,
            // cards (valid checksum), with and without separators, Persian digits
            card to ClipKind.CARD,
            "6037 9911 2345 6786" to ClipKind.CARD,
            "6037-9911-2345-6786" to ClipKind.CARD,
            "۶۰۳۷۹۹۱۱۲۳۴۵۶۷۸۶" to ClipKind.CARD,
            // IBAN (شبا)
            iban to ClipKind.IBAN,
            "IR82 0540 1026 8002 0817 9090 02" to ClipKind.IBAN,
            "ir820540102680020817909002" to ClipKind.IBAN,
            "IR۸۲۰۵۴۰۱۰۲۶۸۰۰۲۰۸۱۷۹۰۹۰۰۲" to ClipKind.IBAN,
            // web addresses and emails
            "https://getmirza.app/fa" to ClipKind.URL,
            "www.example.com" to ClipKind.URL,
            "digikala.com/product/123" to ClipKind.URL,
            "ali.rezaei@example.ir" to ClipKind.EMAIL,
            // plain text
            "سلام، فردا ساعت ۱۰ می‌بینمت" to ClipKind.TEXT,
            "6037991123456788" to ClipKind.TEXT, // 16 digits, wrong checksum
            "IR820540102680020817909003" to ClipKind.TEXT, // IBAN, wrong checksum
            "123" to ClipKind.TEXT,
            "1234567890123" to ClipKind.TEXT,
            "see https://a.com and more" to ClipKind.TEXT,
            "" to ClipKind.TEXT,
            "   " to ClipKind.TEXT,
        )
        for ((text, kind) in table) assertEquals("«$text»", kind, MirzaClipClassifier.classify(text))
    }

    @Test
    fun `smart paste offers the other shapes`() {
        fun texts(t: String, formatted: Boolean = false) = MirzaClipVariants.of(t, MirzaClipClassifier.classify(t), formatted).map { it.text }

        assertEquals(listOf("6037991123456786", "6037 9911 2345 6786"), texts("6037-9911-2345-6786"))
        assertEquals(listOf("6037991123456786", "6037 9911 2345 6786"), texts("۶۰۳۷۹۹۱۱۲۳۴۵۶۷۸۶"))
        assertEquals(listOf("09121234567", "+989121234567"), texts("+98 912 123 4567"))
        assertEquals(listOf("09121234567", "+989121234567"), texts("9121234567"))
        assertEquals(listOf("02188776655", "+982188776655"), texts("021-88776655"))
        assertEquals(listOf(iban, "IR82 0540 1026 8002 0817 9090 02"), texts("ir82 0540 1026 8002 0817 9090 02"))
        // A code inside a message: the code alone.
        assertEquals(listOf("582913"), texts("کد تأیید شما: ۵۸۲۹۱۳\nبانک ملت"))
        // A code alone has nothing else to offer.
        assertEquals(emptyList<String>(), texts("482917"))
        // Formatted text: «متن ساده» with the spaces tidied; plain text that is already plain: nothing.
        assertEquals(listOf("سلام دنیا\nخط دوم"), texts("  سلام   دنیا \n خط دوم ", formatted = true))
        assertEquals(emptyList<String>(), texts("سلام دنیا"))
        // Variants that equal the item itself are not offered twice.
        assertEquals(listOf("6037 9911 2345 6786"), texts(card).filter { it != card })
    }

    @Test
    fun `variant labels are short persian`() {
        val labels = MirzaClipVariants.of("+98 912 123 4567", ClipKind.PHONE, false).map { it.label }
        assertEquals(listOf("با ۰۹", "با ۹۸+"), labels)
    }
}
