package app.getmirza.qalam

import app.getmirza.qalam.MicPermission.Answer
import org.junit.Assert.assertEquals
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

    // Review of alpha62, finding 2: «اجازه» must always visibly do something. A «denied» that came back at once, with no
    // dialog shown (Android answers by itself), is blocked: the app's settings page opens in the same flow.
    @Test
    fun `a denial with no dialog shown is blocked, a slow one is the person's answer`() {
        assertEquals(Answer.BLOCKED, MicPermission.answerTimed(granted = false, rationale = false, refusedBefore = false, unanswered = 0, elapsedMs = 80))
        assertEquals(Answer.UNANSWERED, MicPermission.answerTimed(granted = false, rationale = false, refusedBefore = false, unanswered = 0, elapsedMs = 4_000))
        assertEquals(Answer.REFUSED, MicPermission.answerTimed(granted = false, rationale = true, refusedBefore = false, unanswered = 0, elapsedMs = 80))
        assertEquals(Answer.ALLOWED, MicPermission.answerTimed(granted = true, rationale = false, refusedBefore = false, unanswered = 0, elapsedMs = 80))
    }

    @Test
    fun `asked before and refused - the settings page opens without asking again`() {
        assertEquals(true, MicPermission.straightToSettings(refusedBefore = true, rationale = false))
        assertEquals(false, MicPermission.straightToSettings(refusedBefore = false, rationale = false))
        assertEquals(false, MicPermission.straightToSettings(refusedBefore = true, rationale = true))
    }
}
