package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Minutes are a task on the server: the app asks how it stands until it has the result or the reason it failed. */
class MeetingTaskTest {
    private fun task(json: String) = MeetingTask.parse(JSONObject(json))
    private val running = task("""{"uid":"t1","template":"minutes","task_status":"processing","result":null,"error":null}""")
    private val done = task("""{"uid":"t1","template":"minutes","task_status":"completed","result":"## Minutes","error":null}""")

    @Test
    fun `it asks until the result is there`() {
        val answers = ArrayDeque(listOf(running, running, done))
        val asked = ArrayList<String>()
        val end = MeetingWait.forEnd(running, sleep = {}) { asked += it; answers.removeFirst() }
        assertEquals("## Minutes", end.result)
        assertEquals(listOf("t1", "t1", "t1"), asked)
    }

    @Test
    fun `a finished one is not asked about`() {
        assertEquals(done, MeetingWait.forEnd(done, sleep = {}) { error("asked") })
    }

    @Test
    fun `it leaves a task still running when Android stops the job, or after its turn`() {
        assertEquals(running, MeetingWait.forEnd(running, stopped = { true }, sleep = {}) { error("asked") })
        var slept = 0L
        assertEquals(MeetingTask.State.RUNNING, MeetingWait.forEnd(running, sleep = { slept += it }) { running }.state)
        assertTrue(slept < 10 * 60_000)
    }

    @Test
    fun `a task cut off by a restart is asked for again, one refused is not`() {
        assertTrue(task("""{"uid":"t1","task_status":"error","error":"interrupted_by_restart"}""").lost)
        assertTrue(task("""{"uid":"t1","task_status":"error","error":"lost"}""").lost)
        assertFalse(task("""{"uid":"t1","task_status":"error","error":"insufficient_quota"}""").lost)
        assertEquals("processing_failed", task("""{"uid":"t1","task_status":"error","error":null}""").error)
    }

    @Test
    fun `an older server's answer is the result itself`() {
        assertEquals("## Minutes", task("""{"uid":"t1","template":"minutes","result":"## Minutes"}""").result)
    }
}
