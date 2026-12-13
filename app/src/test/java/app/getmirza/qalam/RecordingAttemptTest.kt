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
            open = { listener, attemptId, attemptMode, _ ->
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

    /** A feed on fake sockets: what was opened, and what the journal was told. */
    private class Links(attemptId: String? = "rec-1") {
        val listeners = CopyOnWriteArrayList<RealtimeListener>()
        val ids = CopyOnWriteArrayList<String?>()
        val sessions = CopyOnWriteArrayList<RealtimeSession>()
        val journal = CopyOnWriteArrayList<Pair<String, Long>>()
        val feed = LiveTextFeed(
            open = { listener, _, _, linkId -> RealtimeSession().also { listeners.add(listener); ids.add(linkId); sessions.add(it) } },
            attemptId = attemptId,
            backoff = { 1L },
            onLink = { id, startMs -> journal.add(id to startMs) },
        ) { _, _ -> }

        fun awaitLinks(n: Int) {
            val until = System.currentTimeMillis() + 5_000
            while (sessions.size < n && System.currentTimeMillis() < until) Thread.sleep(5)
            Thread.sleep(20) // the feed takes the new link just after it is opened
        }
    }

    @Test
    fun `each link is journaled once, where its own audio began`() {
        val links = Links()
        links.feed.start()
        // Audio before the socket opens is held and sent first, so the link begins there.
        links.feed.feed(ByteArray(10), 10, 0)
        assertEquals(emptyList<Pair<String, Long>>(), links.journal.toList()) // not opened yet: the server has nothing
        links.listeners[0].onOpen()
        links.feed.feed(ByteArray(10), 10, 100)
        links.listeners[0].onFailure(IOException("connection reset"))
        links.feed.feed(ByteArray(10), 10, 200) // no link: this stretch is a gap
        links.awaitLinks(2)
        links.listeners[1].onOpen()
        links.feed.feed(ByteArray(10), 10, 5_000)
        links.feed.stop()
        // The feed journals a link on its own thread: wait for it rather than for a fixed time.
        val until = System.currentTimeMillis() + 5_000
        while (links.journal.size < 2 && System.currentTimeMillis() < until) Thread.sleep(5)

        assertNotEquals(links.ids[0], links.ids[1])
        assertEquals(listOf(links.ids[0] to 0L, links.ids[1] to 5_000L), links.journal.toList())
    }

    @Test
    fun `a link that falls behind ends and a new one begins, so no link has a hole`() {
        val links = Links()
        links.feed.start()
        links.listeners[0].onOpen()
        val big = ByteArray(LiveTextFeed.MAX_QUEUED_BYTES.toInt() + 1)
        links.feed.feed(big, big.size, 0)
        links.feed.feed(ByteArray(10), 10, 100) // over the limit: this block starts nothing on the old link
        links.awaitLinks(2)
        links.listeners[1].onOpen()
        links.feed.feed(ByteArray(10), 10, 300)
        links.feed.stop()

        assertEquals(listOf(links.ids[0] to 0L, links.ids[1] to 300L), links.journal.toList())
    }

    @Test
    fun `a long outage does not end the live text, no credit does`() {
        val links = Links()
        links.feed.start()
        for (n in 1..8) { links.listeners.last().onFailure(IOException("no network")); links.awaitLinks(n + 1) }
        assertEquals(9, links.sessions.size)
        links.listeners.last().onMessage(ServerMessage.Error("no coins", "insufficient_quota"))
        Thread.sleep(50)
        assertEquals(9, links.sessions.size)
        links.feed.stop()
    }

    @Test
    fun `a meeting link asks for no server audio, other live text is unchanged`() {
        val meeting = JSONObject(realtimeConfigJson(16_000, attemptId = "a", attemptMode = ATTEMPT_SEGMENTS, linkId = "l-1"))
        assertEquals("l-1", meeting.getString("link_id"))
        assertEquals(false, meeting.getBoolean("save_audio"))
        val other = JSONObject(realtimeConfigJson(16_000, attemptId = "a"))
        assertNull(other.opt("link_id"))
        assertNull(other.opt("save_audio"))
    }

    @Test
    fun `the journal survives a restart and goes with its recording`() {
        val dir = tmp.newFolder("jobs")
        TextJobStore(dir).apply { attempt(4); addLink(4, "l-1", 0); addLink(4, "l-2", 61_000) }
        val again = TextJobStore(dir)
        again.save(4, TextJob(queued = true))
        assertEquals(listOf("l-1" to 0L, "l-2" to 61_000L), again.links(4))
        assertEquals(listOf(4L), again.unfinished())

        val compose = MediaNames.compose(120_000, again.links(4))!!
        assertEquals(120_000L, compose.getLong("duration_ms"))
        assertEquals("l-2", compose.getJSONArray("links").getJSONObject(1).getString("id"))
        assertEquals(61_000L, compose.getJSONArray("links").getJSONObject(1).getLong("start_ms"))
        assertNull(MediaNames.compose(0, again.links(4)))
        assertNull(MediaNames.compose(120_000, emptyList()))

        again.forgetLinks(4)
        assertEquals(emptyList<Pair<String, Long>>(), again.links(4))
        again.addLink(4, "l-3", 0)
        again.delete(4)
        assertEquals(emptyList<Pair<String, Long>>(), again.links(4))
    }
}
