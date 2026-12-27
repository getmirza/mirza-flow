package app.getmirza.qalam

import org.junit.Assert.*
import org.junit.Test

class NumberedLinesTest {
    @Test
    fun persianNumbersBecomeListItems() {
        assertEquals("1. یک\n2. دو\n3. سه", NumberedLines.asLists("۱. یک\n۲- دو\n٣) سه"))
        assertEquals("متن\n1. یک\n   - ریز\n2. دو", NumberedLines.asLists("متن\n۱. یک\n   - ریز\n۲. دو"))
    }

    @Test
    fun aListThatGoesOnUnderAParagraphGetsItsOwnBlock() {
        assertEquals("متن\n\n3. سه", NumberedLines.asLists("متن\n۳. سه"))
    }

    @Test
    fun aNumberOutOfTurnIsKept() {
        assertEquals("1. یک\n2. دو\n\n12) آخر\n13) بعد", NumberedLines.asLists("۱. یک\n۲. دو\n۱۲. آخر\n۱۳. بعد"))
        assertEquals("1. a\n1. b\n1. c", NumberedLines.asLists("1. a\n1. b\n1. c"))
        assertEquals("1. a\n   1. x\n   2. y\n2. b\n   1. z", NumberedLines.asLists("1. a\n   1. x\n   2. y\n2. b\n   1. z"))
    }

    @Test
    fun aSecondListStartsAtOneAgain() {
        assertEquals("1. a\n2. b\n\n1) c\n2) d", NumberedLines.asLists("۱. a\n۲. b\n\n۱. c\n۲. d"))
        assertEquals("1. a\n2. b\n**ج**\n1) c\n2) d", NumberedLines.asLists("۱. a\n۲. b\n**ج**\n۱. c\n۲. d"))
    }

    @Test
    fun otherNumbersStay() {
        for (same in listOf("۱۴۰۵. سال بعد", "۵ - ۶ نفر", "۲۰- ۳۰ درصد", "۱۲.۵ درصد", "۲. ", "- ۳ نفر", "```\n۱. کد\n```", "| ۱. | ۲. |")) {
            assertEquals(same, NumberedLines.asLists(same))
        }
    }

    @Test
    fun narrowColumnsKeepTheirWidth() {
        assertArrayEquals(intArrayOf(80, 100, 120), ReadingTables.share(intArrayOf(80, 100, 900), 300))
        assertEquals(300, ReadingTables.share(intArrayOf(50, 100), 300).sum())
    }
}
