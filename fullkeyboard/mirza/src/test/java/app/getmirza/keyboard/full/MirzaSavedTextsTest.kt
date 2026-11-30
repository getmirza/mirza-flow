package app.getmirza.keyboard.full

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec پ۱۲ (B5): saved texts, their shortcut, masking of IBAN and card numbers, and the Jalali date of «امروز». */
class MirzaSavedTextsTest {
    /** Made-up numbers with valid check digits; not anyone's account. */
    private val iban = "IR050170000000123456789012"
    private val card = "6037990000001236"

    @Test
    fun `known days have their jalali date`() {
        assertEquals(MirzaJalali.Date(1405, 9, 5), MirzaJalali.fromGregorian(2026, 11, 26))
        assertEquals(MirzaJalali.Date(1404, 1, 1), MirzaJalali.fromGregorian(2025, 3, 21))
        assertEquals("leap year 1403 ends on the 30th of Esfand", MirzaJalali.Date(1403, 12, 30), MirzaJalali.fromGregorian(2025, 3, 20))
        assertEquals(MirzaJalali.Date(1403, 1, 1), MirzaJalali.fromGregorian(2024, 3, 20))
        assertEquals(MirzaJalali.Date(1400, 1, 1), MirzaJalali.fromGregorian(2021, 3, 21))
        assertEquals(MirzaJalali.Date(1399, 10, 11), MirzaJalali.fromGregorian(2020, 12, 31))
        // Nowruz after a common year (review of #85, finding 8): 1404 has 29 days in Esfand.
        assertEquals(MirzaJalali.Date(1404, 12, 29), MirzaJalali.fromGregorian(2026, 3, 20))
        assertEquals(MirzaJalali.Date(1405, 1, 1), MirzaJalali.fromGregorian(2026, 3, 21))
        val d = MirzaJalali.fromGregorian(2026, 11, 26)
        assertEquals("۵ آذر ۱۴۰۵", MirzaJalali.long(d))
        assertEquals("۱۴۰۵/۰۹/۰۵", MirzaJalali.numeric(d))
    }

    @Test
    fun `«امروز» offers the date and a saved shortcut its text, other words nothing`() {
        val texts = MirzaSavedTexts { LocalDate.of(2026, 11, 26) }
        assertEquals(listOf("۵ آذر ۱۴۰۵", "۱۴۰۵/۰۹/۰۵"), texts.offers("امروز").map { it.text })
        assertTrue(texts.offers("سلام").isEmpty())
        assertEquals(MirzaSavedTexts.Added.OK, texts.add("آدرس", "تهران، خیابان آزادی، پلاک ۱۰"))
        val offer = texts.offers("آدرس").single()
        assertEquals("تهران، خیابان آزادی، پلاک ۱۰", offer.text)
        assertEquals("a long text is cut in the bar", "تهران، خیابان آزا…", offer.label)
        assertEquals(MirzaSavedTexts.Added.OK, texts.add("Adr", "Azadi St. 10"))
        assertEquals("no case", "Azadi St. 10", texts.offers("adr").single().text)
        assertTrue("a prefix does not match", texts.offers("آدر").isEmpty())
    }

    @Test
    fun `an iban or a card number is masked in the bar and marked sensitive`() {
        val texts = MirzaSavedTexts()
        texts.add("شبا", iban)
        texts.add("کارت", card.chunked(4).joinToString("-"))
        texts.add("حساب", "شبای من: " + Digits.toPersian(iban.drop(2)).let { "IR$it" })
        for (word in listOf("شبا", "کارت", "حساب")) {
            val o = texts.offers(word).single()
            assertTrue("$word sensitive", o.sensitive)
            assertTrue("$word masked: ${o.label}", o.label.startsWith("••••") && o.label.length == 8)
        }
        assertFalse("a phone number is not", MirzaSavedTexts.isSensitive("09121234567"))
        assertFalse("16 digits failing the card check are not", MirzaSavedTexts.isSensitive("1234567812345678"))
    }

    @Test
    fun `the list survives encoding, drops bad lines, caps its size and rejects bad entries`() {
        val texts = MirzaSavedTexts()
        var writes = 0
        texts.onChanged = { writes++ }
        texts.add("a", "line one\nline\ttwo \\ end")
        texts.add("b", "x")
        assertEquals("a shortcut has no spaces", MirzaSavedTexts.Added.INVALID, texts.add("a b", "x"))
        assertEquals("no empty text", MirzaSavedTexts.Added.INVALID, texts.add("c", "  "))
        assertEquals(2, writes)
        val copy = MirzaSavedTexts().apply { load(texts.encode() + "\nbroken\n\tno shortcut") }
        assertEquals(texts.all, copy.all)
        copy.remove(copy.all.first())
        assertEquals(listOf("b"), copy.all.map { it.shortcut })
        texts.clear()
        for (i in 1..MirzaSavedTexts.MAX) assertEquals(MirzaSavedTexts.Added.OK, texts.add("s$i", "t$i"))
        // Review of #85, finding 4: a full list refuses, never drops the oldest.
        assertEquals(MirzaSavedTexts.Added.FULL, texts.add("new", "x"))
        assertEquals(MirzaSavedTexts.MAX, texts.all.size)
        assertEquals("s1", texts.all.first().shortcut)
        assertEquals("the same text again is not a new one", MirzaSavedTexts.Added.OK, texts.add("s1", "t1"))
        texts.clear()
        assertTrue(texts.isEmpty)
    }

    @Test
    fun `KS-9 a text added before the saved list is read keeps both`() {
        val texts = MirzaSavedTexts()
        assertEquals(MirzaSavedTexts.Added.OK, texts.add("ادرس", "تهران، ولیعصر"))
        texts.load("ایبان\tIR050170000000123456789012")
        assertEquals(listOf("ایبان", "ادرس"), texts.all.map { it.shortcut })
        assertEquals("the added text is still offered", 1, texts.offers("ادرس").size)
    }
}
