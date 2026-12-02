package app.getmirza.qalam

import app.getmirza.qalam.MicPermission.Answer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a «denied» answer to the microphone question means. On Android 11+ a first question the person closed without
 * answering (a tap outside it) also comes back «denied» with no rationale, as a blocked one does: only a «denied»
 * after an earlier real refusal, or a second unanswered one in a row, is «blocked».
 */
class MicPermissionTest {
    private fun answer(rationale: Boolean, refusedBefore: Boolean = false, unanswered: Int = 0) =
        MicPermission.answer(granted = false, rationale = rationale, refusedBefore = refusedBefore, unanswered = unanswered)

    @Test
    fun `allowed is allowed`() {
        assertEquals(Answer.ALLOWED, MicPermission.answer(granted = true, rationale = false, refusedBefore = true, unanswered = 3))
    }

    @Test
    fun `a first question closed without an answer is not blocked`() {
        assertEquals(Answer.UNANSWERED, answer(rationale = false))
    }

    @Test
    fun `a first refusal is remembered and not blocked`() {
        assertEquals(Answer.REFUSED, answer(rationale = true))
    }

    @Test
    fun `denied again after a real refusal is blocked`() {
        assertEquals(Answer.BLOCKED, answer(rationale = false, refusedBefore = true))
    }

    @Test
    fun `a second unanswered question in a row is blocked - an install that was blocked before this version`() {
        assertEquals(Answer.BLOCKED, answer(rationale = false, unanswered = 1))
    }

    // Review of alpha63, finding 2: no timing guess. Android's rationale flag, read before and after the question, and
    // what this install saw before, decide; a slow phone changes nothing.
    private fun full(rationaleBefore: Boolean, rationaleAfter: Boolean, refusedBefore: Boolean = false, unanswered: Int = 0) =
        MicPermission.answer(granted = false, rationaleBefore = rationaleBefore, rationale = rationaleAfter, refusedBefore = refusedBefore, unanswered = unanswered)

    @Test
    fun `the first denial is a refusal, asked again next time`() {
        assertEquals(Answer.REFUSED, full(rationaleBefore = false, rationaleAfter = true))
    }

    @Test
    fun `a dialog closed without an answer the first time is asked again`() {
        assertEquals(Answer.UNANSWERED, full(rationaleBefore = false, rationaleAfter = false))
    }

    @Test
    fun `a denial after an earlier one, with the rationale gone, is permanent`() {
        assertEquals(Answer.BLOCKED, full(rationaleBefore = true, rationaleAfter = false))
        assertEquals(Answer.BLOCKED, full(rationaleBefore = false, rationaleAfter = false, refusedBefore = true))
        assertEquals(Answer.BLOCKED, full(rationaleBefore = false, rationaleAfter = false, unanswered = 1))
    }

    @Test
    fun `a slow phone is judged the same as a fast one`() {
        // Nothing takes the time it took (no such input): the same closed question gives the same answer on any phone,
        // and only what this install saw before tells the first closed question from a second one.
        assertEquals(Answer.UNANSWERED, full(rationaleBefore = false, rationaleAfter = false, unanswered = 0))
        assertEquals(Answer.BLOCKED, full(rationaleBefore = false, rationaleAfter = false, unanswered = 1))
        assertEquals(Answer.REFUSED, full(rationaleBefore = true, rationaleAfter = true))
    }

    @Test
    fun `asked before and refused - the settings page opens without asking again`() {
        assertEquals(true, MicPermission.straightToSettings(refusedBefore = true, rationale = false))
        assertEquals(false, MicPermission.straightToSettings(refusedBefore = false, rationale = false))
        assertEquals(false, MicPermission.straightToSettings(refusedBefore = true, rationale = true))
    }
}
