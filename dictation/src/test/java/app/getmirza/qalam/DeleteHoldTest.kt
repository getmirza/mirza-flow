package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteHoldTest {
    @Test fun startsWithCharactersThatSpeedUp() {
        val hold = DeleteHold()
        val steps = List(DeleteHold.CHAR_LIMIT) { hold.next() }
        assertTrue(steps.all { it.unit == DeleteHold.Unit.CHAR })
        assertTrue("the pace must grow", steps.first().delayMs > steps.last().delayMs)
    }

    @Test fun thenGoesWordByWordAndSpeedsUp() {
        val hold = DeleteHold()
        repeat(DeleteHold.CHAR_LIMIT) { hold.next() }
        val words = List(10) { hold.next() }
        assertTrue(words.all { it.unit == DeleteHold.Unit.WORD })
        assertTrue(words.first().delayMs > words.last().delayMs)
        // a word step is slower than a character step, but removes many characters
        assertTrue(words.last().delayMs > 40)
    }

    @Test fun anewPressStartsAgainWithCharacters() {
        val a = DeleteHold(); repeat(40) { a.next() }
        assertEquals(DeleteHold.Unit.CHAR, DeleteHold().next().unit)
    }

    @Test fun wordLengthTakesTheWordBeforeTheCursor() {
        assertEquals(4, DeleteHold.wordLength("سلام دنیا"))
        assertEquals(5, DeleteHold.wordLength("hello"))
        assertEquals(5, DeleteHold.wordLength("say world"))
    }

    @Test fun wordLengthIncludesSpacesBeforeTheCursor() {
        assertEquals(7, DeleteHold.wordLength("say world  "))
        assertEquals(6, DeleteHold.wordLength("a\nworld\n"))
    }

    @Test fun nothingBeforeTheCursorMeansNothingToDelete() {
        assertEquals(0, DeleteHold.wordLength(""))
        assertEquals(3, DeleteHold.wordLength("   "))
    }

    @Test fun persianZeroWidthJoinerStaysInsideTheWord() {
        assertEquals("می‌خواهم".length, DeleteHold.wordLength("من می‌خواهم"))
    }
}
