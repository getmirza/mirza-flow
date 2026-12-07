package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityAccumulatorTest {
    private val clock = FakeQualityClock()
    private var ids = 0

    private fun full() = QualityAccumulator(clock, QualityConfig.KEYBOARD_FULL, "1.0.37") { uuidOf(++ids) }

    private fun QualitySummary.n(key: String): Long = counts[key] ?: 0L

    @Test fun persianWordAndSpaceCountOneClusterEach() {
        val a = full()
        a.typed("سلام دنیا")
        assertEquals(9L, a.flush()!!.n("typed_chars"))
    }

    @Test fun zwnjJoinsThePrecedingLetter() {
        val a = full()
        a.typed("می‌خواهم")
        assertEquals(7L, a.flush()!!.n("typed_chars"))
    }

    @Test fun emojiZwjFamilyIsOneCluster() {
        val a = full()
        a.typed("👨‍👩‍👧‍👦")
        assertEquals(1L, a.flush()!!.n("typed_chars"))
    }

    @Test fun deletedClustersAreCounted() {
        val a = full()
        a.typed("سلام")
        a.deleted(2)
        val s = a.flush()!!
        assertEquals(4L, s.n("typed_chars"))
        assertEquals(2L, s.n("deleted_chars"))
    }

    @Test fun gapsUpToPauseCountAsActiveTimeAndLongerGapsAsPauses() {
        val a = full()
        clock.now = 0; a.typed("a")
        clock.now = 500; a.typed("b")
        clock.now = 2_500; a.typed("c") // gap 2000: still active
        clock.now = 7_500; a.typed("d") // gap 5000: long pause
        clock.now = 8_300; a.typed("e") // gap 800
        val s = a.flush()!!
        assertEquals(500L + 2_000L + 800L, s.n("active_ms"))
        assertEquals(1L, s.n("long_pauses"))
        assertEquals(8_300L, s.windowMs)
    }

    @Test fun deleteThenRetypeWithinWindowIsOneRewritePerRun() {
        val a = full()
        clock.now = 0; a.typed("ab")
        clock.now = 1_000; a.deleted(1)
        clock.now = 1_500; a.deleted(1)
        clock.now = 2_500; a.typed("x") // 1 s after the last delete, a short gap: rewrite
        clock.now = 2_600; a.typed("y") // no open run any more
        assertEquals(1L, a.flush()!!.n("rewrites"))
    }

    @Test fun retypeAfterThreeSecondsIsNotARewrite() {
        val a = full()
        clock.now = 0; a.typed("ab")
        clock.now = 100; a.deleted(1)
        clock.now = 3_600; a.typed("x")
        assertEquals(0L, a.flush()!!.n("rewrites"))
    }

    @Test fun longPauseBetweenDeleteAndRetypeIsNotARewrite() {
        val a = full()
        clock.now = 0; a.typed("ab")
        clock.now = 1_000; a.deleted(1)
        clock.now = 1_500; a.keyEvent() // Enter: not typing, the delete run stays open
        clock.now = 3_600; a.typed("x") // 2.6 s after the delete (inside 3 s), but a 2.1 s gap: long pause
        val s = a.flush()!!
        assertEquals(0L, s.n("rewrites"))
        assertEquals(1L, s.n("long_pauses"))
    }

    @Test fun caretMoveEndsTheDeleteRun() {
        val a = full()
        clock.now = 0; a.typed("ab")
        clock.now = 100; a.deleted(1)
        clock.now = 200; a.caretMoved()
        clock.now = 300; a.typed("x")
        assertEquals(0L, a.flush()!!.n("rewrites"))
    }

    @Test fun swipeAcceptedAfterThreeKeys() {
        val a = full()
        clock.now = 0; a.swipeInserted(5)
        clock.now = 100; a.typed("a")
        clock.now = 200; a.typed("b")
        clock.now = 300; a.typed("c") // third key closes the window
        clock.now = 400; a.swipePickedOther() // too late
        val s = a.flush()!!
        assertEquals(1L, s.n("swipe_inserted"))
        assertEquals(5L, s.n("swipe_chars"))
        assertEquals(1L, s.n("swipe_accepted"))
        assertEquals(0L, s.n("swipe_corrected"))
    }

    @Test fun correctionAtFiveSecondsIsInsideTheWindow() {
        val a = full()
        clock.now = 0; a.swipeInserted(4)
        clock.now = 5_000; a.swipePickedOther()
        val s = a.flush()!!
        assertEquals(1L, s.n("swipe_corrected"))
        assertEquals(0L, s.n("swipe_accepted"))
    }

    @Test fun correctionAfterFiveSecondsIsTooLate() {
        val a = full()
        clock.now = 0; a.swipeInserted(4)
        clock.now = 5_001; a.swipePickedOther()
        val s = a.flush()!!
        assertEquals(0L, s.n("swipe_corrected"))
        assertEquals(1L, s.n("swipe_accepted"))
    }

    @Test fun correctionAfterTwoKeysIsStillInside() {
        val a = full()
        clock.now = 0; a.swipeInserted(4)
        clock.now = 100; a.typed("a")
        clock.now = 200; a.typed("b")
        clock.now = 300; a.swipePickedOther()
        assertEquals(1L, a.flush()!!.n("swipe_corrected"))
    }

    @Test fun firstBackspaceInsideWindowDeletesTheSwipe() {
        val a = full()
        clock.now = 0; a.swipeInserted(4)
        clock.now = 1_000; a.swipeDeletedFirstBackspace()
        clock.now = 1_000; a.deleted(1)
        val s = a.flush()!!
        assertEquals(1L, s.n("swipe_deleted"))
        assertEquals(0L, s.n("swipe_accepted"))
        assertEquals(1L, s.n("deleted_chars"))
    }

    @Test fun backspaceAfterTheWindowLeavesTheSwipeAccepted() {
        val a = full()
        clock.now = 0; a.swipeInserted(4)
        clock.now = 5_001; a.swipeDeletedFirstBackspace()
        val s = a.flush()!!
        assertEquals(0L, s.n("swipe_deleted"))
        assertEquals(1L, s.n("swipe_accepted"))
    }

    @Test fun backspaceAfterThreeKeysLeavesTheSwipeAccepted() {
        val a = full()
        clock.now = 0; a.swipeInserted(4)
        clock.now = 100; a.typed("a")
        clock.now = 200; a.typed("b")
        clock.now = 300; a.typed("c")
        clock.now = 400; a.swipeDeletedFirstBackspace()
        val s = a.flush()!!
        assertEquals(0L, s.n("swipe_deleted"))
        assertEquals(1L, s.n("swipe_accepted"))
    }

    @Test fun undecidedSwipeAtFlushIsUnknown() {
        val a = full()
        clock.now = 0; a.swipeInserted(4)
        clock.now = 1_000
        val s = a.flush()!!
        assertEquals(1L, s.n("swipe_unknown"))
        assertEquals(0L, s.n("swipe_accepted"))
    }

    @Test fun swipeWhoseWindowElapsedBeforeFlushIsAccepted() {
        val a = full()
        clock.now = 0; a.swipeInserted(4)
        clock.now = 6_000
        val s = a.flush()!!
        assertEquals(1L, s.n("swipe_accepted"))
        assertEquals(0L, s.n("swipe_unknown"))
    }

    @Test fun newerSwipeInsertMakesTheOlderOneAcceptedAndTheNewerUnknown() {
        val a = full()
        clock.now = 0; a.swipeInserted(4)
        clock.now = 100; a.swipeInserted(3)
        clock.now = 200
        val s = a.flush()!!
        assertEquals(2L, s.n("swipe_inserted"))
        assertEquals(1L, s.n("swipe_accepted"))
        assertEquals(1L, s.n("swipe_unknown"))
    }

    @Test fun fluentSwipersGetFullCoverage() {
        val a = full()
        for (i in 0 until 5) { clock.now = i * 200L; a.swipeInserted(3) }
        clock.now = 1_000
        val s = a.flush()!!
        assertEquals(5L, s.n("swipe_inserted"))
        assertEquals(4L, s.n("swipe_accepted"))
        assertEquals(1L, s.n("swipe_unknown"))
    }

    @Test fun pasteSwipeAndVoiceStayOutOfTypedAndActiveTime() {
        val a = full()
        clock.now = 0; a.typed("ab")
        clock.now = 100; a.pasted("سلام")
        clock.now = 200; a.swipeInserted(3)
        clock.now = 300; a.voiceInserted("دنیا")
        val s = a.flush()!!
        assertEquals(2L, s.n("typed_chars"))
        assertEquals(0L, s.n("active_ms"))
        assertEquals(4L, s.n("paste_chars"))
        assertEquals(3L, s.n("swipe_chars"))
        assertEquals(4L, s.n("voice_chars"))
    }

    @Test fun sensitiveDiscardsEverything() {
        val a = full()
        a.typed("abc")
        a.swipeInserted(3)
        a.sensitive()
        assertNull(a.flush())
    }

    @Test fun flushIsNullWhenNothingWasCounted() {
        val a = full()
        assertNull(a.flush())
        a.typed("a")
        assertTrue(a.flush() != null)
        assertNull(a.flush())
    }

    @Test fun sameWordRewriteIsKnownOnlyWhenMirzaEditorReportsIt() {
        val host = full()
        host.typed("a")
        val h = host.flush()!!
        assertEquals(false, h.flags["rewrites_same_word_known"])
        assertEquals(0L, h.n("rewrites_same_word"))

        val editor = full()
        editor.mirzaEditorWordRewrite("سلام", "سلام")
        editor.mirzaEditorWordRewrite("سلام", "دنیا")
        val e = editor.flush()!!
        assertEquals(true, e.flags["rewrites_same_word_known"])
        assertEquals(1L, e.n("rewrites_same_word"))
    }

    @Test fun voiceKeyboardHasNoSwipeSupport() {
        val a = QualityAccumulator(clock, QualityConfig.KEYBOARD_VOICE, "1.0.37") { uuidOf(++ids) }
        a.typed("a")
        val s = a.flush()!!
        assertFalse(s.flags["swipe_supported"] == true)
        assertEquals(0L, s.n("swipe_inserted"))
    }
}
