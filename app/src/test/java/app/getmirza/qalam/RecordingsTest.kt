package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RecordingsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = RecordingStore(tmp.newFolder("recordings"))

    @Test fun createsFolderWithMetaAndUniqueIds() {
        val s = store()
        val a = s.create(now = 1_700_000_000_000)
        val b = s.create(now = 1_700_000_000_000)
        assertNotEquals(a.id, b.id)
        assertEquals(RecordingState.RECORDING, a.meta.state)
        assertEquals(2, s.list().size)
    }

    @Test fun segmentsAccumulateAndAreNeverReused() {
        val r = store().create()
        r.newSegmentFile().writeBytes(ByteArray(32_000))
        r.newSegmentFile().writeBytes(ByteArray(16_000))
        assertEquals(listOf("seg-001.pcm", "seg-002.pcm"), r.segments().map { it.name })
        assertEquals(48_000L, r.pcmBytes())
        assertEquals(1_500L, r.pcmDurationMs())
        assertEquals("seg-003.pcm", r.newSegmentFile().name)
    }

    @Test fun metaRoundTripsAndUpdatesAtomically() {
        val r = store().create()
        r.update { it.copy(state = RecordingState.TRANSCRIBING, taskUid = "t1", mediaUrl = "https://x/y", transcript = "سلام", liveComplete = false) }
        val m = r.meta
        assertEquals(RecordingState.TRANSCRIBING, m.state)
        assertEquals("t1", m.taskUid)
        assertEquals("سلام", m.transcript)
        assertFalse(m.liveComplete)
        assertFalse(java.io.File(r.dir, "meta.json.tmp").exists())
    }

    @Test fun brokenMetaStillListsTheAudio() {
        val r = store().create()
        java.io.File(r.dir, "meta.json").writeText("{not json")
        assertEquals(RecordingState.SAVED, r.meta.state)
    }

    @Test fun recoversRecordingsInterruptedByACrash() {
        val s = store()
        val crashed = s.create(now = 1)
        crashed.newSegmentFile().writeBytes(ByteArray(64_000))
        val active = s.create(now = 2)
        active.newSegmentFile().writeBytes(ByteArray(64_000))
        val empty = s.create(now = 3)
        val recovered = s.recoverInterrupted(activeId = active.id).map { it.id }
        assertEquals(listOf(crashed.id), recovered)
        assertEquals(RecordingState.SAVED, crashed.meta.state)
        assertEquals(2_000L, crashed.meta.durationMs)
        assertEquals(RecordingState.RECORDING, active.meta.state)
        assertEquals(RecordingState.RECORDING, empty.meta.state)
    }

    @Test fun pcmIsDroppedOnlyAfterACompressedCopyExists() {
        val r = store().create()
        r.newSegmentFile().writeBytes(ByteArray(8_000))
        r.dropPcmIfCompressed()
        assertEquals(1, r.segments().size)
        r.audioFile.writeBytes(ByteArray(4_096))
        r.dropPcmIfCompressed()
        assertEquals(0, r.segments().size)
        assertTrue(r.hasAudio())
    }

    @Test fun fileSizesReadNaturallyInPersian() {
        assertEquals("۳۴ کیلوبایت", formatFileSize(34_721))
        assertEquals("۱ کیلوبایت", formatFileSize(200))
        assertEquals("۱۲٫۵ مگابایت", formatFileSize(12_500_000))
    }

    @Test fun stepsResumeWhereTheyStopped() {
        val m = RecordingMeta(id = "a", createdAt = 0, state = RecordingState.SAVED)
        assertEquals(RecordingStep.COMPRESS, nextRecordingStep(m, hasCompressed = false, hasPcm = true))
        assertEquals(RecordingStep.UPLOAD, nextRecordingStep(m, hasCompressed = true, hasPcm = true))
        assertEquals(RecordingStep.CREATE_TASK, nextRecordingStep(m.copy(mediaUrl = "u"), true, false))
        assertEquals(RecordingStep.POLL, nextRecordingStep(m.copy(mediaUrl = "u", taskUid = "t"), true, false))
        assertEquals(RecordingStep.NONE, nextRecordingStep(m.copy(state = RecordingState.DONE), true, true))
        assertEquals(RecordingStep.COMPRESS, nextRecordingStep(m.copy(state = RecordingState.DONE), false, true))
        assertEquals(RecordingStep.NONE, nextRecordingStep(m.copy(state = RecordingState.DONE), false, false))
        assertEquals(RecordingStep.NONE, nextRecordingStep(m.copy(state = RecordingState.RECORDING), false, true))
        assertEquals(RecordingStep.NONE, nextRecordingStep(m, hasCompressed = false, hasPcm = false))
    }
}
