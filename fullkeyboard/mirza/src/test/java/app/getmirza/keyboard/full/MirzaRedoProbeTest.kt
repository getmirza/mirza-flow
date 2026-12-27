package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.MirzaRedoProbe.Origin
import app.getmirza.keyboard.full.MirzaRedoProbe.Outcome
import app.getmirza.keyboard.full.MirzaRedoProbe.Result
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MirzaRedoProbeTest {
    private val probe = MirzaRedoProbe()

    private fun finished(origin: Origin, written: String, typed: String, offered: List<String>, now: Long = 0) =
        probe.finished(origin, written, typed, offered, now)

    private fun erase(before: String, composing: String = "", wholeWord: Boolean = false) =
        probe.erasing(composing, 0, wholeWord) { before }

    private fun swipeThenErase() {
        assertNull(finished(Origin.SWIPE, "سلام", "سلام", listOf("سلام", "سالم", "سلامت", "مسلم")))
        erase("سلام", "سلام")
    }

    private fun next(word: String) = finished(Origin.SWIPE, word, word, listOf(word))

    @Test fun theReplacementIsPlacedAmongWhatWasOffered() {
        for ((word, outcome) in listOf(
            "سلام" to Outcome.SAME, "سالم" to Outcome.FIRST, "سلامت" to Outcome.SECOND, "مسلم" to Outcome.LATER,
            "سلامی" to Outcome.AFFIX, "کتاب" to Outcome.NONE,
        )) {
            probe.reset()
            swipeThenErase()
            assertEquals(word, Result(Origin.SWIPE, outcome), next(word))
        }
    }

    @Test fun anUndoneCorrectionThatEndsAsTheTypedWordIsTheirOwn() {
        finished(Origin.AUTO, "می‌روم", "میرم", listOf("می‌روم"))
        erase("می‌روم ")
        probe.reverted(0)
        assertEquals(Result(Origin.AUTO, Outcome.OWN), finished(Origin.TYPED, "میرم", "میرم", emptyList()))
    }

    @Test fun anEraseInsideTheNextWordIsNotAboutTheLastOne() {
        finished(Origin.TYPED, "کتاب", "کتاب", emptyList())
        erase("کتاب خو", "خو")
        assertNull(finished(Origin.TYPED, "خوب", "خوب", emptyList()))
    }

    @Test fun manyBackspacesAskOnceAndAResetForgets() {
        swipeThenErase()
        erase("")
        assertEquals(Result(Origin.SWIPE, Outcome.SAME), next("سلام"))
        swipeThenErase()
        probe.reset()
        assertNull(next("سالم"))
    }

    @Test fun anEraseWithTheCursorElsewhereCountsNothing() {
        finished(Origin.TYPED, "کتاب", "کتاب", emptyList())
        erase("یک متن دیگر")
        assertNull(finished(Origin.TYPED, "خوب", "خوب", emptyList()))
    }

    @Test fun aSwipedWordCommittedByTheNextKeyIsNotCountedTwice() {
        finished(Origin.SWIPE, "سلام", "سلام", listOf("سلام", "سالم"))
        assertNull(finished(Origin.TYPED, "سلام", "سلام", listOf("سلام")))
        erase("سلام")
        assertEquals(Result(Origin.SWIPE, Outcome.FIRST), next("سالم"))
    }

    @Test fun takingOnlyTheSpaceAfterAWordDoesNotEraseIt() {
        finished(Origin.TYPED, "کتاب", "کتاب", emptyList())
        erase("کتاب ")
        assertNull(finished(Origin.TYPED, "خوب", "خوب", emptyList()))
    }

    @Test fun aLateWordIsNotAReplacementAndTheStripCanChangeAfterTheWord() {
        swipeThenErase()
        assertNull(finished(Origin.TYPED, "سالم", "سالم", emptyList(), now = 120_000))
        probe.reset()
        finished(Origin.SWIPE, "سلام", "سلام", listOf("سلام", "سالم"))
        probe.reoffered(listOf("سلام", "سلامت", "سالم"))
        erase("سلام")
        assertEquals(Result(Origin.SWIPE, Outcome.FIRST), next("سلامت"))
    }
}
