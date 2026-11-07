package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ReviewTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `peaks keep the loudest sample of each slice for any channel count`() {
        val b = PeakBuilder(sampleRate = 100, channels = 2, perSecond = 10) // 10 frames per slice
        val pcm = ShortArray(40) // 20 frames = two slices
        pcm[3] = 16384 // frame 1, right
        pcm[2 * 12 + 1] = (-32768).toShort() // frame 12, right
        b.add(pcm, pcm.size)
        val p = b.build()
        assertEquals(2, p.values.size)
        assertEquals(0.5f, p.values[0], 0.001f)
        assertEquals(1f, p.values[1], 0.001f)
        assertEquals(200L, p.durationMs)
    }

    @Test fun `peaks survive being saved and read back`() {
        val p = Peaks(20, floatArrayOf(0f, 0.5f, 1f))
        val back = Peaks.fromBytes(p.toBytes())!!
        assertEquals(20, back.perSecond)
        assertEquals(0.5f, back.values[1], 0.01f)
        assertNull(Peaks.fromBytes(byteArrayOf(1, 2, 3)))
    }

    @Test fun `the speech clock skips silence`() {
        // 1 s of silence, then 1 s of speech (20 per second)
        val p = Peaks(20, FloatArray(40) { if (it < 20) 0f else 0.5f })
        assertTrue(p.timeAtSpeechFraction(0.5f) in 1_400L..1_600L)
        assertTrue(p.timeAtSpeechFraction(0f) <= 1_050L)
    }

    @Test fun `sentences are placed in order and found by time`() {
        val s = TranscriptSync.sentences("سلام. حال شما چطور است؟ خوبم!")
        assertEquals(3, s.size)
        val starts = TranscriptSync.starts(s, 60_000, null)
        assertEquals(0L, starts[0])
        assertTrue(starts[1] > starts[0] && starts[2] > starts[1])
        assertEquals(0, TranscriptSync.indexAt(starts, 0))
        assertEquals(2, TranscriptSync.indexAt(starts, 59_000))
        assertEquals(-1, TranscriptSync.indexAt(LongArray(0), 10))
    }

    @Test fun `zooming keeps the anchor in place and stays inside the recording`() {
        val v = Viewport(600_000)
        v.zoom(4f, 300_000)
        assertEquals(150_000L, v.spanMs)
        assertEquals(300_000L, v.startMs + v.spanMs / 2)
        v.panBy(10_000_000)
        assertEquals(600_000L, v.endMs)
        v.zoom(1000f, 600_000)
        assertEquals(Viewport.MIN_SPAN_MS, v.spanMs)
        v.setZoomLevel(0f, 0)
        assertEquals(600_000L, v.spanMs)
        assertEquals(0L, v.startMs)
    }

    @Test fun `a short recording cannot be zoomed past itself`() {
        val v = Viewport(3_000)
        v.zoom(10f, 1_000)
        assertEquals(3_000L, v.spanMs)
        assertEquals(0L, v.startMs)
    }

    @Test fun `follow scrolls only when the playhead leaves the view`() {
        val v = Viewport(600_000)
        v.zoom(10f, 30_000)
        val before = v.startMs
        v.follow(v.startMs + v.spanMs / 2)
        assertEquals(before, v.startMs)
        v.follow(v.endMs + 5_000)
        assertTrue(v.startMs > before)
    }

    @Test fun `ruler ticks are never closer than asked`() {
        val step = Viewport.tickStepMs(600_000, 1000f, 100f)
        assertTrue(step * 1000f / 600_000 >= 100f)
    }

    @Test fun `marks sections and notes are kept sorted and can be changed`() {
        var r = Review().addMark(9_000).addMark(2_000, "قرارداد")
        assertEquals(listOf(2_000L, 9_000L), r.marks.map { it.atMs })
        r = r.editMark(r.marks[0].id, "تغییر کرد")
        assertEquals("تغییر کرد", r.marks[0].note)
        r = r.addSection(30_000, "ب").addSection(0, "الف")
        assertEquals("الف", r.sectionAt(10_000)?.title)
        assertEquals("ب", r.sectionAt(30_000)?.title)
        r = r.addNote(5_000, 3_000, "n.m4a")
        assertEquals(1, r.notes.size)
        assertEquals(1, r.removeMark(r.marks[0].id).marks.size)
        assertNull(Review().sectionAt(5))
    }

    @Test fun `the review is saved per recording and read back`() {
        val store = ReviewStore(tmp.newFolder("review"))
        assertTrue(store.load(7).isEmpty())
        val r = Review().addMark(1_500, "نکته").addSection(0, "شروع").addNote(2_000, 4_000, "a.m4a")
        store.save(7, r)
        val back = store.load(7)
        assertEquals("نکته", back.marks[0].note)
        assertEquals("شروع", back.sections[0].title)
        assertEquals("a.m4a", back.notes[0].fileName)
        store.noteFile(7, "a.m4a").writeText("x")
        store.forget(7)
        assertTrue(store.load(7).isEmpty())
        assertTrue(!store.noteFile(7, "a.m4a").exists())
    }

    @Test fun `a damaged review file reads as empty instead of crashing`() {
        val dir = tmp.newFolder("r2")
        java.io.File(dir, "3.json").writeText("{not json")
        assertTrue(ReviewStore(dir).load(3).isEmpty())
        assertNotNull(Review.fromJson(org.json.JSONObject("{\"marks\":[{\"bad\":1}]}")))
    }

    @Test fun `the transcript body drops the title and the recorded-at line`() {
        val md = TranscriptDoc.markdown("عنوان", "سلام دنیا. خوش آمدید.", "۱۴۰۴", "۰۱:۰۰")
        assertEquals("سلام دنیا. خوش آمدید.", TranscriptDoc.body(md))
    }
}

class LiveRecordingTest {
    @Test fun `live peaks keep the loudest value of each slice and grow without limit`() {
        val live = LivePeaks()
        live.add(0, 0.2f)
        live.add(30, 0.5f)
        live.add(100, 0.3f)
        live.add(3_600_000, 0.9f)
        val p = live.snapshot()
        assertEquals(0.5f, p.values[0], 0.001f)
        assertEquals(0.3f, p.values[2], 0.001f)
        assertEquals(0.9f, p.values[72_000], 0.001f)
        assertEquals(3_600_050L, p.durationMs)
        live.clear()
        assertTrue(live.snapshot().values.isEmpty())
    }

    @Test fun `the title that was put on a recording is remembered so it can be undone`() {
        val job = TextJob(mdUri = "content://x", renamedFrom = "ضبط 2026-10-29 12.52")
        assertEquals("ضبط 2026-10-29 12.52", TextJob.fromJson(job.toJson()).renamedFrom)
        assertNull(TextJob.fromJson(TextJob(mdUri = "content://x").toJson()).renamedFrom)
    }
}
