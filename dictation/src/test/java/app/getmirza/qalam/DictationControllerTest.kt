package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DictationControllerTest {
    private lateinit var ports: FakePorts
    private lateinit var states: MutableList<DictationState>
    private var cleanupOn = true
    private lateinit var controller: DictationController

    @Before
    fun setUp() {
        ports = FakePorts()
        states = mutableListOf()
        cleanupOn = true
        controller = DictationController(ports, { cleanupOn }, { states.add(it) })
    }

    private fun speak(vararg messages: ServerMessage) = messages.forEach { ports.listener!!.onMessage(it) }

    @Test
    fun `one link record per dictation says how the audio travelled, without any text`() {
        cleanupOn = false
        controller.press()
        ports.listener!!.onOpen()
        controller.release()
        speak(ServerMessage.Final("دنیا"), ServerMessage.Finished("task-7"), ServerMessage.Finished("task-7"))
        val record = ports.links.single()
        assertEquals("live", record["path"])
        assertTrue("connect_ms" in record)
        assertTrue(record.values.none { it.toString().contains("دنیا") })
    }

    // Review of alpha63, finding 3 (toolkit v0.1.184, app/apps/transcribe/realtime.py): with `cleanup: true` the live
    // link's finals stay raw (the server cleans the finished parts beside them); the text is cleaned once, by
    // /dictation/cleanup named with the link's task, whose parts are then ready. The live text is never taken as cleaned.
    @Test
    fun `the live text stays raw and is cleaned once, by the cleanup call naming the link's task`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("خب سلام "))
        controller.release()
        speak(ServerMessage.Final("دنیا"), ServerMessage.Finished("task-7"))
        assertEquals("one cleanup, with the raw text and the task", "خب سلام دنیا" to "task-7", ports.cleanupArgs)
        assertTrue("nothing written before the cleanup answers", ports.committed.isEmpty())
        ports.cleanupDone!!(Result.success("سلام دنیا."))
        assertEquals(listOf("سلام دنیا."), ports.committed)
    }

    // Trello «نقطه و ویرگول زائد دیکته» (21 Dec 2026): marks the recogniser stacks at a pause are not written, and are not
    // sent to the cleanup either; a single mark stays.
    @Test
    fun `stacked marks of the recogniser reach neither the cleanup nor the field`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام،"), ServerMessage.Final("، فردا میام."))
        controller.release()
        speak(ServerMessage.Final(" . بعد حرف می‌زنیم."), ServerMessage.Finished("task-8"))
        assertEquals("سلام، فردا میام. بعد حرف می‌زنیم.", ports.cleanupArgs?.first)
        ports.cleanupDone!!(Result.success("سلام، فردا میام.. بعد حرف می‌زنیم."))
        assertEquals("the count of marks taken out of the raw text, for the events", 2, ports.timings.single()["marks_removed"])
        assertEquals(listOf("سلام، فردا میام. بعد حرف می‌زنیم."), ports.committed)
    }

    @Test
    fun `stacked marks are not written with the cleanup off either`() {
        cleanupOn = false
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام. "))
        controller.release()
        speak(ServerMessage.Final(". خوبی؟"), ServerMessage.Finished(null))
        assertEquals(listOf("سلام. خوبی؟"), ports.committed)
    }

    // Owner, 4 Dec: no internet (the link never opens) and the offline model is on the phone: the same recording goes on
    // the phone's engine, with the audio said so far replayed into it. Nothing shows as failed.

    // Card 117 (14 Dec): with the internet on, one failed open (a DNS miss through a VPN, a reset) moved the whole
    // dictation to the phone's engine, which writes no punctuation. The server is tried again first.
    @Test
    fun `online, the first open fails once - the server is tried again, the phone is not used`() {
        ports.phoneAvailable = true
        controller.press()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        ports.listener!!.onFailure(RuntimeException("Connection reset"))

        assertEquals("the phone is not used for one failed open", 0, ports.phoneOpened)
        assertEquals("a second server link", 2, ports.openCount)
        assertEquals("the audio said so far goes to the new link", 640, ports.session.audio.size())
        assertEquals(DictationState.Recording(""), controller.state)
    }

    @Test
    fun `online, the link never opens after every retry - the phone's engine takes the recording`() {
        ports.phoneAvailable = true
        controller.press()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        repeat(DictationController.MAX_RETRIES) { ports.listener!!.onFailure(RuntimeException("no route to host")) }

        assertEquals("one phone session", 1, ports.phoneOpened)
        assertEquals("the audio said so far is replayed", 640, ports.phoneSession.audio.size())
        assertEquals(DictationState.Recording(""), controller.state)
    }

    @Test
    fun `the link never opens and the phone has its model - the same recording goes on the phone with the audio said so far`() {
        ports.phoneAvailable = true
        ports.internet = false
        controller.press()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        ports.listener!!.onFailure(RuntimeException("no route to host"))

        assertEquals("one phone session", 1, ports.phoneOpened)
        assertEquals("the audio said so far is replayed", 640, ports.phoneSession.audio.size())
        assertEquals(DictationState.Recording(""), controller.state)
        assertEquals("no second server link", 1, ports.openCount)

        ports.phoneListener!!.onOpen()
        ports.frameSink!!(ByteArray(640) { 2 }, 640)
        assertEquals("later audio goes to the phone's engine too", 1280, ports.phoneSession.audio.size())
        ports.phoneListener!!.onMessage(ServerMessage.Final("سلام"))
        assertEquals(DictationState.Recording("سلام"), controller.state)
    }

    @Test
    fun `the link never opens with no internet and no model on the phone - one clear line at once, no retries`() {
        ports.internet = false
        controller.press()
        ports.listener!!.onFailure(RuntimeException("no route to host"))

        val failed = controller.state as DictationState.Failed
        assertEquals(NoInternet.needsModel(), failed.message)
        assertEquals("no_internet", failed.code)
        assertEquals("no second server link", 1, ports.openCount)
    }

    @Test
    fun `quick release while offline before link opens still sets no_internet without sending whole audio`() {
        ports.internet = false
        controller.press()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        controller.release()
        assertEquals(DictationState.Finishing(DictationController.CONNECTING_AFTER_RELEASE), controller.state)

        ports.listener!!.onFailure(RuntimeException("no route to host"))

        val failed = controller.state as DictationState.Failed
        assertEquals(NoInternet.needsModel(), failed.message)
        assertEquals("no_internet", failed.code)
        assertEquals("nothing is sent to the server when offline", null, ports.asyncAudio)
    }

    @Test
    fun `a link that dropped after it opened is retried with the server, not moved to the phone`() {
        ports.phoneAvailable = true
        controller.press()
        ports.listener!!.onOpen()
        ports.listener!!.onFailure(RuntimeException("net"))

        assertEquals("the phone is not used for a dropped link", 0, ports.phoneOpened)
        assertEquals("the server is tried again", 2, ports.openCount)
    }

    // Review of 4 Dec, finding 4: the person let go before the link failed. The recording is whole and on the phone, so
    // the phone's engine writes it; nothing goes to the server.
    @Test
    fun `let go before the link failed and the phone has its model - the kept audio is written on the phone, not sent`() {
        ports.phoneAvailable = true
        cleanupOn = false
        controller.press()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        controller.release()
        assertEquals(DictationState.Finishing(DictationController.CONNECTING_AFTER_RELEASE), controller.state)
        ports.listener!!.onFailure(RuntimeException("no route to host"))

        assertEquals("one phone session", 1, ports.phoneOpened)
        assertEquals("the whole recording is replayed", 640, ports.phoneSession.audio.size())
        assertTrue("the phone's engine is told the audio is complete", ports.phoneSession.ended)
        assertEquals("the note of the server link is gone", DictationState.Finishing(""), controller.state)

        ports.phoneListener!!.onOpen()
        ports.phoneListener!!.onMessage(ServerMessage.Final("سلام"))
        ports.phoneListener!!.onMessage(ServerMessage.Finished(null))
        ports.runDelayed() // the wait for the server link is over: it sends nothing now
        assertEquals(listOf("سلام"), ports.committed)
        assertEquals("nothing is sent to the server", null, ports.asyncAudio)
        assertEquals("no second server link", 1, ports.openCount)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `let go after the link opened and it then failed - the audio goes to the server, never to the phone too`() {
        ports.phoneAvailable = true
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(640) { 1 }, 640)
        controller.release()
        ports.listener!!.onFailure(RuntimeException("net"))

        assertEquals("the phone is not used once a server session opened", 0, ports.phoneOpened)
        assertEquals(640, ports.asyncAudio!!.size)
    }

    // Review 2 of 4 Dec: a link that opened once may have been heard by the server; a later link of the same recording
    // that does not open is retried with the server, and the phone never writes the same audio too.
    @Test
    fun `the link opened once, dropped, and the next one never opens - the phone is not used`() {
        ports.phoneAvailable = true
        controller.press()
        ports.listener!!.onOpen()
        ports.listener!!.onFailure(RuntimeException("net"))
        assertEquals("a second server link", 2, ports.openCount)
        ports.listener!!.onFailure(RuntimeException("no route to host"))

        assertEquals("the phone is not used once a server session opened", 0, ports.phoneOpened)
        assertEquals("the server is tried again", 3, ports.openCount)
    }

    // Review 3 of 4 Dec: the internet went away in the middle of the speech. The recording goes on with the usual
    // retries; «get the offline model» is for a recording whose link never opened at all.
    @Test
    fun `the link opened once and the internet then went away - the recording goes on, it never fails mid-speech`() {
        ports.phoneAvailable = true
        controller.press()
        ports.listener!!.onOpen()
        ports.internet = false
        repeat(DictationController.MAX_RETRIES) {
            ports.listener!!.onFailure(RuntimeException("no route to host"))
            assertTrue("still recording: ${controller.state}", controller.state is DictationState.Recording || controller.state is DictationState.AsyncRecording)
        }
        // Owner, 28 Dec 2026: when no way to the server is left, the phone's own engine takes it (was: kept and sent at the end).
        assertEquals(1, ports.phoneOpened)
        assertTrue("the recording goes on without the link: ${controller.state}", controller.state is DictationState.Recording)
        assertTrue("the microphone is still on", ports.micOn)
    }

    @Test
    fun `happy path commits cleaned text`() {
        controller.press()
        ports.listener!!.onOpen()
        assertTrue(ports.micOn)
        speak(ServerMessage.Final("خب سلام "), ServerMessage.Partial("دنیا"))
        assertEquals(DictationState.Recording("خب سلام دنیا"), controller.state)

        controller.release()
        assertTrue(!ports.micOn)
        assertTrue(ports.session.ended)
        speak(ServerMessage.Final("دنیا"), ServerMessage.Finished("tr1"))

        assertEquals(DictationState.Cleaning, controller.state)
        assertEquals("خب سلام دنیا" to "tr1", ports.cleanupArgs)
        ports.cleanupDone!!(Result.success("سلام دنیا."))

        assertEquals(listOf("سلام دنیا."), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `the wait after letting go is reported step by step with the task id`() {
        ports.clockMs = 1_000
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        ports.clockMs = 5_000
        controller.release()
        ports.clockMs = 5_400
        speak(ServerMessage.Finished("tr7"))
        ports.clockMs = 6_100
        ports.cleanupDone!!(Result.success("سلام."))

        val t = ports.timings.single()
        assertEquals("tr7", t["task_uid"])
        assertEquals(400L, t["release_to_finished_ms"])
        assertEquals(700L, t["cleanup_ms"])
        assertEquals(1_100L, t["release_to_text_ms"])
        assertEquals(true, t["cleanup_ok"])
    }

    @Test
    fun `cleanup failure still inserts raw text`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        controller.release()
        speak(ServerMessage.Finished(null))
        ports.cleanupDone!!(Result.failure(ApiException(402, "اعتبار کافی نیست")))

        assertEquals(listOf("سلام"), ports.committed)
        assertTrue(controller.state is DictationState.Failed)
    }

    private fun withCommands() {
        controller = DictationController(ports, { cleanupOn }, { states.add(it) }, matchCommand = VoiceCommands::match)
    }

    @Test
    fun `a voice command runs from the finished raw text, without the server cleanup`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("خط بعد."))
        controller.release()
        speak(ServerMessage.Finished("tr1"))

        assertEquals(null, ports.cleanupArgs)
        assertEquals(listOf(VoiceCommand.NEW_LINE), ports.commands)
        assertTrue("a command writes no text", ports.committed.isEmpty())
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `a command from the whole-audio path runs too, before any cleanup`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(64_000), 64_000)
        controller.release()
        ports.runDelayed() // no end from the link: the whole audio goes as one file
        ports.asyncDone!!(Result.success("نقطه."))
        assertEquals(null, ports.cleanupArgs)
        assertEquals(listOf(VoiceCommand.PERIOD), ports.commands)
    }

    // Review 1, finding 2 (26 Nov; decision 2): only a completed raw result can be a command.
    @Test
    fun `a partial result delivered on a server error is text, never a command`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Partial("خط بعد")) // the person was saying «خط بعدی را بخوان»
        speak(ServerMessage.Error("Realtime session failed"))
        assertTrue("no command", ports.commands.isEmpty())
        assertEquals(listOf("خط بعد"), ports.committed)
    }

    @Test
    fun `cleanup output that reads as a command is text`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("نقطه نقطه"))
        controller.release()
        speak(ServerMessage.Finished("tr1"))
        ports.cleanupDone!!(Result.success("نقطه"))
        assertTrue(ports.commands.isEmpty())
        assertEquals(listOf("نقطه"), ports.committed)
    }

    @Test
    fun `the batch path after a failed link writes the partial text, never a command`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(64_000), 64_000)
        speak(ServerMessage.Partial("خط بعد"))
        controller.release()
        ports.runDelayed()
        ports.runDelayed()
        ports.asyncDone?.invoke(Result.failure(java.io.IOException("down")))
        assertTrue(ports.commands.isEmpty())
    }

    // Review 2, finding 1 (26 Nov): a closed link or a timeout is not the recogniser's end; its text is text only.
    @Test
    fun `partial command prefix, release, then the link closes is text, never a command`() {
        withCommands()
        cleanupOn = false
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Partial("خط بعد")) // the start of «خط بعدی را بخوان»
        controller.release()
        ports.listener!!.onClosed()
        assertTrue("no command", ports.commands.isEmpty())
        assertEquals(listOf("خط بعد"), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `partial command prefix, release, then no end before the wait runs out is text, never a command`() {
        withCommands()
        cleanupOn = false
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Partial("نقطه"))
        controller.release()
        repeat(3) { ports.runDelayed() }
        assertTrue("no command", ports.commands.isEmpty())
        assertEquals(listOf("نقطه"), ports.committed)
    }

    // Review 3, finding 4 (26 Nov): the recogniser's end does not make a partial final. This test expected a command
    // here until review 3; a partial followed by the end, with no final transcript, is text.
    @Test
    fun `a partial followed by the recogniser's end, with no final, is text, never a command`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Partial("خط بعد"))
        controller.release()
        speak(ServerMessage.Finished(null))
        assertTrue("no command", ports.commands.isEmpty())
        assertEquals("خط بعد", ports.cleanupArgs?.first)
    }

    @Test
    fun `the same words as a final transcript, after the person's stop, are a command`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Partial("خط بعد"))
        controller.release()
        speak(ServerMessage.Final("خط بعد"), ServerMessage.Finished(null))
        assertEquals(listOf(VoiceCommand.NEW_LINE), ports.commands)
        assertTrue(ports.committed.isEmpty())
    }

    // Review 3, finding 4 (26 Nov): a command needs a final transcript, nothing unresolved, and the person's own stop.
    @Test
    fun `a final with an unresolved tail at the recogniser's end is text, never a command`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("خط بعد"), ServerMessage.Partial(" را"))
        controller.release()
        speak(ServerMessage.Finished(null))
        assertTrue("no command", ports.commands.isEmpty())
        assertEquals("خط بعد را", ports.cleanupArgs?.first)
    }

    @Test
    fun `a microphone failure ends the recording as text, never a command`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("خط بعد")) // the microphone was taken while the person said «خط بعدی را بخوان»
        ports.errorSink!!(IllegalStateException("mic taken by a call"))
        speak(ServerMessage.Finished(null))
        assertTrue("no command", ports.commands.isEmpty())
        assertEquals("خط بعد", ports.cleanupArgs?.first)
    }

    @Test
    fun `a microphone failure before the whole-audio answer is text, never a command`() {
        withCommands()
        cleanupOn = false
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(64_000), 64_000)
        ports.errorSink!!(IllegalStateException("mic taken by a call"))
        ports.runDelayed() // no end from the link: the whole audio goes as one file
        ports.asyncDone!!(Result.success("نقطه."))
        assertTrue("no command", ports.commands.isEmpty())
        assertEquals(listOf("نقطه."), ports.committed)
    }

    @Test
    fun `the recogniser's end without the person's stop is text, never a command`() {
        withCommands()
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("خط بعد"), ServerMessage.Finished(null))
        assertTrue("no command", ports.commands.isEmpty())
        assertEquals("خط بعد", ports.cleanupArgs?.first)
    }

    // Owner, 1 Dec (flow screen 10): when the gift or the package is used up the keyboard says so and offers the
    // subscriptions and the free offline dictation; it must know the failure is "no credit", not a broken link.
    @Test
    fun `a refusal for no credit is marked, so the keyboard can offer the ways on`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Error("x", code = "insufficient_quota"))
        val failed = controller.state as DictationState.Failed
        assertTrue("marked as no credit", failed.noCredit)
        assertEquals(DictationState.NO_CREDIT_TEXT, failed.message)
    }

    // Review of the first-run branch (1 Dec, finding 5): the one-file send after a lost link is refused the same way
    // (HTTP 402); the keyboard must offer the same two ways on, not a plain message.
    @Test
    fun `a refusal for no credit on the one-file send is marked too`() {
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(64_000), 64_000)
        controller.release()
        ports.runDelayed()
        ports.asyncDone!!(Result.failure(ApiException(402, "اعتبار کافی نیست")))
        val failed = controller.state as DictationState.Failed
        assertTrue("marked as no credit", failed.noCredit)
        assertEquals(DictationState.NO_CREDIT_TEXT, failed.message)
    }

    // Finding 6: Qalam and the bubble share this text; Qalam users have coins, not a gift.
    @Test
    fun `the no-credit text never speaks of a gift`() {
        val before = AppIdentity.source
        try {
            for (source in listOf("mirza-qalam", "mirza-keyboard")) {
                AppIdentity.source = source
                assertTrue(DictationState.NO_CREDIT_TEXT, "هدیه" !in DictationState.NO_CREDIT_TEXT)
            }
            AppIdentity.source = "mirza-keyboard"
            assertTrue(DictationState.NO_CREDIT_TEXT.startsWith("زمان دیکته‌ی آنلاین شما تمام شد."))
            assertTrue("the keyboard apps say the ways on", "آفلاین" in DictationState.NO_CREDIT_TEXT)
        } finally {
            AppIdentity.source = before
        }
    }

    // Finding 3: once the person chose offline, the no-credit failure is over; a redraw must not bring it back.
    @Test
    fun `choosing offline after no credit clears the failure`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Error("x", code = "insufficient_quota"))
        controller.clearFailure()
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `other server errors are not marked as no credit`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Error("Audio buffer exceeds limit"))
        assertEquals(false, (controller.state as DictationState.Failed).noCredit)
    }

    // Review 1, finding 6 (26 Nov; decision 7): the server refuses the whole session when the merged hints overflow.
    @Test
    fun `a session refused while hints were sent is tried once again without hints`() {
        ports.hintsOn = true
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(3_200), 3_200)
        val first = ports.openCount
        speak(ServerMessage.Error("Realtime session failed"))
        assertEquals("hints dropped once", 1, ports.hintsDropped)
        assertEquals("a new link", first + 1, ports.openCount)
        assertTrue("the recorded audio is sent again", ports.session.frames > 0)
        assertTrue(controller.state is DictationState.Recording)
        speak(ServerMessage.Error("Realtime session failed"))
        assertEquals("only once", 1, ports.hintsDropped)
        assertTrue("later errors move it to the next link", controller.state is DictationState.Recording)
        assertEquals(first + 2, ports.openCount)
    }

    @Test
    fun `a session refused after letting go, with hints, sends the whole audio without them`() {
        ports.hintsOn = true
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(64_000), 64_000)
        controller.release()
        speak(ServerMessage.Error("Realtime session failed"))
        assertEquals(1, ports.hintsDropped)
        assertTrue("whole audio sent", ports.asyncAudio != null)
    }

    @Test
    fun `a session error with no hints fails as before`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Error("Realtime session failed"))
        assertEquals(0, ports.hintsDropped)
        assertTrue(controller.state is DictationState.Failed)
    }

    @Test
    fun `cleanup disabled inserts raw text directly`() {
        cleanupOn = false
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        controller.release()
        speak(ServerMessage.Finished("tr1"))

        assertEquals(null, ports.cleanupArgs)
        assertEquals(listOf("سلام"), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `release while connecting stops right after open`() {
        controller.press()
        controller.release()
        // State remains Recording while connection pending; the release is remembered internally.
        ports.listener!!.onOpen()

        assertTrue(ports.session.ended)
        assertTrue(!ports.micOn)
        assertTrue(controller.state is DictationState.Finishing)
    }

    @Test
    fun `empty transcript fails without committing`() {
        controller.press()
        ports.listener!!.onOpen()
        controller.release()
        speak(ServerMessage.Finished("tr1"))

        assertTrue(ports.committed.isEmpty())
        assertEquals(DictationState.Failed("صدایی شنیده نشد", action = DictationState.FailAction.RETRY, code = "no_speech"), controller.state)
    }

    @Test
    fun `mic failure fails and cancels socket`() {
        ports.micAvailable = false
        controller.press()
        ports.listener!!.onOpen()

        assertTrue(controller.state is DictationState.Failed)
        assertTrue(ports.session.cancelled)
    }

    @Test
    fun `unauthorized socket asks to sign in again`() {
        controller.press()
        ports.listener!!.onFailure(ApiException(401, "unauthorized"))
        // Signed out (401): the panel offers «ورود», not «دوباره» (alpha62).
        assertEquals(DictationState.Failed(UserErrors.SIGNED_OUT, signIn = true, code = "http_401"), controller.state)
    }

    @Test
    fun `server error message fails session`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Error("Audio buffer exceeds limit"))
        assertEquals(DictationState.Failed("دیکته انجام نشد. " + UserErrors.UNKNOWN, action = DictationState.FailAction.RETRY, code = "server_error"), controller.state)
        assertTrue(!ports.micOn)
    }

    @Test
    fun `cancel during cleaning drops late result`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        controller.release()
        speak(ServerMessage.Finished(null))
        controller.cancel()
        ports.cleanupDone!!(Result.success("سلام."))

        assertTrue(ports.committed.isEmpty())
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `press is ignored while busy and allowed after failure`() {
        controller.press()
        val first = ports.openCount
        controller.press()
        assertEquals(first, ports.openCount)

        ports.listener!!.onFailure(ApiException(401, "unauthorized"))
        controller.press()
        assertEquals(first + 1, ports.openCount) // original and one fresh press after failure
    }

    @Test
    fun `audio frames go to the session`() {
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(4), 4)
        assertEquals(1, ports.session.frames)
    }

    // ——— One attempt, one charge (owner, 2026-11-12) ———

    @Test
    fun `every link and the batch fallback of one dictation carry one attempt id`() {
        controller.press()
        ports.frameSink!!(ByteArray(20_000), 20_000)
        ports.listener!!.onFailure(RuntimeException("net")) // retry: a second link
        ports.listener!!.onOpen()
        controller.release()
        ports.runDelayed() // no text came: the whole audio goes as one batch task

        assertEquals(2, ports.sessionAttempts.size)
        val attempt = ports.sessionAttempts.first()
        assertTrue(attempt.isNotBlank())
        assertEquals(listOf(attempt, attempt), ports.sessionAttempts)
        assertEquals(attempt, ports.asyncAttempt)
    }

    @Test
    fun `a new dictation is a new attempt`() {
        controller.press()
        ports.listener!!.onOpen()
        controller.cancel()
        controller.press()

        assertEquals(2, ports.sessionAttempts.toSet().size)
    }

    // ——— Connection retry tests ———

    @Test
    fun `first connection failure retries without stopping mic`() {
        controller.press()
        assertTrue(ports.micOn)
        val firstSession = ports.session

        // First failure — should retry
        ports.listener!!.onFailure(RuntimeException("connection reset"))

        // Mic must still be on
        assertTrue(ports.micOn)
        // Should have opened a second session
        assertEquals(2, ports.openCount)
        // Old session cancelled
        assertTrue(firstSession.cancelled)
        // State stays Recording
        assertTrue(controller.state is DictationState.Recording)
    }

    @Test
    fun `retry succeeds on second attempt continues normally`() {
        controller.press()
        // First failure
        ports.listener!!.onFailure(RuntimeException("net"))
        assertEquals(2, ports.openCount)
        assertTrue(ports.micOn)

        // Second attempt succeeds
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        controller.release()
        speak(ServerMessage.Finished(null))

        assertEquals(DictationState.Cleaning, controller.state)
        ports.cleanupDone!!(Result.success("سلام."))
        assertEquals(listOf("سلام."), ports.committed)
    }

    @Test
    fun `three failures exhaust retries and switch to async mode`() {
        controller.press()
        assertTrue(ports.micOn)

        // Failure 1
        ports.listener!!.onFailure(RuntimeException("net"))
        assertEquals(2, ports.openCount)
        assertTrue(controller.state is DictationState.Recording)
        assertTrue(ports.micOn)

        // Failure 2
        ports.listener!!.onFailure(RuntimeException("net"))
        assertEquals(3, ports.openCount)
        assertTrue(controller.state is DictationState.Recording)
        assertTrue(ports.micOn)

        // Failure 3 — exhausted
        ports.listener!!.onFailure(RuntimeException("net"))
        assertEquals(3, ports.openCount) // No more retries, no new session
        assertTrue(controller.state is DictationState.AsyncRecording)
        assertEquals("ارتباط قطع شد؛ ضبط ادامه دارد", (controller.state as DictationState.AsyncRecording).message)
        assertTrue(ports.micOn) // Mic still recording!
    }

    @Test
    fun `async mode release sends buffered audio for transcription`() {
        controller.press()
        // Send some audio frames
        ports.frameSink!!(byteArrayOf(1, 2, 3, 4), 4)
        ports.frameSink!!(byteArrayOf(5, 6), 2)

        // Exhaust retries
        ports.listener!!.onFailure(RuntimeException("net"))
        ports.listener!!.onFailure(RuntimeException("net"))
        ports.listener!!.onFailure(RuntimeException("net"))
        assertTrue(controller.state is DictationState.AsyncRecording)

        // More audio in async mode
        ports.frameSink!!(byteArrayOf(7, 8, 9), 3)

        // Release
        controller.release()
        assertTrue(!ports.micOn)

        // Should be finishing
        assertTrue(controller.state is DictationState.Finishing)

        // Check async audio was collected (4 + 2 + 3 = 9 bytes)
        val audio = ports.asyncAudio!!
        assertEquals(9, audio.size)
        assertEquals(1.toByte(), audio[0])
        assertEquals(7.toByte(), audio[6])

        // Simulate successful async transcript
        ports.asyncDone!!(Result.success("سلام دنیا"))

        assertEquals(DictationState.Cleaning, controller.state)
        ports.cleanupDone!!(Result.success("سلام دنیا."))
        assertEquals(listOf("سلام دنیا."), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `async transcription failure shows error`() {
        controller.press()
        ports.frameSink!!(byteArrayOf(1, 2), 2)

        // Exhaust retries
        repeat(3) { ports.listener!!.onFailure(RuntimeException("net")) }

        controller.release()
        ports.asyncDone!!(Result.failure(RuntimeException("server down")))

        assertTrue(controller.state is DictationState.Failed)
        val message = (controller.state as DictationState.Failed).message
        assertTrue(message.startsWith("ارسال صدا نشد."))
        assertTrue(!message.contains("server down")) // never the technical text
    }

    @Test
    fun `async mode with no audio fails gracefully`() {
        controller.press()
        // Don't send any audio frames

        // Exhaust retries
        repeat(3) { ports.listener!!.onFailure(RuntimeException("net")) }

        // The frameSink captures copies, but if no frames were sent, buffer is empty
        // Actually frameSink is null if mic started but no frames pushed — but
        // asyncAudioBuffer starts empty. Let's clear anything the mic start may have pushed.

        controller.release()
        // Should fail with meaningful message
        assertEquals(DictationState.Failed("صدایی ضبط نشد", action = DictationState.FailAction.RETRY, code = "nothing_recorded"), controller.state)
    }

    @Test
    fun `async mode cleanup disabled commits raw text`() {
        cleanupOn = false
        controller.press()
        ports.frameSink!!(byteArrayOf(1, 2, 3), 3)

        repeat(3) { ports.listener!!.onFailure(RuntimeException("net")) }

        controller.release()
        ports.asyncDone!!(Result.success("متن تست"))

        assertEquals(null, ports.cleanupArgs)
        assertEquals(listOf("متن تست"), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `a result decoded on the phone carries its model language`() {
        cleanupOn = false // the keyboard skips the server cleanup for a dictation on the phone
        ports.onDeviceLanguage = "en"
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("Ref AB١٢"))
        controller.release()
        speak(ServerMessage.Finished(null))

        assertEquals(listOf("Ref AB١٢"), ports.committed)
        assertEquals(listOf(TextOrigin(onDevice = true, model = OfflineModelInfo("test-en", "en"))), ports.origins)
    }

    @Test
    fun `live text of a phone link that names no model is not the phone model's`() {
        // Review 2 A4-3: the model was reloaded during the dictation, so the link's decodes ran on more than one model
        // and the link names none ([RealtimeSession.model] is null). Nothing may then treat the text as Persian.
        cleanupOn = false
        ports.onDeviceLanguage = "fa"
        ports.onDeviceModelKnown = false
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("Ref AB١٢, علي?"))
        controller.release()
        speak(ServerMessage.Finished(null))

        assertEquals(listOf("Ref AB١٢, علي?"), ports.committed)
        assertEquals(listOf(TextOrigin.SERVER), ports.origins)
    }

    @Test
    fun `the phone model failed and the server sent the whole audio - the result is the server's`() {
        // Review A4-3: the offline link fails, the batch fallback goes to the server; its text must not be treated
        // as text of the phone model (it would be rewritten by the offline rules).
        cleanupOn = false
        ports.onDeviceLanguage = "fa"
        ports.onPhoneChosen = false // on the phone only because it was offline: such an attempt may go to the server (C2c)
        controller.press()
        ports.frameSink!!(byteArrayOf(1, 2, 3), 3)
        repeat(3) { ports.listener!!.onFailure(RuntimeException("model")) }
        controller.release()
        ports.asyncDone!!(Result.success("می روم"))

        assertEquals(listOf("می روم"), ports.committed)
        assertEquals(listOf(TextOrigin.SERVER), ports.origins)
    }

    @Test
    fun `after a phone link fails, live text of the server retry is the server's`() {
        cleanupOn = false
        ports.onDeviceLanguage = "fa"
        ports.onPhoneChosen = false // on the phone only because it was offline: such an attempt may go to the server (C2c)
        controller.press()
        ports.onDeviceLanguage = null // the retry goes to the server
        ports.listener!!.onFailure(RuntimeException("model"))
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("می روم"))
        controller.release()
        speak(ServerMessage.Finished(null))

        assertEquals(listOf("می روم"), ports.committed)
        assertEquals(listOf(TextOrigin.SERVER), ports.origins)
    }

    @Test
    fun `text cleaned by the server is the server's even after a phone dictation`() {
        ports.onDeviceLanguage = "fa"
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("می روم"))
        controller.release()
        speak(ServerMessage.Finished(null))
        ports.cleanupDone!!(Result.success("می‌روم."))

        assertEquals(listOf(TextOrigin.SERVER), ports.origins)
    }

    @Test
    fun `auth error during retry is not retried`() {
        controller.press()
        ports.listener!!.onFailure(ApiException(401, "unauthorized"))

        // Should fail immediately, no retries
        assertEquals(1, ports.openCount)
        // Signed out (401): the panel offers «ورود», not «دوباره» (alpha62).
        assertEquals(DictationState.Failed(UserErrors.SIGNED_OUT, signIn = true, code = "http_401"), controller.state)
        assertTrue(!ports.micOn)
    }

    @Test
    fun `cancel during async recording cleans up`() {
        controller.press()
        repeat(3) { ports.listener!!.onFailure(RuntimeException("net")) }
        assertTrue(controller.state is DictationState.AsyncRecording)

        controller.cancel()
        assertEquals(DictationState.Idle, controller.state)
        assertTrue(!ports.micOn)
    }

    @Test
    fun `retry count resets on new press`() {
        controller.press()
        repeat(3) { ports.listener!!.onFailure(RuntimeException("net")) }
        assertTrue(controller.state is DictationState.AsyncRecording)
        controller.cancel()

        // Start a new dictation — retries should be fresh
        controller.press()
        ports.listener!!.onFailure(RuntimeException("net"))
        // Should retry (openCount = 3 initial + 1 cancel-restart + 1 retry)
        assertTrue(controller.state is DictationState.Recording)
        assertTrue(ports.micOn)
    }

    // ——— Stale callbacks, preconnect frames, release races ———

    @Test
    fun `late failure from a replaced session does not burn another retry`() {
        controller.press()
        val old = ports.listener!!
        old.onFailure(RuntimeException("net"))
        assertEquals(2, ports.openCount)

        old.onFailure(RuntimeException("late socket failure"))
        assertEquals(2, ports.openCount)
        assertTrue(controller.state is DictationState.Recording)
    }

    @Test
    fun `late open from a replaced session is ignored`() {
        controller.press()
        val old = ports.listener!!
        old.onFailure(RuntimeException("net"))
        old.onOpen()
        controller.release()

        // The replaced link's open does not count: the new link is still closed, so nothing is ended on it,
        // and letting go stops the microphone at once (no silent recording after release).
        assertTrue(!ports.session.ended)
        assertTrue(!ports.micOn)
        assertTrue(controller.state is DictationState.Finishing)
    }

    @Test
    fun `late message from a replaced session is ignored`() {
        controller.press()
        val old = ports.listener!!
        old.onFailure(RuntimeException("net"))
        old.onMessage(ServerMessage.Final("قدیمی"))

        assertEquals(DictationState.Recording(""), controller.state)
    }

    @Test
    fun `callbacks after cancel are ignored`() {
        controller.press()
        val l = ports.listener!!
        controller.cancel()
        l.onFailure(RuntimeException("socket closed by cancel"))
        l.onMessage(ServerMessage.Final("x"))

        assertEquals(DictationState.Idle, controller.state)
        assertTrue(ports.committed.isEmpty())
    }

    @Test
    fun `frames recorded before a retry are replayed to the new session in order`() {
        controller.press()
        ports.frameSink!!(byteArrayOf(1, 2), 2)
        ports.frameSink!!(byteArrayOf(3), 1)
        ports.listener!!.onFailure(RuntimeException("net"))
        ports.frameSink!!(byteArrayOf(4), 1)

        assertEquals(listOf<Byte>(1, 2, 3, 4), ports.session.audio.toByteArray().toList())
    }

    @Test
    fun `mid-stream failure replays all audio and restarts the transcript`() {
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(byteArrayOf(1, 2), 2)
        speak(ServerMessage.Final("سلام"))
        ports.listener!!.onFailure(RuntimeException("net"))

        assertEquals(listOf<Byte>(1, 2), ports.session.audio.toByteArray().toList())
        // Owner, 22 Dec 2026: the words shown stay while the new link hears the recording again; only its text starts over.
        assertEquals(DictationState.Recording("سلام"), controller.state)
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام دنیا"))
        controller.release()
        speak(ServerMessage.Finished(null))
        assertEquals("سلام دنیا", ports.cleanupArgs!!.first)
    }

    @Test
    fun `release before connect then exhausted retries uploads audio instead of recording forever`() {
        controller.press()
        ports.frameSink!!(byteArrayOf(1, 2, 3), 3)
        controller.release()
        repeat(3) { ports.listener!!.onFailure(RuntimeException("net")) }

        assertTrue(!ports.micOn)
        assertTrue(controller.state is DictationState.Finishing)
        assertEquals(3, ports.asyncAudio!!.size)
    }

    @Test
    fun `connection loss while finishing uploads the buffered audio`() {
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(byteArrayOf(1, 2, 3, 4), 4)
        controller.release()
        ports.listener!!.onFailure(RuntimeException("net"))

        assertTrue(controller.state is DictationState.Finishing)
        assertEquals(4, ports.asyncAudio!!.size)
        ports.asyncDone!!(Result.success("سلام"))
        ports.cleanupDone!!(Result.success("سلام."))
        assertEquals(listOf("سلام."), ports.committed)
    }

    @Test
    fun `socket failure after Finished does not discard the cleaning text`() {
        controller.press()
        val l = ports.listener!!
        l.onOpen()
        speak(ServerMessage.Final("سلام"))
        controller.release()
        speak(ServerMessage.Finished(null))
        l.onFailure(RuntimeException("reset after finish"))

        assertEquals(DictationState.Cleaning, controller.state)
        ports.cleanupDone!!(Result.success("سلام."))
        assertEquals(listOf("سلام."), ports.committed)
    }

    @Test
    fun `mic dying mid-dictation finishes with what was said`() {
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        ports.errorSink!!(IllegalStateException("mic taken by a call"))

        assertTrue(!ports.micOn)
        assertTrue(ports.session.ended)
        assertTrue(controller.state is DictationState.Finishing)
    }

    @Test
    fun `mic dying in async mode uploads what was buffered`() {
        controller.press()
        ports.frameSink!!(byteArrayOf(1, 2), 2)
        repeat(3) { ports.listener!!.onFailure(RuntimeException("net")) }
        ports.errorSink!!(IllegalStateException("mic taken"))

        assertEquals(2, ports.asyncAudio!!.size)
    }

    @Test
    fun `mic error before anything was recorded fails clearly`() {
        controller.press()
        ports.listener!!.onOpen()
        ports.errorSink!!(IllegalStateException("mic taken"))
        assertTrue(controller.state is DictationState.Failed || controller.state is DictationState.Finishing)
    }

    @Test
    fun `mic error from a previous recording is ignored`() {
        controller.press()
        val oldError = ports.errorSink!!
        controller.cancel()
        controller.press()
        oldError(IllegalStateException("late"))
        assertTrue(controller.state is DictationState.Recording)
        assertTrue(ports.micOn)
    }

    @Test
    fun `huge buffer goes straight to async instead of flooding a new socket`() {
        controller.press()
        val big = ByteArray(DictationController.REPLAY_LIMIT_BYTES.toInt() + 1)
        ports.frameSink!!(big, big.size)
        ports.listener!!.onFailure(RuntimeException("net"))

        assertEquals(1, ports.openCount)
        assertTrue(controller.state is DictationState.AsyncRecording)
    }

    @Test
    fun `finish timeout does not interrupt the async fallback`() {
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(byteArrayOf(1, 2), 2)
        controller.release()
        ports.listener!!.onFailure(RuntimeException("net"))
        ports.runDelayed()

        assertTrue(controller.state is DictationState.Finishing)
        assertTrue(ports.committed.isEmpty())
    }

    // ---- A slow link after release (2026-11-01: mobile data with a VPN; the server had the text, the app said
    // «صدایی شنیده نشد» after 1.5 s and dropped the audio) -----------------------------------------------------

    internal fun talk(seconds: Int) {
        val second = ByteArray(32_000) // one second of 16 kHz mono 16-bit
        repeat(seconds) { ports.frameSink!!(second, second.size) }
    }

    @Test
    fun `no text yet when the wait ends, so the recorded audio is sent whole, then cleaned and inserted`() {
        controller.press()
        ports.listener!!.onOpen()
        talk(5)
        controller.release()
        ports.runDelayed() // the server is slow: nothing came back in time

        assertEquals(160_000, ports.asyncAudio?.size)
        assertTrue(controller.state is DictationState.Finishing)
        assertTrue(ports.committed.isEmpty())

        ports.asyncDone!!(Result.success("سلام دنیا"))
        assertEquals("سلام دنیا" to null, ports.cleanupArgs)
        ports.cleanupDone!!(Result.success("سلام دنیا."))
        assertEquals(listOf("سلام دنیا."), ports.committed)
        assertEquals(DictationState.Idle, controller.state)
    }

    @Test
    fun `the live text arriving after the switch to sending the audio is not inserted twice`() {
        controller.press()
        ports.listener!!.onOpen()
        talk(3)
        controller.release()
        ports.runDelayed()
        speak(ServerMessage.Final("سلام"), ServerMessage.Finished("tr1")) // the old socket answers late

        assertTrue(ports.committed.isEmpty())
        assertEquals(null, ports.cleanupArgs)
        ports.asyncDone!!(Result.success("سلام"))
        ports.cleanupDone!!(Result.success("سلام."))
        assertEquals(listOf("سلام."), ports.committed)
    }

    @Test
    fun `some text when the wait ends is not inserted half-done - the whole recording goes instead`() {
        // Owner, 16 Nov 2026: «صدا را درست تبدیل نمی‌کنه». The server never said it had all the audio, so the
        // words so far may stop mid-sentence; the one-file send gives the whole of it.
        controller.press()
        ports.listener!!.onOpen()
        talk(2)
        speak(ServerMessage.Final("سلام"))
        controller.release()
        ports.runDelayed() // the usual wait ends: words are there, so wait on up to the cap
        assertEquals(null, ports.asyncAudio)
        ports.runDelayed() // the cap ends with no end from the server

        assertEquals(2 * 32_000, ports.asyncAudio!!.size)
        ports.asyncDone!!(Result.success("سلام دنیا"))
        assertEquals("سلام دنیا" to null, ports.cleanupArgs)
    }

    @Test
    fun `an end just after the usual wait uses the live text and does not send the audio a second time`() {
        // Owner, 24 Nov 2026: «چرا دوبار داری صدا را می فرستی بک اند». 0.3.31, 26 s dictation, recognition 8 s
        // behind: the server's end came about 0.1 s after the app's wait, so the same audio went again as a file.
        controller.press()
        ports.listener!!.onOpen()
        talk(26)
        speak(ServerMessage.Final("بخش اول "))
        controller.release()
        ports.runDelayed() // the usual wait ends without the server's end

        assertEquals(null, ports.asyncAudio)
        speak(ServerMessage.Final("بخش آخر"), ServerMessage.Finished("tr1"))
        assertEquals("بخش اول بخش آخر" to "tr1", ports.cleanupArgs)
        ports.runDelayed() // the longer wait ends after the dictation: nothing is sent
        assertEquals(null, ports.asyncAudio)
    }

    @Test
    fun `when the whole recording cannot be sent either, the words already seen are still inserted`() {
        cleanupOn = false
        controller.press()
        ports.listener!!.onOpen()
        talk(2)
        speak(ServerMessage.Final("سلام "), ServerMessage.Partial("دنیا"))
        controller.release()
        ports.runDelayed() // no end from the server
        ports.runDelayed() // nor within the longer wait
        ports.asyncDone!!(Result.failure(java.io.IOException("Connection reset")))

        assertEquals(listOf("سلام دنیا"), ports.committed)
        assertTrue(controller.state is DictationState.Failed)
    }

    @Test
    fun `an error from the server keeps the words that were still not final`() {
        cleanupOn = false
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام "), ServerMessage.Partial("دنیا"))
        speak(ServerMessage.Error("Request timeout"))

        assertEquals(listOf("سلام دنیا"), ports.committed)
    }

    @Test
    fun `a press too short to hold speech still says no sound was heard`() {
        controller.press()
        ports.listener!!.onOpen()
        ports.frameSink!!(ByteArray(3_200), 3_200) // a tenth of a second
        controller.release()
        ports.runDelayed()

        assertEquals(null, ports.asyncAudio)
        assertEquals(DictationState.Failed("صدایی شنیده نشد", action = DictationState.FailAction.RETRY, code = "no_speech"), controller.state)
    }

    // ---- The audio kept on the phone when nothing worked is handed on for a later try ------------------------

    @Test
    fun `when the whole-audio send fails too, the audio is kept and a later try is asked for`() {
        var kept = 0
        // The audio is on the phone (a spool): only then is a later try asked for (review of alpha64).
        val dir = java.nio.file.Files.createTempDirectory("spool").toFile().apply { deleteOnExit() }
        controller = DictationController(ports, { cleanupOn }, { states.add(it) }, spoolStore = DictationSpoolStore(dir), onAudioKept = { kept++ })
        controller.press()
        ports.listener!!.onOpen()
        talk(4)
        controller.release()
        ports.runDelayed()
        ports.asyncDone!!(Result.failure(java.io.IOException("Connection reset")))

        assertTrue(controller.state is DictationState.Failed)
        assertEquals(1, kept)
    }

    // Review of alpha63, finding 1: "kept" only when the audio file really is on the phone. A spool that could not be
    // written (open failed: here its folder is a plain file) keeps nothing, so «دوباره» is offered.
    @Test
    fun `a spool that could not be written offers «دوباره», not kept`() {
        val notADir = java.io.File.createTempFile("spool", ".bin")
        var kept = 0
        controller = DictationController(ports, { cleanupOn }, { states.add(it) }, spoolStore = DictationSpoolStore(notADir), onAudioKept = { kept++ })
        controller.press()
        ports.listener!!.onOpen()
        talk(4)
        controller.release()
        ports.runDelayed()
        ports.asyncDone!!(Result.failure(java.io.IOException("Connection reset")))
        val failed = controller.state as DictationState.Failed
        assertEquals(DictationState.FailAction.RETRY, failed.action)
        assertTrue(failed.message != DictationController.AUDIO_KEPT_TEXT)
        // Review of alpha64, finding 4: no later try is asked for audio that is not on the phone.
        assertEquals(0, kept)
        notADir.delete()
    }

    // Review of alpha62, finding 1: audio kept on the phone becomes text later by itself (DictationRecoveryWorker); no
    // «دوباره», which would record anew.
    @Test
    fun `audio kept on the phone for a later try offers no retry`() {
        val dir = java.nio.file.Files.createTempDirectory("spool").toFile()
        var kept = 0
        controller = DictationController(ports, { cleanupOn }, { states.add(it) }, spoolStore = DictationSpoolStore(dir), onAudioKept = { kept++ })
        controller.press()
        ports.listener!!.onOpen()
        talk(4)
        controller.release()
        ports.runDelayed()
        ports.asyncDone!!(Result.failure(java.io.IOException("Connection reset")))
        assertEquals(1, kept)
        val failed = controller.state as DictationState.Failed
        assertEquals(DictationState.FailAction.NONE, failed.action)
        assertEquals(DictationController.AUDIO_KEPT_TEXT, failed.message)
        dir.deleteRecursively()
    }

    @Test
    fun `nothing is handed on when the text was inserted or nothing was said`() {
        var kept = 0
        controller = DictationController(ports, { cleanupOn }, { states.add(it) }, onAudioKept = { kept++ })
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("سلام"))
        controller.release()
        speak(ServerMessage.Finished("tr1"))
        ports.cleanupDone!!(Result.success("سلام."))
        controller.press()
        ports.listener!!.onOpen()
        controller.release()
        speak(ServerMessage.Finished("tr2"))

        assertEquals(0, kept)
    }

    /** [seconds] of 16 kHz mono 16-bit audio through the microphone. */
    private fun record(seconds: Int) {
        val second = ByteArray(32_000)
        repeat(seconds) { ports.frameSink!!(second, second.size) }
    }

    @Test
    fun `long dictation waits for the lagging end and cleans the whole text`() {
        // 90 s of speech while recognition runs 11.5 s behind (seen on 2026-11-14): the words after the stop
        // must reach cleanup, not only what was heard at the moment of the stop.
        controller.press()
        ports.listener!!.onOpen()
        record(90)
        speak(ServerMessage.Final("بخش اول "))
        controller.release()

        assertTrue("wait ${ports.delays.last()} ms must cover a 11.5 s lag", ports.delays.last() >= 12_000)
        speak(ServerMessage.Final("بخش آخر"), ServerMessage.Finished("tr9"))

        assertEquals("بخش اول بخش آخر" to "tr9", ports.cleanupArgs)
        ports.runDelayed() // the old wait ends after the dictation: nothing happens twice
        assertEquals(DictationState.Cleaning, controller.state)
    }

    @Test
    fun `short dictation keeps a short wait`() {
        controller.press()
        ports.listener!!.onOpen()
        record(3)
        speak(ServerMessage.Final("سلام"))
        controller.release()

        assertTrue(ports.delays.last() <= 3_500)
    }

    @Test
    fun `wait is capped`() {
        assertEquals(1_500L, DictationController.finishWaitMs(1_500, 0))
        assertEquals(46_500L.coerceAtMost(30_000), DictationController.finishWaitMs(1_500, 90L * 32_000))
        assertEquals(30_000L, DictationController.finishWaitMs(1_500, 3_600L * 32_000))
        // On-phone recognition has its own longer grace; the cap never shortens it.
        assertEquals(20_000L, DictationController.finishWaitMs(20_000, 0))
    }

    @Test
    fun `server closing after the stop uses the text without waiting`() {
        controller.press()
        ports.listener!!.onOpen()
        record(60)
        speak(ServerMessage.Final("سلام دنیا"))
        controller.release()
        ports.listener!!.onClosed()

        assertEquals("سلام دنیا" to null, ports.cleanupArgs)
        assertEquals(DictationState.Cleaning, controller.state)
    }

    @Test
    fun `server closing with no text sends the whole audio`() {
        controller.press()
        ports.listener!!.onOpen()
        record(5)
        controller.release()
        ports.listener!!.onClosed()

        assertEquals(5 * 32_000, ports.asyncAudio!!.size)
    }

    // Owner, 14 Dec 2026: the text shows the moment the finger lifts (it waited about 2 s for "finished" and the
    // cleanup); the better text takes its place later, only where the field is as it was left.

    private val longRaw = "امروز صبح زود رفتم بازار و کمی میوه و نان تازه خریدم برای خانه"

    /** The keyboard writes early ([FakePorts.earlyOn]); the person says [live] and lets go at 1,000 ms. */
    private fun sayAndRelease(vararg live: ServerMessage) {
        ports.earlyOn = true
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Progress(0), *live)
        ports.clockMs = 1_000
        controller.release()
    }

    @Test
    fun `the live text is written at release and the keyboard is free while the better text is awaited`() {
        sayAndRelease(ServerMessage.Final("سلام دنیا"))

        assertEquals("written the moment the finger lifts", "سلام دنیا", ports.field)
        assertEquals(DictationState.Idle, controller.state)
        // Owner, 17 Dec 2026: the wait shows while the keyboard holds the words.
        assertTrue("the wait shows: ${states.last()}", states.last() is DictationState.Finishing && controller.shown is DictationState.Finishing)
        assertTrue("nothing goes through the late path yet", ports.committed.isEmpty())
        assertTrue("the end of the link is still awaited", ports.session.ended && !ports.session.cancelled)

        ports.clockMs = 2_500
        speak(ServerMessage.Finished("t1"))
        assertEquals("the cleanup still runs", "سلام دنیا" to "t1", ports.cleanupArgs)
        ports.clockMs = 3_000
        ports.cleanupDone!!(Result.success("سلام، دنیا."))

        assertEquals("the better text took its place", "سلام، دنیا.", ports.field)
        assertTrue(ports.committed.isEmpty())
        val first = ports.timings.first { "release_to_text_ms" in it }
        assertEquals(0L, first["release_to_first_text_ms"])
        assertEquals(2_000L, first["release_to_text_ms"])
        assertEquals("replaced", ports.timings.last()["live_text_final"])
    }

    @Test
    fun `a final text that differs from the live text replaces it, also with no cleanup`() {
        cleanupOn = false
        sayAndRelease(ServerMessage.Final("سلام "), ServerMessage.Partial("دنی"))
        assertEquals("سلام دنی", ports.field)

        speak(ServerMessage.Final("دنیا"), ServerMessage.Finished("t1"))

        assertEquals("سلام دنیا", ports.field)
        assertEquals(DictationState.Idle, controller.state)
    }

    // Owner, 17 Dec 2026: the words that come after the stop show in the field too, and the tidied text takes the
    // place of all of them.

    @Test
    fun `words that come after the stop go into the field, and the tidied text takes the place of all of them`() {
        sayAndRelease(ServerMessage.Final("سلام "), ServerMessage.Partial("دنی"))
        assertEquals("سلام دنی", ports.field)

        speak(ServerMessage.Partial("دنیا"))
        assertEquals("the word that grew shows", "سلام دنیا", ports.field)
        speak(ServerMessage.Final("دنیا "), ServerMessage.Partial("چطوری"))
        assertEquals("and the next word", "سلام دنیا چطوری", ports.field)
        assertTrue("the wait still shows: ${states.last()}", states.last() is DictationState.Finishing)
        assertTrue("never through the late path", ports.committed.isEmpty())

        speak(ServerMessage.Final("چطوری"), ServerMessage.Finished("t1"))
        assertEquals("the tidy gets every word", "سلام دنیا چطوری" to "t1", ports.cleanupArgs)
        assertEquals("the whole raw text is kept", listOf("سلام دنیا چطوری"), ports.heard)
        ports.cleanupDone!!(Result.success("سلام دنیا، چطوری؟"))

        assertEquals("سلام دنیا، چطوری؟", ports.field)
        assertEquals(listOf("سلام دنیا، چطوری؟"), ports.replaced)
        assertEquals("replaced", ports.timings.last()["live_text_final"])
        assertEquals(2, ports.timings.last()["tail_writes"])
        assertEquals(false, ports.timings.last()["tail_refused"])
    }

    // Owner, 17 Dec 2026 (alpha3): the words stay the keyboard's (underlined) after the stop, and are let go once,
    // however the wait ends.

    @Test
    fun `the words are let go once when the tidied text is written, and not before`() {
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        speak(ServerMessage.Finished("t1"))
        assertEquals("held while the tidy runs", 0, ports.released)
        ports.cleanupDone!!(Result.success("سلام، دنیا."))
        assertEquals(1, ports.released)
    }

    @Test
    fun `the words are let go once when the final text is the same, when the tidy fails, and when its answer is not used`() {
        cleanupOn = false
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        speak(ServerMessage.Finished("t1"))
        assertEquals("the same text: nothing is written, the words are let go", 1, ports.released)

        cleanupOn = true
        ports.released = 0
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        speak(ServerMessage.Finished("t1"))
        ports.cleanupDone!!(Result.failure(RuntimeException("502")))
        assertEquals("the tidy failed", 1, ports.released)

        ports.released = 0
        sayAndRelease(ServerMessage.Final(longRaw))
        speak(ServerMessage.Finished("t1"))
        ports.cleanupDone!!(Result.success("رفتم بازار."))
        assertEquals("the tidy dropped words", 1, ports.released)
    }

    @Test
    fun `the words are let go once when the whole audio fails, on a cancel, and when a new dictation starts`() {
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        ports.frameSink!!(ByteArray(64_000), 64_000)
        ports.listener!!.onFailure(RuntimeException("reset"))
        assertEquals(0, ports.released)
        ports.asyncDone!!(Result.failure(RuntimeException("timeout")))
        assertEquals("the whole audio failed", 1, ports.released)

        ports.released = 0
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        controller.cancel()
        assertEquals("the keyboard went away", 1, ports.released)

        ports.released = 0
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        controller.press()
        assertEquals("a new dictation", 1, ports.released)
    }

    @Test
    fun `the end never comes and the whole audio is refused - the words are let go once`() {
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        ports.frameSink!!(ByteArray(64_000), 64_000)
        ports.runDelayed() // the wait for the end is over; words came, so it goes on to its cap
        ports.runDelayed() // the cap: the whole audio goes
        assertEquals(0, ports.released)
        ports.asyncDone!!(Result.failure(RuntimeException("refused")))
        assertEquals(1, ports.released)
        assertEquals("سلام دنیا", ports.field)
    }

    @Test
    fun `the wait for the tidy of the held words shows, and the end shows as idle`() {
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        speak(ServerMessage.Finished("t1"))
        assertEquals("the tidy shows", DictationState.Cleaning, states.last())
        assertEquals(DictationState.Cleaning, controller.shown)
        ports.cleanupDone!!(Result.failure(RuntimeException("502")))
        assertEquals("a failed tidy is no failure shown: the words are there", DictationState.Idle, states.last())
    }

    @Test
    fun `the person leaves the wait - it shows as idle at once and stays idle, and the tidied text is still handed over`() {
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        controller.leaveEarly()
        assertEquals(DictationState.Idle, states.last())
        assertEquals(DictationState.Idle, controller.shown)
        val seen = states.size

        speak(ServerMessage.Finished("t1"))
        assertEquals("the wait goes on unseen", seen, states.size)
        assertEquals(DictationState.Idle, controller.shown)
        assertTrue("it is still awaited", controller.awaitingBetterText)
        ports.cleanupDone!!(Result.success("سلام، دنیا."))
        assertEquals("the keyboard gets the tidied text to keep or write", listOf("سلام، دنیا."), ports.replaced)
        assertEquals(DictationState.Idle, states.last())
        assertTrue(!controller.awaitingBetterText)
    }

    // Owner, 17 Dec 2026 (alpha5): the server's rewrite is written, also when it changed much of the text.
    @Test
    fun `the owner's five rewrites are written as the server answered them`() {
        val examples = listOf(
            "سلام، اممم، می‌خواستم بگم، می‌خواستم بگم فردا جلسه داریم." to "سلام، می‌خواستم بگم فردا جلسه داریم.",
            "جلسه فردا ساعت سه، نه ببخشید ساعت چهار برگزار می‌شه." to "جلسه فردا ساعت چهار برگزار می‌شه.",
            "به علی بگو بیاد، نه اصلاً علی رو ول کن، به محمد بگو بیاد." to "به محمد بگو بیاد.",
            "سه تا کار داریم. یک بررسی لاگ‌ها، دو اصلاح باگ‌ها، سه انتشار نسخه جدید." to "سه تا کار داریم:\n\n۱. بررسی لاگ‌ها\n۲. اصلاح باگ‌ها\n۳. انتشار نسخه جدید",
            "خیلی ممنونم ازت، اموجی قلب." to "خیلی ممنونم ازت ❤️",
        )
        for ((spoken, answer) in examples) {
            // Written at release, held, and replaced by the answer.
            ports.field = ""
            sayAndRelease(ServerMessage.Final(spoken))
            speak(ServerMessage.Finished("t1"))
            ports.cleanupDone!!(Result.success(answer))
            assertEquals(answer, ports.field)
            assertEquals("no failure shown", DictationState.Idle, states.last())

            // Not written at release (a server that does not say how much it heard): committed once.
            ports.earlyOn = false
            ports.committed.clear()
            controller.press()
            ports.listener!!.onOpen()
            speak(ServerMessage.Final(spoken))
            controller.release()
            speak(ServerMessage.Finished("t1"))
            ports.cleanupDone!!(Result.success(answer))
            assertEquals(listOf(answer), ports.committed)
        }
    }

    @Test
    fun `the same words again after the stop are not written again`() {
        sayAndRelease(ServerMessage.Final("سلام "), ServerMessage.Partial("دنیا"))
        speak(ServerMessage.Final("دنیا"))
        assertTrue("nothing new to write: ${ports.grown}", ports.grown.isEmpty())
    }

    @Test
    fun `the person typed after the stop - later words are not written, and the tidied text is tried once and dropped`() {
        sayAndRelease(ServerMessage.Final("سلام "), ServerMessage.Partial("دنی"))
        speak(ServerMessage.Partial("دنیا"))
        ports.type(" و")

        speak(ServerMessage.Final("دنیا "), ServerMessage.Partial("چطو"))
        speak(ServerMessage.Final("چطوری"), ServerMessage.Finished("t1"))
        assertEquals("what the person has stays", "سلام دنیا و", ports.field)
        assertEquals("one late write, before the person typed", listOf("سلام دنیا"), ports.grown)
        assertEquals("the tidy still gets every word", "سلام دنیا چطوری", ports.cleanupArgs!!.first)
        ports.cleanupDone!!(Result.success("سلام دنیا، چطوری؟"))

        assertEquals("سلام دنیا و", ports.field)
        assertTrue(ports.replaced.isEmpty())
        assertEquals("the whole raw text is kept", listOf("سلام دنیا چطوری"), ports.heard)
        assertEquals("never a failure shown", DictationState.Idle, states.last())
        assertEquals("dropped", ports.timings.last()["live_text_final"])
        assertEquals(true, ports.timings.last()["tail_refused"])
    }

    @Test
    fun `no cleanup - the words that came after the stop are the final text, written once`() {
        cleanupOn = false
        sayAndRelease(ServerMessage.Final("سلام "), ServerMessage.Partial("دنی"))
        speak(ServerMessage.Final("دنیا"), ServerMessage.Finished("t1"))

        assertEquals("سلام دنیا", ports.field)
        assertEquals(listOf("سلام دنیا"), ports.grown)
        assertTrue("not replaced a second time", ports.replaced.isEmpty())
        assertEquals("same", ports.timings.last()["live_text_final"])
    }

    @Test
    fun `the person typed after release - the better text is dropped silently, with one record`() {
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        ports.type(" و")

        speak(ServerMessage.Finished("t1"))
        ports.cleanupDone!!(Result.success("سلام، دنیا."))

        assertEquals("what the person has stays", "سلام دنیا و", ports.field)
        assertTrue(ports.committed.isEmpty())
        assertEquals("never a failure shown", DictationState.Idle, states.last())
        assertEquals(listOf("dropped"), ports.timings.mapNotNull { it["live_text_final"] })
    }

    @Test
    fun `a cleanup that drops words is not used - the written text stays and no failure shows`() {
        sayAndRelease(ServerMessage.Final(longRaw))

        speak(ServerMessage.Finished("t1"))
        ports.cleanupDone!!(Result.success("رفتم بازار."))

        assertEquals(longRaw, ports.field)
        assertTrue(ports.replaced.isEmpty())
        assertEquals(DictationState.Idle, states.last())
    }

    @Test
    fun `live text that may be a voice command is not written early - the command runs as before`() {
        withCommands()
        sayAndRelease(ServerMessage.Final("خط بعد."))

        assertEquals("nothing written early", "", ports.field)
        assertTrue("the wait is shown as before", controller.state is DictationState.Finishing)
        speak(ServerMessage.Finished("tr1"))

        assertEquals(listOf(VoiceCommand.NEW_LINE), ports.commands)
        assertEquals("", ports.field)
        assertTrue(ports.committed.isEmpty())
    }

    @Test
    fun `a recording on the phone's engine is not written early`() {
        ports.onDevice = true
        sayAndRelease(ServerMessage.Final("سلام دنیا"))

        assertEquals("", ports.field)
        assertTrue(controller.state is DictationState.Finishing)
    }

    @Test
    fun `the link fails after the early write - the whole audio still goes, and its text replaces the live text`() {
        sayAndRelease(ServerMessage.Final("سلام دنی"))
        ports.frameSink!!(ByteArray(64_000), 64_000)
        ports.listener!!.onFailure(RuntimeException("reset"))

        ports.asyncDone!!(Result.success("سلام دنیا"))
        ports.cleanupDone!!(Result.success("سلام دنیا."))

        assertEquals("سلام دنیا.", ports.field)
        assertTrue(ports.committed.isEmpty())
    }

    @Test
    fun `the whole audio fails after the early write - the live text is not written twice`() {
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        ports.frameSink!!(ByteArray(64_000), 64_000)
        ports.listener!!.onFailure(RuntimeException("reset"))

        ports.asyncDone!!(Result.failure(RuntimeException("timeout")))

        assertEquals("سلام دنیا", ports.field)
        assertTrue(ports.committed.isEmpty())
        assertEquals(DictationState.Idle, states.last())
    }

    @Test
    fun `a new dictation while the better text is awaited - the old one is left, nothing lands later`() {
        sayAndRelease(ServerMessage.Final("سلام دنیا"))
        val oldListener = ports.listener!!

        controller.press()
        oldListener.onMessage(ServerMessage.Finished("t1"))

        assertEquals("no cleanup for the dictation left", null, ports.cleanupArgs)
        assertTrue(controller.state is DictationState.Recording)
        assertEquals("abandoned", ports.timings.last()["live_text_final"])
    }
}

internal class FakeSession {
    /** Bytes the live link has not written to the network yet (a slow upload). */
    var unsent = 0L
    var ended = false
    var cancelled = false
    var frames = 0
    val audio = java.io.ByteArrayOutputStream()
}


/** Owner, 15 Dec 2026: a 37 s dictation reached the server as 13 s (a stalled uplink) and only its half was written. */
class DictationStallTest {
    private val ports = FakePorts()
    private val controller = DictationController(ports, { false }, { })
    private val second = ByteArray(32_000)

    @Test
    fun `a link that stops hearing is told before the next one opens, a healthy one is not`() {
        start()
        talk(6, heard = true)
        assertEquals(emptyList<String>(), ports.poorLinks)
        val opened = ports.openCount
        talk(5, heard = false)
        assertEquals("stalled", ports.poorLinks.first())
        assertEquals(opened + 1, ports.openCount)
    }

    @Test
    fun `four ways that all stall are each tried once, then the phone's engine takes all the audio`() {
        ports.ways = 4
        ports.phoneAvailable = true
        start()
        repeat(4) { i ->
            assertEquals(i + 1, ports.openCount)
            assertEquals(0, ports.phoneOpened)
            talk(if (i == 0) 4 else 7, heard = false)
        }
        assertEquals(1, ports.phoneOpened)
        assertEquals(4, ports.openCount)
        assertEquals("all the audio, from the start", 25 * 32_000, ports.phoneSession.audio.size())
    }

    /** 31 Dec 2026: two stalls and a 13.5 s wait were recorded as "ok", with no stall count (no cleanup ran). */
    @Test
    fun `a dictation whose link stalled is recorded as degraded, with the count`() {
        start()
        talk(9, heard = true)
        talk(4, heard = false)
        ports.listener!!.onOpen()
        talk(1, heard = true)
        controller.release()
        speak(ServerMessage.Final("سلام "), ServerMessage.Finished("t"))
        ports.runDelayed()
        val record = ports.links.single()
        assertEquals("degraded", record["status"])
        assertEquals(1, record["link_stalls"])
    }

    private fun speak(vararg messages: ServerMessage) = messages.forEach { ports.listener!!.onMessage(it) }

    /** [seconds] more of speech at one second each; the server hears it only while [heard]. */
    private fun talk(seconds: Int, heard: Boolean) {
        repeat(seconds) {
            ports.frameSink!!(second, second.size)
            ports.clockMs += 1_000
            if (heard) speak(ServerMessage.Progress(ports.clockMs))
            ports.runDelayed()
        }
    }

    private fun start() {
        ports.earlyOn = true
        controller.press()
        ports.listener!!.onOpen()
        speak(ServerMessage.Progress(0))
    }

    /** 31 Dec 2026: on a slow uplink a replay link was dropped about 3 s after it was made, before its first answer. */
    @Test
    fun `a new link has the first link's time to answer for the first time`() {
        ports.ways = 4
        start()
        talk(9, heard = true)
        talk(4, heard = false)
        assertEquals(2, ports.openCount)
        ports.listener!!.onOpen()
        talk(5, heard = false) // still sending what was recorded so far
        assertEquals("not dropped before it could answer", 2, ports.openCount)
        talk(2, heard = false)
        assertEquals("silent past that time: left", 3, ports.openCount)
    }

    @Test
    fun `a new link that answered is watched as closely as any`() {
        ports.ways = 4
        start()
        talk(9, heard = true)
        talk(4, heard = false)
        ports.listener!!.onOpen()
        talk(2, heard = true)
        talk(4, heard = false)
        assertEquals(3, ports.openCount)
    }

    @Test
    fun `the server stopped hearing - a new link gets all the audio`() {
        start()
        talk(9, heard = true)
        speak(ServerMessage.Final("نه ثانیه‌ی اول "))
        val first = ports.session
        talk(4, heard = false)

        assertTrue("the stalled link is left", first.cancelled)
        assertEquals(2, ports.openCount)
        ports.listener!!.onOpen()
        assertEquals("the new link got every second recorded", 13 * 32_000, ports.session.audio.size())
    }

    @Test
    fun `the new link does not answer either - the phone's engine takes all the audio`() {
        ports.phoneAvailable = true
        start()
        talk(9, heard = true)
        talk(4, heard = false)
        ports.listener!!.onOpen()
        talk(7, heard = false)

        assertEquals(1, ports.phoneOpened)
        assertEquals("all the audio, from the start", 20 * 32_000, ports.phoneSession.audio.size())
        assertTrue(controller.state is DictationState.Recording)
    }

    @Test
    fun `no engine on the phone - recording goes on and everything is sent as one file`() {
        start()
        talk(9, heard = true)
        talk(4, heard = false)
        talk(7, heard = false)
        assertTrue(controller.state is DictationState.AsyncRecording)

        talk(3, heard = false)
        controller.release()

        assertEquals(23 * 32_000, ports.asyncAudio!!.size)
    }

    @Test
    fun `the server heard only part at release - the half live text is not written, the whole audio goes`() {
        start()
        talk(9, heard = true)
        speak(ServerMessage.Final("نه ثانیه‌ی اول "))
        // Under the stall check: the progress stops for the last two seconds only.
        repeat(2) { ports.frameSink!!(second, second.size); ports.clockMs += 1_000 }
        ports.frameSink!!(ByteArray(64_000), 64_000)
        controller.release()

        assertEquals("nothing written early", "", ports.field)
        assertEquals("the whole recording goes as one file", 13 * 32_000, ports.asyncAudio!!.size)
        ports.asyncDone!!(Result.success("همه‌ی سیزده ثانیه"))
        assertTrue(ports.committed.any { it.contains("همه‌ی سیزده ثانیه") } || ports.cleanupArgs?.first == "همه‌ی سیزده ثانیه")
    }

    @Test
    fun `released just after a replay - the live text is not written early`() {
        start()
        talk(9, heard = true)
        talk(4, heard = false)
        ports.listener!!.onOpen()
        speak(ServerMessage.Progress(13_000), ServerMessage.Final("نه ثانیه‌ی اول "))
        controller.release()

        assertEquals("nothing written early", "", ports.field)
        assertTrue("the wait shows; a new press does not drop it", controller.state is DictationState.Finishing)
    }

    @Test
    fun `the phone's engine is still decoding at the end of the wait - the whole recording goes`() {
        ports.phoneAvailable = true
        start()
        talk(9, heard = true)
        talk(4, heard = false)
        ports.listener!!.onOpen()
        talk(7, heard = false)
        ports.phoneListener!!.onMessage(ServerMessage.Final("نه ثانیه‌ی اول "))
        controller.release()
        ports.runDelayed()
        ports.runDelayed()

        assertEquals("all of it goes as one file", 20 * 32_000, ports.asyncAudio!!.size)
    }

    @Test
    fun `a stall just before release - the whole audio goes at once`() {
        start()
        talk(9, heard = true)
        repeat(2) { ports.frameSink!!(second, second.size); ports.clockMs += 1_000 }
        controller.release()

        assertEquals(11 * 32_000, ports.asyncAudio!!.size)
    }

    @Test
    fun `an open link that never says it hears is left for the next one`() {
        controller.press()
        ports.listener!!.onOpen()
        talk(6, heard = false)
        assertEquals("the server may still be opening its own link", 1, ports.openCount)
        talk(2, heard = false)
        assertEquals(2, ports.openCount)
        assertTrue(controller.state is DictationState.Recording)
    }

    /** One second of loud speech in the 20 ms pieces of the microphone; the server says it has [heardMs] of the sound. */
    private fun loud(heardMs: Long?) {
        val frame = ByteArray(640) { i -> if (i % 4 == 1) 12 else if (i % 4 == 3) -12 else 0 }
        repeat(50) { if (ports.micOn) ports.frameSink!!(frame, 640); ports.clockMs += 20 }
        if (heardMs != null) speak(ServerMessage.Progress(heardMs))
        ports.runDelayed()
    }

    // Owner, 28 Dec 2026, 15:18: the server had 2 s of 12, let through drop by drop, and the recording was ended.
    @Test
    fun `a link that lets the sound through in drops is left while the person speaks on`() {
        ports.ways = 4
        start()
        loud(1_000); loud(1_500)
        speak(ServerMessage.Partial("سلام من امروز"))
        repeat(9) { loud(1_600L + it * 40) }
        assertTrue("still recording", controller.state is DictationState.Recording)
        assertTrue(ports.micOn)
        assertTrue("another way was tried", ports.openCount >= 2)
        assertEquals("stalled", ports.poorLinks.first())
        assertTrue(ports.timings.none { it["ended_by"] != null })
        repeat(2) { loud(null) }
        assertEquals("every second is with the link in use", 13 * 32_000, ports.session.audio.size())
    }

    // The same day, 17:52: 23 s of speech, answers up to 6 s apart, no other way and no engine on the phone.
    @Test
    fun `no way hears - the recording goes on to the person's stop and all of it is sent`() {
        start()
        loud(1_000)
        speak(ServerMessage.Partial("سلام"))
        repeat(22) { loud(if (it % 6 == 5) 1_000L + it * 100 else null) }
        assertTrue("$controller", controller.state is DictationState.Recording || controller.state is DictationState.AsyncRecording)
        assertTrue(ports.micOn)
        controller.release()
        assertEquals(23 * 32_000, ports.asyncAudio!!.size)
    }

    @Test
    fun `a new link that catches up with the replayed sound is not left`() {
        ports.ways = 4
        start()
        talk(9, heard = true)
        talk(4, heard = false)
        val opened = ports.openCount
        loud(null); loud(null) // it takes two seconds to connect
        ports.listener!!.onOpen()
        for (i in 1..8) loud(i * 2_500L) // 1.5 s nearer each second
        assertEquals(opened, ports.openCount)
        assertTrue(controller.state is DictationState.Recording)
    }

    @Test
    fun `the server ends the link in the middle of speech - the recording goes on over a new one`() {
        for (end in listOf<() -> Unit>({ ports.listener!!.onClosed() }, { speak(ServerMessage.Finished(null)) }, { speak(ServerMessage.Error("Realtime session failed")) })) {
            controller.cancel()
            start()
            talk(5, heard = true)
            speak(ServerMessage.Final("پنج ثانیه‌ی اول "))
            val opened = ports.openCount
            end()
            assertTrue(controller.state is DictationState.Recording)
            assertTrue(ports.micOn)
            assertEquals(opened + 1, ports.openCount)
            assertEquals("all the audio", 5 * 32_000, ports.session.audio.size())
            assertTrue("nothing written yet", ports.committed.isEmpty())
        }
    }

    @Test
    fun `a hiccup of a healthy link that then catches up is not left`() {
        start()
        for (i in 1..9) loud(i * 1_000L)
        repeat(2) { loud(9_000) }
        loud(8_900) // 3.1 s behind, still answering
        for (i in 1..4) loud(9_000L + i * 1_200)
        assertEquals(1, ports.openCount)
    }

    private fun piece(text: String, from: Long, to: Long) = TimedPiece(text, from, to)

    /** Ten seconds heard and written, then the link stops hearing: [talk] goes on for four seconds more. */
    private fun heardTenThenStalled() {
        ports.ways = 4
        start()
        val before = ports.openCount
        talk(10, heard = true)
        speak(ServerMessage.Final("یک دو سه", listOf(piece("یک", 200, 900), piece(" دو", 4_000, 4_900), piece(" سه", 9_000, 9_600))))
        talk(4, heard = false)
        assertEquals(before + 1, ports.openCount)
    }

    /** The new link begins at 5.9 s: 3 s heard before («دو» is not in them), then from just before «سه» on. */
    private val secondLink = ServerMessage.Final("و سه چهار", listOf(piece("و", 1_000, 1_500), piece(" سه", 3_100, 3_700), piece(" چهار", 5_000, 5_900)))

    // Owner, 28 Dec 2026: a new link given 43 s again had its text 43 s later.
    @Test
    fun `a new link goes on from the last word heard, and the text is whole`() {
        heardTenThenStalled()
        assertEquals("3 s to find its feet, then what was not heard for sure", 8_100 * 32, ports.session.audio.size())
        ports.listener!!.onOpen()
        speak(ServerMessage.Progress(8_100), ServerMessage.Partial("و", listOf(piece("و", 1_000, 1_500))))
        assertEquals("words heard before are not written again", "یک دو سه", (controller.state as DictationState.Recording).live)
        speak(ServerMessage.Partial("و سه چهار", secondLink.pieces))
        assertEquals("یک دو سه چهار", (controller.state as DictationState.Recording).live)
        speak(secondLink)
        controller.release()
        speak(ServerMessage.Finished("tr2"))
        assertTrue(ports.committed.contains("یک دو سه چهار") || ports.cleanupArgs == ("یک دو سه چهار" to null))
    }

    @Test
    fun `a control piece or an empty piece in the sound heard before writes nothing and does not open the text`() {
        val text = TranscriptAccumulator().apply { startFrom("یک دو", 3_000) }
        text.apply(ServerMessage.Final("", null))
        text.apply(ServerMessage.Final("یک دو", listOf(piece("", 0, 0), piece("یک", 500, 900), piece(" دو", 1_500, 2_000))))
        assertEquals("یک دو ", text.liveText)
        text.apply(ServerMessage.Final(" سه", listOf(piece(" سه", 3_100, 3_500))))
        text.apply(ServerMessage.Partial(" چهار", listOf(piece(" چهار", 3_600, 3_900))))
        assertEquals("یک دو سه چهار", text.liveText)
    }

    // The backup recogniser sends no times: its words from the warm-up would be written twice (review, 28 Dec 2026).
    @Test
    fun `a recogniser that tells no times gets the sound again without what was heard before`() {
        heardTenThenStalled()
        ports.listener!!.onOpen()
        speak(ServerMessage.Final("و سه چهار", null))
        assertEquals("from just before «سه» on", 5_100 * 32, ports.session.audio.size())
        ports.listener!!.onOpen()
        speak(ServerMessage.Progress(5_100), ServerMessage.Final("سه چهار", null))
        assertEquals("یک دو سه چهار", (controller.state as DictationState.Recording).live)
    }

    @Test
    fun `no times after the stop - the rest goes as packets, and nothing is doubled`() {
        heardTenThenStalled()
        ports.listener!!.onOpen()
        speak(ServerMessage.Progress(8_100))
        controller.release()
        speak(ServerMessage.Final("و سه چهار", null))
        ports.asyncDone!!(Result.success("سه چهار"))
        assertTrue(ports.committed.contains("یک دو سه چهار") || ports.cleanupArgs == ("یک دو سه چهار" to null))
    }

    @Test
    fun `a second break goes on from the second link's last word`() {
        heardTenThenStalled()
        ports.listener!!.onOpen()
        speak(ServerMessage.Progress(8_100), secondLink)
        ports.listener!!.onClosed()
        assertEquals("«چهار» at 10.8 s of 14, and 3 s before it", 6_200 * 32, ports.session.audio.size())
        ports.listener!!.onOpen()
        speak(ServerMessage.Partial("سه چهار پنج", listOf(piece("سه", 1_200, 1_800), piece(" چهار", 3_100, 4_000), piece(" پنج", 5_000, 5_500))))
        assertEquals("یک دو سه چهار پنج", (controller.state as DictationState.Recording).live)
    }

    @Test
    fun `the phone's engine goes on from the last word heard too`() {
        ports.phoneAvailable = true
        heardTenThenStalled()
        repeat(3) { talk(7, heard = false) }
        assertEquals(1, ports.phoneOpened)
        assertEquals(26_100 * 32, ports.phoneSession.audio.size())
        ports.phoneListener!!.onMessage(ServerMessage.Partial("سه چهار"))
        assertEquals("یک دو سه چهار", (controller.state as DictationState.Recording).live)
    }

    @Test
    fun `the file at the end goes on from the last word heard too`() {
        heardTenThenStalled()
        controller.release()
        ports.runDelayed(); ports.runDelayed()
        assertEquals(5_100 * 32, ports.asyncAudio!!.size)
        assertEquals(3_000L, ports.asyncWarmMs)
        ports.asyncDone!!(Result.success("سه چهار"))
        assertTrue(ports.committed.contains("یک دو سه چهار") || ports.cleanupArgs == ("یک دو سه چهار" to null))
    }

    @Test
    fun `nothing heard after the hand-over keeps the last word`() {
        heardTenThenStalled()
        ports.listener!!.onOpen()
        speak(ServerMessage.Progress(8_100))
        controller.release()
        speak(ServerMessage.Finished("tr2"))
        assertTrue(ports.committed.contains("یک دو سه") || ports.cleanupArgs == ("یک دو سه" to null))
    }

    @Test
    fun `where a link can go on is told only when the text and its times agree`() {
        fun cut(vararg finals: ServerMessage.Final) = TranscriptAccumulator().apply { finals.forEach(::apply) }.cut()?.let { Triple(it.text, it.word, it.atMs) }
        val one = ServerMessage.Final("سلام دن", listOf(piece("سلام", 100, 500), piece(" دن", 700, 900)))
        assertEquals(Triple("سلام", "دن", 600L), cut(one))
        assertEquals("a word in two final texts is one word", Triple("سلام", "دنیا.", 600L), cut(one, ServerMessage.Final("یا.", listOf(piece("یا", 900, 1_000), piece(".", 1_000, 1_000)))))
        assertEquals("the server left a word out", null, cut(ServerMessage.Final("at the ", listOf(piece("at", 0, 100), piece(" the", 100, 200), piece(" end", 200, 300)))))
        assertEquals("no times", null, cut(ServerMessage.Final("سلام دنیا")))
        assertEquals("one word", null, cut(ServerMessage.Final("سلام", listOf(piece("سلام", 100, 500)))))
    }

    @Test
    fun `the phone's text is taken when the server is late, the server's when it is not`() {
        assertEquals("server", besidePhone(20, 40, { error("not needed") }) { "server" })
        assertEquals("phone", besidePhone(20, 40, { "phone" }) { Thread.sleep(5_000); "server" })
        assertEquals("a phone with no engine waits for the server", "server", besidePhone(20, 40, { null }) { Thread.sleep(300); "server" })
        assertEquals("in its fair time the server is better", "server", besidePhone(20, 600, { "phone" }) { Thread.sleep(150); "server" })
        var taken = 0
        assertEquals("phone", besidePhone(5_000, 9_000, { "phone" }, { taken++ }) { throw java.io.IOException("down") })
        assertEquals("the server failed while the phone worked", "phone", besidePhone(20, 40, { Thread.sleep(200); "phone" }, { taken++ }) { Thread.sleep(80); throw java.io.IOException("down") })
        assertEquals("server", besidePhone(20, 600, { "phone" }, { taken++ }) { Thread.sleep(100); "server" })
        assertEquals("told only when the phone's text is the answer", 2, taken)
        val refused = runCatching { besidePhone(5_000, 9_000, { "phone" }) { throw ApiException(402, "x") } }.exceptionOrNull()
        assertEquals(402, (refused as ApiException).code)
        val e = runCatching { besidePhone(20, 40, { null }) { Thread.sleep(60); throw java.io.IOException("down") } }.exceptionOrNull()
        assertEquals("down", e!!.message)
    }

    @Test
    fun `every new link ends too - the phone's engine takes the recording`() {
        ports.phoneAvailable = true
        start()
        talk(5, heard = true)
        repeat(3) { ports.listener!!.onClosed() }
        assertEquals(1, ports.phoneOpened)
        assertEquals(5 * 32_000, ports.phoneSession.audio.size())
        assertTrue(controller.state is DictationState.Recording)
    }

    @Test
    fun `no credit in the middle of speech still ends the recording`() {
        start()
        talk(5, heard = true)
        speak(ServerMessage.Error("x", code = "insufficient_quota"))
        assertEquals(true, (controller.state as DictationState.Failed).noCredit)
    }
}

internal class FakePorts : DictationPorts {
    val poorLinks = mutableListOf<String>()
    override fun linkPoor(why: String) { poorLinks.add(why) }
    var ways = 1
    override fun linkWays() = ways
    val links = mutableListOf<Map<String, Any?>>()
    override fun link(data: Map<String, Any?>) { links.add(data) }
    var listener: RealtimeListener? = null
    var session = FakeSession()
    var openCount = 0
    /** The engine the next link runs on: the phone's own, or the server. */
    var onDevice = false
    /** The person chose dictation on the phone (the setting), as against the phone being offline or signed out. */
    var onPhoneChosen = true
    override fun onPhoneByChoice() = onPhoneChosen
    var micOn = false
    var micAvailable = true
    var frameSink: ((ByteArray, Int) -> Unit)? = null
    var errorSink: ((Throwable) -> Unit)? = null
    var cleanupArgs: Pair<String, String?>? = null
    var cleanupDone: ((Result<String>) -> Unit)? = null
    val committed = mutableListOf<String>()
    /** Where each committed text was decoded, as the controller reports it (review A4-3). */
    val origins = mutableListOf<TextOrigin>()
    /** When set, the next opened links run on the phone with a model in this language. */
    var onDeviceLanguage: String? = null
    /** False: the next opened phone links name no model (their decodes ran on more than one). */
    var onDeviceModelKnown = true
    var asyncAudio: ByteArray? = null
    var asyncWarmMs = 0L
    var asyncDone: ((Result<String>) -> Unit)? = null
    val sessionAttempts = mutableListOf<String>()
    var asyncAttempt: String? = null
    val timings = mutableListOf<Map<String, Any?>>()
    var clockMs = 0L

    override fun timing(data: Map<String, Any?>) { timings.add(data) }
    override fun nowMs(): Long = clockMs

    /** Owner, 4 Dec: the phone has its offline model (the fallback), and the phone has internet now. */
    var phoneAvailable = false
    var internet = true
    var phoneOpened = 0
    var phoneListener: RealtimeListener? = null
    var phoneSession = FakeSession()
    override fun online(): Boolean = internet
    override fun openOnPhone(listener: RealtimeListener): RealtimeSession? {
        if (!phoneAvailable) return null
        phoneOpened++
        phoneListener = listener
        val s = FakeSession()
        phoneSession = s
        return object : RealtimeSession() {
            override val onDevice: Boolean get() = true
            override fun sendAudio(buffer: ByteArray, length: Int) { s.frames++; s.audio.write(buffer, 0, length) }
            override fun end() { s.ended = true }
            override fun cancel() { s.cancelled = true }
            override fun queuedBytes(): Long = s.unsent
        }
    }

    override fun openSession(listener: RealtimeListener, attemptId: String): RealtimeSession {
        openCount++
        sessionAttempts.add(attemptId)
        this.listener = listener
        session = FakeSession()
        val s = session
        val language = onDeviceLanguage
        val known = onDeviceModelKnown
        val onPhone = onDevice || language != null
        return object : RealtimeSession() {
            override val onDevice: Boolean get() = onPhone
            override val finishGraceMs: Long get() = if (onPhone) 20_000 else 1500
            override val model: OfflineModelInfo? get() = language?.takeIf { known }?.let { OfflineModelInfo("test-$it", it) }
            override fun sendAudio(buffer: ByteArray, length: Int) { s.frames++; s.audio.write(buffer, 0, length) }
            override fun end() { s.ended = true }
            override fun cancel() { s.cancelled = true }
            override fun queuedBytes(): Long = s.unsent
        }
    }

    override fun startMic(onFrame: (ByteArray, Int) -> Unit, onError: (Throwable) -> Unit): Boolean {
        if (!micAvailable) return false
        micOn = true
        frameSink = onFrame
        errorSink = onError
        return true
    }

    override fun stopMic() {
        micOn = false
    }

    override fun cleanup(raw: String, taskUid: String?, done: (Result<String>) -> Unit) {
        cleanupArgs = raw to taskUid
        cleanupDone = done
    }

    override fun commit(text: String) = commit(text, TextOrigin.SERVER)

    override fun commit(text: String, origin: TextOrigin) {
        committed.add(text)
        origins.add(origin)
    }

    /** The keyboard writes the live text at release ([DictationPorts.writeEarly]). */
    var earlyOn = false
    /** The field's text before the cursor. */
    var field = ""
    private var early: String? = null
    private var touched = false
    val replaced = mutableListOf<String>()

    /** The person types in the field. */
    fun type(text: String) { field += text; touched = true }

    override fun writeEarly(text: String, origin: TextOrigin): Boolean {
        if (!earlyOn) return false
        field += text
        early = text
        return true
    }

    /** How often the controller said the wait for the better text is over ([DictationPorts.releaseEarly]). */
    var released = 0
    override fun releaseEarly() { released++ }

    /** The words written in the field after the stop ([DictationPorts.growEarly]), in order. */
    val grown = mutableListOf<String>()

    override fun growEarly(text: String, origin: TextOrigin): Boolean {
        val old = early ?: return false
        if (touched || !field.endsWith(old)) return false
        field = field.dropLast(old.length) + text
        early = text
        grown.add(text)
        return true
    }

    override fun replaceEarly(text: String, origin: TextOrigin): Boolean {
        val old = early ?: return false
        early = null
        if (touched || !field.endsWith(old)) return false
        field = field.dropLast(old.length) + text
        replaced.add(text)
        return true
    }

    /** Every raw text the controller handed over to be kept (Recent Dictations). */
    val heard = mutableListOf<String>()
    override fun heard(raw: String) { heard.add(raw) }

    val commands = mutableListOf<VoiceCommand>()
    override fun runCommand(command: VoiceCommand) { commands.add(command) }

    var hintsOn = false
    var hintsDropped = 0
    override fun hintsSent() = hintsOn
    override fun dropHints() { hintsOn = false; hintsDropped++ }

    override fun post(block: () -> Unit) = block()

    private val delayed = mutableListOf<() -> Unit>()
    val delays = mutableListOf<Long>()

    override fun postDelayed(delayMs: Long, block: () -> Unit) { delays.add(delayMs); delayed.add(block) }

    fun runDelayed() { delayed.toList().also { delayed.clear() }.forEach { it() } }

    override fun transcribeAsync(audio: ByteArray, attemptId: String, warmMs: Long, done: (Result<String>) -> Unit) {
        asyncAttempt = attemptId
        asyncWarmMs = warmMs
        asyncAudio = audio.copyOfRange((warmMs * 32).toInt(), audio.size)
        asyncDone = done
    }
}
