package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Owner decision, 13 Nov: a Qalam recording that gives live text and then a file transcription is one attempt,
 * charged once. Both requests must name the same attempt: every live link, the file task, its retries, and
 * after the app was closed and opened again.
 */
class RecordingAttemptTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `a recording gets one attempt id that survives a restart and every retry`() {
        val dir = tmp.newFolder("jobs")
        var made = 0
        val id = TextJobStore(dir).attempt(7) { "rec-${++made}" }

        // The app was closed and opened again: a new store reads the same file.
        val again = TextJobStore(dir)
        assertEquals(id, again.attempt(7) { "rec-${++made}" })
        assertEquals(1, made)

        // The steps of the file transcription keep it: upload, task, a failed task and its retry, a new queue.
        val job = again.load(7)
        again.save(7, job.copy(mediaUrl = "u", taskUid = "t1"))
        again.save(7, again.load(7).copy(taskUid = null, error = "failed", queued = false))
        again.save(7, again.load(7).copy(queued = true, error = null))
        assertEquals(id, TextJobStore(dir).load(7).attemptId)
    }

    @Test
    fun `a writer that read the job before the id was made cannot drop it`() {
        // Found in review: a sign-in catch-up loads the job, the live text makes the id, then the catch-up saves.
        val store = TextJobStore(tmp.newFolder("jobs"))
        val stale = store.load(5)
        val id = store.attempt(5)
        store.save(5, stale.copy(queued = true))

        assertEquals(id, store.load(5).attemptId)
        // Deleting the job (the text is made again on purpose) ends the attempt: a new one is charged on its own.
        store.delete(5)
        assertNull(store.load(5).attemptId)
    }

    @Test
    fun `the live text and the file task name the same attempt`() {
        val store = TextJobStore(tmp.newFolder("jobs"))
        val id = store.attempt(3)

        val live = JSONObject(realtimeConfigJson(16_000, attemptId = id, attemptMode = ATTEMPT_SEGMENTS))
        val task = MediaNames.taskMeta("ref", false, store.load(3).attemptId)

        assertEquals(id, live.getString("attempt_id"))
        assertEquals("segments", live.getString("attempt_mode"))
        assertEquals(id, task.getString("attempt_id"))
    }

    @Test
    fun `each recording is its own attempt and old jobs have none`() {
        val store = TextJobStore(tmp.newFolder("jobs"))
        assertNotEquals(store.attempt(1), store.attempt(2))
        // A recording made before this version (or a shared file): no id, charged as before.
        store.save(9, TextJob(mediaUrl = "u"))
        assertNull(store.load(9).attemptId)
        assertNull(MediaNames.taskMeta(null, false, store.load(9).attemptId).opt("attempt_id"))
    }

    @Test
    fun `every live link of a recording, also after a reconnect, names its attempt as segments`() {
        val opened = CopyOnWriteArrayList<Pair<String?, String?>>()
        val listeners = CopyOnWriteArrayList<RealtimeListener>()
        val second = CountDownLatch(2)
        val feed = LiveTextFeed(
            open = { listener, attemptId, attemptMode ->
                opened.add(attemptId to attemptMode)
                listeners.add(listener)
                second.countDown()
                RealtimeSession()
            },
            attemptId = "rec-1",
            backoff = { 1L },
        ) { _, _ -> }

        feed.start()
        listeners.first().onFailure(IOException("connection reset")) // the network dropped: it reconnects
        second.await(5, TimeUnit.SECONDS)
        feed.stop()

        assertEquals(listOf("rec-1" to ATTEMPT_SEGMENTS, "rec-1" to ATTEMPT_SEGMENTS), opened.toList())
    }
}
