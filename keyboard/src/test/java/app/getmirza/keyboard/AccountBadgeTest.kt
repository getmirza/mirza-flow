package app.getmirza.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AccountBadgeTest {
    @Test fun firstLetterOfAPersianName() = assertEquals("م", AccountBadge.initial("  مهدی کیانی"))
    @Test fun firstLetterOfALatinName() = assertEquals("A", AccountBadge.initial("Ali"))
    @Test fun skipsLeadingSymbolsAndDigits() = assertEquals("S", AccountBadge.initial("@ 12 Sara"))
    @Test fun noNameNoLetter() = assertNull(AccountBadge.initial("   "))
}
