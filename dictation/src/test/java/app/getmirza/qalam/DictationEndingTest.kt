package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * How a dictation ends, against what reached the field. A dictation whose text was written is never «failed» (the
 * person sees a mild note at most); a failure report is only for a dictation that wrote nothing. And a dictation the
 * person moved away from (a new field) keeps its text in Recent Dictations, whichever path delivers it.
 */
class DictationEndingTest {
    private var ports = FakePorts()
    private var controller = DictationController(ports, { true }, {})
    private val failedReports = mutableListOf<String>()
    private val previousSink = Report.sink

    @Before fun setUp() {
        Report.sink = Report.Sink { kind, _, _, _ -> if (kind == "dictation_failed") failedReports.add(kind) }
    }

    @After fun tearDown() { Report.sink = previousSink }

    private fun fresh() {
        ports = FakePorts()
        controller = DictationController(ports, { true }, {})
        failedReports.clear()
    }

    private fun speak(vararg m: ServerMessage) = m.forEach { ports.listener!!.onMessage(it) }

    private fun recordAndLetGo(vararg before: ServerMessage) {
        controller.press()
        ports.listener!!.onOpen()
        speak(*before)
        controller.release()
    }

    // ---- table: what was written × how it ended --------------------------------------------------------

    private enum class Ended { IDLE, FAILED }

    private class Row(
        val name: String,
        val drive: () -> Unit,
        val written: List<String>,
        val ended: Ended,
        val noted: Boolean,
    )

    private fun rows() = listOf(
        Row("the answer is written as it came", {
            recordAndLetGo(ServerMessage.Final("سلام دنیا"))
            speak(ServerMessage.Finished("tr1"))
            ports.cleanupDone!!(Result.success("سلام دنیا."))
        }, listOf("سلام دنیا."), Ended.IDLE, noted = false),

        Row("cleanup failed: the raw text is written and noted", {
            recordAndLetGo(ServerMessage.Final("سلام"))
            speak(ServerMessage.Finished(null))
            ports.cleanupDone!!(Result.failure(ApiException(500, "x")))
        }, listOf("سلام"), Ended.IDLE, noted = true),

        Row("cleanup dropped most words: the raw text is written and noted", {
            recordAndLetGo(ServerMessage.Final("امروز هوا خیلی خوب است و ما به پارک می‌رویم"))
            speak(ServerMessage.Finished(null))
            ports.cleanupDone!!(Result.success("خوب"))
        }, listOf("امروز هوا خیلی خوب است و ما به پارک می‌رویم"), Ended.IDLE, noted = true),

        Row("cleanup too late: the raw text is written and noted", {
            ports.clockMs = 1_000
            recordAndLetGo(ServerMessage.Final("سلام"))
            speak(ServerMessage.Finished(null))
            ports.clockMs = 60_000
            ports.runDelayed()
        }, listOf("سلام"), Ended.IDLE, noted = true),

        Row("server error after some text: the partial text is written, noted, and the link is closed", {
            recordAndLetGo(ServerMessage.Final("سلام"))
            speak(ServerMessage.Error("Realtime session failed"))
        }, listOf("سلام"), Ended.IDLE, noted = true),

        Row("server error before any text: nothing is written and it failed", {
            recordAndLetGo()
            speak(ServerMessage.Error("Realtime session failed"))
        }, emptyList(), Ended.FAILED, noted = false),

        Row("whole-audio send failed after some text: the partial text is written and noted", {
            controller.press()
            ports.listener!!.onOpen()
            speak(ServerMessage.Final("سلام"))
            ports.frameSink!!(ByteArray(64_000), 64_000)
            ports.session.unsent = DictationController.LAGGING_LINK_BYTES // finish() sends the whole audio at once
            controller.release()
            ports.asyncDone!!(Result.failure(ApiException(500, "x")))
        }, listOf("سلام"), Ended.IDLE, noted = true),

        Row("whole-audio send failed with no text: nothing is written and it failed", {
            controller.press()
            ports.listener!!.onOpen()
            ports.frameSink!!(ByteArray(64_000), 64_000)
            ports.session.unsent = DictationController.LAGGING_LINK_BYTES
            controller.release()
            ports.asyncDone!!(Result.failure(ApiException(500, "x")))
        }, emptyList(), Ended.FAILED, noted = false),
    )

    @Test fun `what was written and how the dictation ended, for every ending`() {
        for (row in rows()) {
            fresh()
            row.drive()
            assertEquals("${row.name}: written", row.written, ports.committed)
            val state = controller.state
            when (row.ended) {
                Ended.IDLE -> assertEquals("${row.name}: state", DictationState.Idle, state)
                Ended.FAILED -> assertTrue("${row.name}: state $state", state is DictationState.Failed)
            }
            assertEquals("${row.name}: note shown", row.noted, ports.notices.isNotEmpty())
            assertEquals("${row.name}: failure reported", row.ended == Ended.FAILED, failedReports.isNotEmpty())
        }
    }

    // Owner-visible rule: a server error with text still closes that link, so its late words cannot land anywhere.
    @Test fun `a server error with text closes the link and drops its late words`() {
        fresh()
        recordAndLetGo(ServerMessage.Final("سلام"))
        val session = ports.session
        speak(ServerMessage.Error("Realtime session failed"))
        assertTrue("link cancelled", session.cancelled)
        speak(ServerMessage.Final("دنیا"), ServerMessage.Finished("tr1"))
        assertEquals(listOf("سلام"), ports.committed)
    }
}
