package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Owner, 22 Dec 2026: «وسط دیکته متنی که نوشته شده یک‌دفعه پاک می‌شود و می‌پرد. تا مطمئن نشدی چیزی را پاک نکن؛ مثلاً
 * دو بسته از سونیکس صبر کن». Each test replays the messages of the live link as the server sends them (toolkit
 * app/apps/transcribe/realtime.py, normalize_soniox_message: one answer of the recogniser comes as a «final» and then a
 * «partial» message) and reads every live text the person was shown. Words shown are taken out only when a second
 * answer in a row has them gone; new words and a changed word show at once; the end of the dictation writes the
 * recogniser's own text once.
 */
class DictationStableTextTest {
    private lateinit var ports: FakePorts
    private lateinit var states: MutableList<DictationState>
    private var cleanupOn = false
    private lateinit var controller: DictationController

    @Before
    fun setUp() {
        ports = FakePorts()
        states = mutableListOf()
        cleanupOn = false
        controller = DictationController(ports, { cleanupOn }, { states.add(it) })
    }

    private fun say(vararg messages: ServerMessage) = messages.forEach { ports.listener!!.onMessage(it) }

    private fun start() {
        controller.press()
        ports.listener!!.onOpen()
    }

    /** Every live text the person was shown, in order. */
    private val shown: List<String>
        get() = states.mapNotNull {
            when (it) {
                is DictationState.Recording -> it.live
                is DictationState.Finishing -> it.live
                else -> null
            }
        }

    private val now: String get() = shown.last()

    /** The records of held and removed words ([DictationPorts.timing]). */
    private val counts get() = ports.timings.filter { "live_shrinks_held" in it }

    // ---- Cause 1: one answer of the recogniser is two messages; between them the words not yet final were gone ------

    @Test
    fun `the final and the partial of one answer never take the last words out and put them back`() {
        start()
        say(ServerMessage.Partial("سلام من امروز میام"))
        // One answer: the first two words are final now, the others are still open and one more came.
        say(ServerMessage.Final("سلام من "), ServerMessage.Partial("امروز میام خونه"))
        assertEquals("سلام من امروز میام خونه", now)
        assertFalse("the words were never cut back to the final ones: $shown", shown.any { it.trim() == "سلام من" })
    }

    @Test
    fun `an answer that is still shorter in its second answer is shown whole, never as its final half`() {
        start()
        say(ServerMessage.Partial("یک دو سه چهار پنج شش"))
        say(ServerMessage.Final("یک "), ServerMessage.Partial("دو سه"))
        assertEquals("the first shorter answer is held back", "یک دو سه چهار پنج شش", now)
        say(ServerMessage.Final("دو "), ServerMessage.Partial("سه چهار"))
        assertEquals("the second one in a row is shown", "یک دو سه چهار", now)
        assertFalse("its final half alone was never shown: $shown", shown.any { it.trim() == "یک دو" })
    }

    // ---- Cause 2: words not yet final go for one answer and come back ---------------------------------------------

    @Test
    fun `last words that are gone for one answer and back in the next are never taken out`() {
        start()
        say(ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"), ServerMessage.Partial("یک دو سه چهار پنج"))
        assertEquals(listOf("", "یک دو سه چهار", "یک دو سه چهار", "یک دو سه چهار پنج"), shown)
    }

    @Test
    fun `last words gone in two answers in a row are taken out`() {
        start()
        say(ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"))
        assertEquals("یک دو سه چهار", now)
        say(ServerMessage.Partial("یک دو"))
        assertEquals("یک دو", now)
    }

    @Test
    fun `the second answer need not be the same text - it only has to be shorter too`() {
        start()
        say(ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"), ServerMessage.Partial("یک دو شش"))
        assertEquals("یک دو شش", now)
    }

    @Test
    fun `letters cut from the end of the last word are held back like words`() {
        start()
        say(ServerMessage.Partial("من می‌خواهم"), ServerMessage.Partial("من می‌خوا"))
        assertEquals("من می‌خواهم", now)
        say(ServerMessage.Partial("من می‌خواستم"))
        assertEquals("من می‌خواستم", now)
    }

    @Test
    fun `new words and a changed word show at once`() {
        start()
        say(ServerMessage.Partial("من فردا میان"))
        say(ServerMessage.Partial("من فردا میام"))
        assertEquals("a changed word", "من فردا میام", now)
        say(ServerMessage.Partial("من فردا رفتم"))
        assertEquals("a changed word of fewer letters", "من فردا رفتم", now)
        say(ServerMessage.Partial("من فردا رفتم خونه"))
        assertEquals("a new word", "من فردا رفتم خونه", now)
        say(ServerMessage.Final("من فردا رفتم خانه. "))
        assertEquals("the final words in their place", "من فردا رفتم خانه. ", now)
        assertTrue("nothing was held back", counts.isEmpty())
    }

    // ---- A final answer with no partial after it, and silence -----------------------------------------------------

    @Test
    fun `a shorter final answer with nothing after it is shown once the link has stayed quiet`() {
        start()
        say(ServerMessage.Progress(500), ServerMessage.Partial("یک دو سه چهار"))
        say(ServerMessage.Final("یک دو"))
        assertEquals("یک دو سه چهار", now)
        ports.clockMs += LiveTextStabiliser.SETTLE_MS - 100
        say(ServerMessage.Progress(1000))
        assertEquals("not yet", "یک دو سه چهار", now)
        ports.clockMs += 200
        say(ServerMessage.Progress(1500))
        assertEquals("the link is alive and sent no other words: the final answer stands", "یک دو", now)
    }

    // ---- Cause 3: a new link starts the text over ----------------------------------------------------------------

    @Test
    fun `a new link after a lost one does not empty the words - its text takes their place when it has caught up`() {
        start()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        say(ServerMessage.Final("یک دو سه چهار "))
        ports.listener!!.onFailure(RuntimeException("Connection reset"))
        assertEquals("a second link", 2, ports.openCount)
        ports.listener!!.onOpen()
        say(ServerMessage.Partial("یک"), ServerMessage.Partial("یک دو"), ServerMessage.Partial("یک دو سه"))
        assertEquals("the words of the first link stay while the new link hears the recording again", "یک دو سه چهار ", now)
        say(ServerMessage.Partial("یک دو سه چهار پنج"))
        assertEquals("یک دو سه چهار پنج", now)
        assertFalse("never cut back: $shown", shown.any { it == "یک" || it == "یک دو" || it == "یک دو سه" })
        assertFalse("never emptied, on any surface: $shown", "" in shown.dropWhile { it.isEmpty() })
        assertFalse("the bubble's rule: words were heard", controller.heardNothing())
    }

    // Review of 19214b52: the second stall gives the recording to the phone's engine; the words stay there too.
    @Test
    fun `the phone's engine after two stalls does not empty the words either`() {
        ports.phoneAvailable = true
        start()
        say(ServerMessage.Progress(100), ServerMessage.Final("یک دو سه چهار "))
        ports.frameSink!!(ByteArray(160_000) { 1 }, 160_000) // five seconds the server did not hear
        ports.clockMs += DictationController.STALL_MS + 1_000
        ports.runDelayed() // the first stall: a new link
        assertEquals(2, ports.openCount)
        ports.listener!!.onOpen()
        ports.clockMs += DictationController.FIRST_PROGRESS_MS + 1_000
        ports.runDelayed() // the second: the phone's engine
        assertEquals(1, ports.phoneOpened)
        assertEquals("یک دو سه چهار ", now)
        assertFalse("never emptied: $shown", "" in shown.dropWhile { it.isEmpty() })
        ports.phoneListener!!.onMessage(ServerMessage.Partial("یک دو سه چهار پنج"))
        assertEquals("یک دو سه چهار پنج", now)
    }

    // Review of 19214b52: a new link that sends no words must not empty the words, or Enter finds nothing to write.
    @Test
    fun `a new link that stays quiet past the time keeps the words - Enter still writes them`() {
        start()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        say(ServerMessage.Final("یک دو سه چهار "))
        ports.listener!!.onFailure(RuntimeException("Connection reset"))
        ports.listener!!.onOpen()
        ports.clockMs += LiveTextStabiliser.CATCH_UP_MS + LiveTextStabiliser.SETTLE_MS + 1
        say(ServerMessage.Progress(20))
        assertEquals("یک دو سه چهار ", now)
        assertTrue(controller.acceptNow())
        assertEquals(listOf("یک دو سه چهار"), ports.committed)
    }

    @Test
    fun `a new link whose text still grows keeps the words past the time`() {
        start()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        say(ServerMessage.Final("یک دو سه چهار "))
        ports.listener!!.onFailure(RuntimeException("Connection reset"))
        ports.listener!!.onOpen()
        say(ServerMessage.Partial("یک"))
        ports.clockMs += LiveTextStabiliser.CATCH_UP_MS - 1
        say(ServerMessage.Partial("یک دو"))
        ports.clockMs += LiveTextStabiliser.CATCH_UP_MS - 1
        say(ServerMessage.Partial("یک دو سه"))
        assertEquals("یک دو سه چهار ", now)
    }

    @Test
    fun `a new link that does not catch up in time shows its own text`() {
        start()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        say(ServerMessage.Final("یک دو سه چهار "))
        ports.listener!!.onFailure(RuntimeException("Connection reset"))
        ports.listener!!.onOpen()
        say(ServerMessage.Partial("یک دو"))
        ports.clockMs += LiveTextStabiliser.CATCH_UP_MS + 1
        say(ServerMessage.Partial("یک دو"))
        assertEquals("its text did not grow in all that time", "یک دو", now)
        controller.release()
        say(ServerMessage.Finished(null))
        assertEquals("counted as words taken out", listOf(mapOf<String, Any?>("live_shrinks_held" to 1, "live_shrinks_shown" to 1)), counts)
    }

    // ---- The end of the dictation: nothing lost, nothing twice, the recogniser's end wins -------------------------

    @Test
    fun `a stop while shorter words are held back - the recogniser's finished text is written once`() {
        start()
        say(ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"))
        controller.release()
        assertEquals("the stop itself takes nothing out", "یک دو سه چهار", now)
        say(ServerMessage.Final("یک دو سه."), ServerMessage.Finished(null))
        assertEquals(listOf("یک دو سه."), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `Enter while shorter words are held back writes the words on the screen`() {
        start()
        say(ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"))
        assertTrue(controller.acceptNow())
        assertEquals(listOf("یک دو سه چهار"), ports.committed)
    }

    @Test
    fun `a server error while shorter words are held back keeps the words on the screen`() {
        start()
        say(ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"))
        say(ServerMessage.Error("408: timeout"))
        assertEquals(listOf("یک دو سه چهار"), ports.committed)
    }

    @Test
    fun `a cancel while shorter words are held back keeps the words on the screen in recent dictations`() {
        start()
        say(ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"))
        controller.release()
        assertTrue(controller.cancelProcessing())
        ports.runDelayed() // the undo window passes
        assertEquals(listOf("یک دو سه چهار"), ports.heard)
        assertTrue("nothing written", ports.committed.isEmpty())
    }

    @Test
    fun `the words written at the stop are the words on the screen, and a shorter text after it waits for the end`() {
        ports.earlyOn = true
        start()
        say(ServerMessage.Progress(1_000_000), ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"))
        controller.release()
        assertEquals("یک دو سه چهار", ports.field)
        say(ServerMessage.Final("یک دو سه."))
        assertEquals("a shorter text is not written over the words before the end", "یک دو سه چهار", ports.field)
        say(ServerMessage.Finished(null))
        assertEquals("the end: the recogniser's text, once", "یک دو سه.", ports.field)
        assertEquals(listOf("یک دو سه."), ports.replaced)
    }

    @Test
    fun `words that come after the stop are still written at once`() {
        ports.earlyOn = true
        start()
        say(ServerMessage.Progress(1_000_000), ServerMessage.Partial("یک دو"))
        controller.release()
        say(ServerMessage.Final("یک دو سه"))
        assertEquals(listOf("یک دو سه"), ports.grown)
        say(ServerMessage.Finished(null))
        assertEquals("یک دو سه", ports.field)
    }

    // ---- The count for the events: how often, never what ---------------------------------------------------------

    @Test
    fun `the dictation says how often words were held back and how often they were taken out - numbers only`() {
        start()
        // Held back and never taken out; then held back and taken out by the second answer.
        say(ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"), ServerMessage.Partial("یک دو سه چهار پنج"))
        say(ServerMessage.Partial("یک دو"), ServerMessage.Partial("یک دو"))
        controller.release()
        say(ServerMessage.Finished(null))
        assertEquals(listOf(mapOf<String, Any?>("live_shrinks_held" to 2, "live_shrinks_shown" to 1)), counts)
    }

    @Test
    fun `a dictation with nothing held back sends no such count, and the next dictation starts its count again`() {
        start()
        say(ServerMessage.Partial("یک دو سه چهار"), ServerMessage.Partial("یک دو"))
        controller.release()
        say(ServerMessage.Finished(null))
        assertEquals(1, counts.size)
        start()
        say(ServerMessage.Partial("سلام"), ServerMessage.Final("سلام دنیا"))
        controller.release()
        say(ServerMessage.Finished(null))
        assertEquals("the second dictation held nothing back", 1, counts.size)
        assertEquals(listOf("یک دو", "سلام دنیا"), ports.committed)
    }
}
