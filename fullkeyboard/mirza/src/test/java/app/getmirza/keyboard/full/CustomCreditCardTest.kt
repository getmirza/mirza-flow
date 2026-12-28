package app.getmirza.keyboard.full

import app.getmirza.keyboard.CustomCreditCard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomCreditCardTest {
    @Test fun `minutes in any digits are read`() {
        assertEquals(300, CustomCreditCard.parse("300"))
        assertEquals(300, CustomCreditCard.parse("۳۰۰"))
        assertEquals(300, CustomCreditCard.parse("٣٠٠"))
        assertEquals(1200, CustomCreditCard.parse("1,200"))
    }

    @Test fun `minutes outside the shop's range are refused`() {
        assertNull(CustomCreditCard.parse("29"))
        assertNull(CustomCreditCard.parse("6001"))
        assertNull(CustomCreditCard.parse(""))
        assertNull(CustomCreditCard.parse("abc"))
        assertEquals(30, CustomCreditCard.parse("30"))
        assertEquals(6000, CustomCreditCard.parse("6000"))
    }

    @Test fun `the range is the shop's`() {
        assertEquals(30, CustomCreditCard.MIN)
        assertEquals(6000, CustomCreditCard.MAX)
    }
}
