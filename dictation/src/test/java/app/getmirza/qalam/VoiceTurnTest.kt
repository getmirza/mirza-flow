package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceTurnTest {
    private val clock = FakeQualityClock()
    private val out = mutableListOf<QualitySummary>()
    private var ids = 0

    private fun turn() = VoiceTurn(clock, QualityConfig.KEYBOARD_VOICE, "1.0.37", { uuidOf(++ids) }) { out += it }

    @Test fun plainInsertFunnel() {
        val v = turn()
        clock.now = 0; v.start()
        clock.now = 800; v.result()
        clock.now = 900; v.inserted(false)
        val s = out.single()
        assertEquals(listOf("start", "result", "insert"), s.stages)
        assertEquals(800L, s.counts["result_ms"])
        assertNull(s.changePctBucket)
        assertEquals("voice", s.kind)
    }

    @Test fun changeBucketIsCappedAtTwoThousandCharacters() {
        val long = "ا".repeat(VoiceTurn.MAX_CHANGE_CHARS)
        assertEquals("0", VoiceTurn.changeBucket(long, long))
        assertNull(VoiceTurn.changeBucket(long + "ب", long))
        assertNull(VoiceTurn.changeBucket("ا", long + "ب"))
    }

    @Test fun secondEditNeverRepeatsAStage() {
        val v = turn()
        v.start(); v.result(); v.editEnter(); v.backToTyping(); v.editEnter(); v.backToTyping()
        v.inserted(true, "11-30")
        assertEquals(listOf("start", "result", "edit_enter", "back_to_typing", "insert_edited"), out.single().stages)
    }

    @Test fun editThenBackToTypingThenInsertEdited() {
        val v = turn()
        v.start(); v.result(); v.editEnter(); v.backToTyping()
        v.inserted(true, "11-30")
        val s = out.single()
        assertEquals(listOf("start", "result", "edit_enter", "back_to_typing", "insert_edited"), s.stages)
        assertEquals("11-30", s.changePctBucket)
    }

    @Test fun editedInsertWithoutBucketHasNone() {
        val v = turn()
        v.start(); v.result(); v.editEnter()
        v.inserted(true, null)
        assertNull(out.single().changePctBucket)
    }

    @Test fun explicitCancelIsCancel() {
        val v = turn()
        v.start(); v.cancel()
        assertEquals(listOf("start", "cancel"), out.single().stages)
    }

    @Test fun turnEndedWithoutInsertOrCancelIsEndUnknownNeverCancel() {
        val v = turn()
        v.start(); v.result(); v.endUnknown()
        val stages = out.single().stages
        assertEquals(listOf("start", "result", "end_unknown"), stages)
        assertFalse("cancel" in stages)
    }

    @Test fun outOfOrderStagesAreIgnored() {
        val v = turn()
        v.editEnter() // before start
        v.start()
        v.editEnter() // before result
        v.backToTyping() // no edit
        v.result()
        v.inserted(false)
        assertEquals(listOf("start", "result", "insert"), out.single().stages)
    }

    @Test fun exactlyOneSummaryPerTurn() {
        val v = turn()
        v.start(); v.result(); v.inserted(false)
        v.cancel(); v.endUnknown(); v.inserted(true, "1-10")
        assertEquals(1, out.size)
    }

    @Test fun insertNeedsAResult() {
        val v = turn()
        v.start(); v.inserted(false)
        assertEquals(0, out.size)
    }

    @Test fun changeBucketBoundaries() {
        val base = "a".repeat(100)
        fun bucket(d: Int) = VoiceTurn.changeBucket(base, "b".repeat(d) + "a".repeat(100 - d))
        assertEquals("0", bucket(0))
        assertEquals("1-10", bucket(1))
        assertEquals("1-10", bucket(10))
        assertEquals("11-30", bucket(11))
        assertEquals("11-30", bucket(30))
        assertEquals("31-60", bucket(31))
        assertEquals("31-60", bucket(60))
        assertEquals("61-100", bucket(61))
        assertEquals("61-100", bucket(100))
        assertEquals("61-100", VoiceTurn.changeBucket("", "x"))
        assertEquals("0", VoiceTurn.changeBucket("", ""))
    }
}
