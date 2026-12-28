package app.getmirza.qalam

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** Owner, 4 Dec: in offline dictation the voice of other people (a TV, another person) is not written. */
class OwnVoiceTest {
    private companion object {
        /** How loud each "voice" of the tests is: the fake model tells voices apart by loudness. */
        const val OWNER = 8_000
        const val UNSURE = 12_000
        const val OTHER = 16_000
        val OWNER_PRINT = floatArrayOf(1f, 0f)
    }

    /** A model that hears the owner in audio as loud as [OWNER], someone else in [OTHER], and is unsure in between. */
    private class FakeEmbedder : VoiceEmbedder {
        var calls = 0
        var fail = false
        override fun embed(samples: FloatArray): FloatArray {
            calls++
            check(!fail) { "model failed" }
            val peak = samples.maxOf { abs(it) } * 32768
            // Likeness to the owner: 1 at OWNER, 0.5 at UNSURE, 0 at OTHER.
            val like = ((OTHER - peak) / (OTHER - OWNER)).coerceIn(0f, 1f)
            return floatArrayOf(like * 3, sqrt(1 - like * like) * 3) // not unit length: the gate must normalise
        }
    }

    private fun tone(amplitude: Int, ms: Int) = ShortArray(ms * 16) { (sin(2 * PI * 440 * it / 16000) * amplitude).toInt().toShort() }

    // The measure itself.

    @Test fun `the owner's voice scores high and another voice low`() {
        val model = FakeEmbedder()
        assertEquals(1f, OwnVoice.score(model, OWNER_PRINT, tone(OWNER, 3_000))!!, 0.01f)
        assertEquals(0f, OwnVoice.score(model, OWNER_PRINT, tone(OTHER, 3_000))!!, 0.01f)
    }

    @Test fun `a phrase with the owner's voice in any part of it scores as the owner`() {
        val model = FakeEmbedder()
        assertEquals(1f, OwnVoice.score(model, OWNER_PRINT, tone(OTHER, 6_000) + tone(OWNER, 3_000))!!, 0.01f)
        assertEquals(1f, OwnVoice.score(model, OWNER_PRINT, tone(OWNER, 3_000) + tone(OTHER, 6_000))!!, 0.01f)
        // Someone else all along: every window was asked, none was the owner.
        model.calls = 0
        assertEquals(0f, OwnVoice.score(model, OWNER_PRINT, tone(OTHER, 9_000))!!, 0.01f)
        assertEquals(5, model.calls) // 3 s windows, 1.5 s apart, over 9 s
    }

    @Test fun `a phrase under one and a half seconds is not scored`() {
        val model = FakeEmbedder()
        assertNull(OwnVoice.score(model, OWNER_PRINT, tone(OTHER, 1_400)))
        assertEquals(0, model.calls)
    }

    @Test fun `enrollment is the mean of four three-second windows, at unit length`() {
        val model = FakeEmbedder()
        val print = OwnVoice.enroll(model, tone(OWNER, 12_000))!!
        assertEquals(4, model.calls)
        assertArrayEquals(OWNER_PRINT, print, 0.001f)
        assertNull("too little speech is no enrollment", OwnVoice.enroll(model, tone(OWNER, 11_000)))
    }

    // Review, 5 Dec: a 60 s phrase of a TV ran 39 model calls in a row and held the live text back.
    @Test fun `a long phrase asks the model at most eight times, from its start to its end`() {
        val model = FakeEmbedder()
        assertEquals(0f, OwnVoice.score(model, OWNER_PRINT, tone(OTHER, 60_000))!!, 0.01f)
        assertEquals(8, model.calls)
        assertEquals("the last piece ends with the phrase", 1f, OwnVoice.score(model, OWNER_PRINT, tone(OTHER, 57_000) + tone(OWNER, 3_000))!!, 0.01f)
        model.calls = 0
        assertEquals("the first piece that is enough ends the asking", 1f, OwnVoice.score(model, OWNER_PRINT, tone(OWNER, 60_000))!!, 0.01f)
        assertEquals(1, model.calls)
    }

    // Review, 5 Dec: an enrollment with a TV on was saved as the owner, and then the owner's own phrases vanished.
    @Test fun `an enrollment whose pieces are not one voice is refused`() {
        assertNull(OwnVoice.enroll(FakeEmbedder(), tone(OWNER, 9_000) + tone(OTHER, 3_000)))
        assertNull(OwnVoice.enroll(FakeEmbedder(), tone(OTHER, 3_000) + tone(OWNER, 9_000)))
    }

    @Test fun `an enrollment of one voice that varies a little is accepted`() {
        val print = OwnVoice.enroll(FakeEmbedder(), tone(OWNER, 9_000) + tone(UNSURE, 3_000))!!
        assertTrue(print[0] > 0.9f)
    }

    @Test fun `the gate drops only a clearly different voice`() {
        val gate = OwnVoice.gate(OWNER_PRINT, FakeEmbedder())!!
        assertFalse(gate.isSomeoneElse(tone(OWNER, 3_000)))
        assertTrue(gate.isSomeoneElse(tone(OTHER, 3_000)))
        assertFalse("unsure is kept", gate.isSomeoneElse(tone(UNSURE, 3_000)))
        assertFalse("short is kept", gate.isSomeoneElse(tone(OTHER, 1_000)))
    }

    @Test fun `no enrollment or no model means no gate`() {
        assertNull(OwnVoice.gate(null, FakeEmbedder()))
        assertNull(OwnVoice.gate(OWNER_PRINT, null))
    }

    @Test fun `a voice print survives the trip to its file and back, and a damaged file is no print`() {
        val print = floatArrayOf(0.6f, -0.8f, 0f)
        assertArrayEquals(print, OwnVoice.fromBytes(OwnVoice.toBytes(print)), 0f)
        assertNull(OwnVoice.fromBytes(ByteArray(0)))
        assertNull(OwnVoice.fromBytes(ByteArray(7)))
    }

    // The files on the phone (review, 5 Dec).

    private fun tempDir() = java.nio.file.Files.createTempDirectory("own-voice").toFile()
    private fun sha256(text: String) = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }
    private val spec = ModelFile("model.onnx", 5, sha256("hello"), emptyList())

    @Test fun `a model file of the right size is ready only after its hash was checked`() {
        val dir = tempDir()
        val model = VoiceModel(dir, spec) { FakeEmbedder() }
        assertFalse(model.isReady())
        model.file.writeText("hello")
        assertFalse("size alone is not enough", VoiceModel(dir, spec) { FakeEmbedder() }.isReady())
        assertTrue(model.accept())
        assertTrue(model.isReady())
        assertTrue("and stays ready for the next start", VoiceModel(dir, spec) { FakeEmbedder() }.isReady())
    }

    @Test fun `a downloaded file with other content is removed`() {
        val model = VoiceModel(tempDir(), spec) { FakeEmbedder() }
        model.file.writeText("jello")
        assertFalse(model.accept())
        assertFalse(model.file.exists())
        assertFalse(model.isReady())
    }

    /** A model on the phone, downloaded and checked. */
    private fun readyDir() = tempDir().also { dir -> VoiceModel(dir, spec) { FakeEmbedder() }.apply { file.writeText("hello"); accept() } }

    /** The process "dies" inside the engine's load: [nextStart] runs at that moment, as the next start of the app would. */
    private fun dieInLoad(dir: java.io.File, nextStart: () -> Unit) {
        val model = VoiceModel(dir, spec) { nextStart(); throw IllegalStateException("died") }
        model.isReady()
        runCatching { model.embed(FloatArray(16)) }
    }

    // Re-review, 5 Dec: Android also kills a keyboard for its own reasons, so one mark left over is not yet a crash.
    // (What a "next start" saw is noted and checked afterwards: a failed check inside the load would be swallowed.)
    @Test fun `one start that finds a load unfinished keeps the model, the second in a row drops it`() {
        val dir = readyDir()
        val problems = mutableListOf<String>()
        val seen = mutableListOf<String>()
        dieInLoad(dir) {
            val second = VoiceModel(dir, spec, { kind, _ -> problems += kind }) { FakeEmbedder() }
            seen += "second start: ready=${second.isReady()}, problems=${problems.size}"
            // The second start loads it again and dies again; the third start finds that.
            dieInLoad(dir) {
                val third = VoiceModel(dir, spec, { kind, _ -> problems += kind }) { FakeEmbedder() }
                seen += "third start: ready=${third.isReady()}, file=${third.file.exists()}"
            }
        }
        assertEquals(listOf("second start: ready=true, problems=0", "third start: ready=false, file=false"), seen)
        assertEquals(listOf("own_voice_load_crashed"), problems)
    }

    @Test fun `a load that worked in between forgives the unfinished one`() {
        val dir = readyDir()
        val problems = mutableListOf<String>()
        var ready: Boolean? = null
        dieInLoad(dir) { VoiceModel(dir, spec) { FakeEmbedder() }.apply { isReady() }.embed(FloatArray(16)) }
        dieInLoad(dir) { ready = VoiceModel(dir, spec, { kind, _ -> problems += kind }) { FakeEmbedder() }.isReady() }
        assertEquals(true, ready)
        assertEquals(emptyList<String>(), problems)
    }

    @Test fun `the mark is looked for once per process, so a load in progress is never taken for a crash`() {
        val dir = readyDir()
        lateinit var model: VoiceModel
        var readyDuringLoad: Boolean? = null
        // The settings page asks while the worker is inside the load.
        model = VoiceModel(dir, spec) { readyDuringLoad = model.isReady(); FakeEmbedder() }
        assertTrue(model.isReady())
        model.embed(FloatArray(16))
        assertEquals(true, readyDuringLoad)
        assertTrue(model.file.exists())
    }

    @Test fun `the process dying in the first use of the model counts like dying in its load`() {
        val dir = readyDir()
        val problems = mutableListOf<String>()
        var ready: Boolean? = null
        // First strike: the load came back, the first embed did not.
        val first = VoiceModel(dir, spec) { VoiceEmbedder { VoiceModel(dir, spec) { FakeEmbedder() }.isReady(); throw IllegalStateException("died") } }
        first.isReady()
        runCatching { first.embed(FloatArray(16)) }
        // Second strike, in the load.
        dieInLoad(dir) { ready = VoiceModel(dir, spec, { kind, _ -> problems += kind }) { FakeEmbedder() }.isReady() }
        assertEquals(false, ready)
        assertEquals(listOf("own_voice_load_crashed"), problems)
    }

    @Test fun `a load that worked leaves nothing behind, and loads once`() {
        val dir = tempDir()
        var loads = 0
        val model = VoiceModel(dir, spec) { loads++; FakeEmbedder() }
        model.file.writeText("hello")
        model.accept()
        model.embed(FloatArray(16)); model.embed(FloatArray(16))
        assertEquals(1, loads)
        assertTrue(VoiceModel(dir, spec) { FakeEmbedder() }.isReady())
    }

    @Test fun `a model loaded ahead is not loaded again by the first phrase, and leaves no mark`() {
        val dir = tempDir()
        var loads = 0
        val model = VoiceModel(dir, spec) { loads++; FakeEmbedder() }
        model.file.writeText("hello")
        model.accept()
        model.warm(); model.warm()
        assertEquals(1, loads)
        assertFalse("no mark is left after a load ahead", java.io.File(dir, "loading").exists())
        model.embed(FloatArray(16))
        assertEquals(1, loads)
    }

    @Test fun `a load ahead that fails is reported once and not tried by the first phrase`() {
        var loads = 0
        val problems = mutableListOf<String>()
        val model = VoiceModel(tempDir(), spec, { kind, _ -> problems += kind }) { loads++; error("bad model") }
        model.file.writeText("hello")
        model.accept()
        model.warm()
        assertTrue(runCatching { model.embed(FloatArray(16)) }.isFailure)
        assertEquals(1, loads)
        assertEquals(listOf("own_voice_load_failed"), problems)
    }

    @Test fun `a model that did not load is not tried for every phrase, and is tried again after a new download`() {
        var loads = 0
        val problems = mutableListOf<String>()
        val model = VoiceModel(tempDir(), spec, { kind, _ -> problems += kind }) { if (loads++ == 0) error("bad model") else FakeEmbedder() }
        model.file.writeText("hello")
        model.accept()
        assertTrue(runCatching { model.embed(FloatArray(16)) }.isFailure)
        assertTrue(runCatching { model.embed(FloatArray(16)) }.isFailure)
        assertEquals(1, loads)
        assertEquals(listOf("own_voice_load_failed"), problems)
        assertTrue("a failed load is not a crash: the file stays", model.isReady())
        model.file.writeText("hello") // downloaded again
        assertTrue(model.accept())
        model.embed(FloatArray(16))
        assertEquals(2, loads)
    }

    @Test fun `the voice print is read from its file once and follows a new recording and a delete`() {
        val dir = tempDir()
        val file = java.io.File(dir, "print.f32")
        val print = VoicePrint(file)
        assertNull(print.get())
        print.save(floatArrayOf(0.6f, 0.8f))
        assertEquals("written whole: nothing but the print is left in the folder", listOf("print.f32"), dir.list()!!.toList())
        assertArrayEquals(floatArrayOf(0.6f, 0.8f), VoicePrint(file).get(), 0f)
        val read = VoicePrint(file).apply { get() }
        file.delete()
        assertArrayEquals("kept in memory after the first read", floatArrayOf(0.6f, 0.8f), read.get(), 0f)
        print.save(floatArrayOf(1f, 0f))
        assertArrayEquals(floatArrayOf(1f, 0f), print.get(), 0f)
        print.forget()
        assertNull(print.get())
        assertFalse(file.exists())
    }

    // Re-review, 5 Dec: every failure said "record somewhere quiet", so a model that cannot load was re-recorded forever.
    @Test fun `an enrollment says what went wrong`() {
        var saved: FloatArray? = null
        assertEquals(OwnVoice.Enrolled.OK, OwnVoice.enrollAndSave(FakeEmbedder(), tone(OWNER, 12_000)) { saved = it })
        assertArrayEquals(OWNER_PRINT, saved, 0.001f)
        saved = null
        assertEquals(OwnVoice.Enrolled.NOT_ONE_VOICE, OwnVoice.enrollAndSave(FakeEmbedder(), tone(OWNER, 9_000) + tone(OTHER, 3_000)) { saved = it })
        assertEquals(OwnVoice.Enrolled.MODEL_FAILED, OwnVoice.enrollAndSave(FakeEmbedder().apply { fail = true }, tone(OWNER, 12_000)) { saved = it })
        assertEquals(OwnVoice.Enrolled.MODEL_FAILED, OwnVoice.enrollAndSave(null, tone(OWNER, 12_000)) { saved = it })
        assertNull(saved)
        assertEquals(OwnVoice.Enrolled.NOT_SAVED, OwnVoice.enrollAndSave(FakeEmbedder(), tone(OWNER, 12_000)) { throw java.io.IOException("disk full") })
    }

    // The sessions.

    /** Runs every task at once, on the caller's thread, so the test sees the session's order exactly. */
    private class Inline : AbstractExecutorService() {
        private var down = false
        override fun execute(command: Runnable) {
            if (down) throw java.util.concurrent.RejectedExecutionException()
            command.run()
        }
        override fun shutdown() { down = true }
        override fun shutdownNow(): MutableList<Runnable> { down = true; return mutableListOf() }
        override fun isShutdown() = down
        override fun isTerminated() = down
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private class Heard : RealtimeListener {
        val messages = mutableListOf<ServerMessage>()
        var failure: Throwable? = null
        override fun onOpen() {}
        override fun onMessage(message: ServerMessage) { messages += message }
        override fun onFailure(error: Throwable) { failure = error }
        val finals get() = messages.filterIsInstance<ServerMessage.Final>().map { it.text }
        val shown get() = messages.filterIsInstance<ServerMessage.Partial>().map { it.text }.filter { it.isNotEmpty() }
    }

    /** A live model that "hears" one word per 100 ms of loud audio. */
    private class LiveModel : LiveDecoder {
        override fun isLive() = true
        override fun openLive(): LiveStream = object : LiveStream {
            val words = mutableListOf<String>()
            override fun accept(samples: FloatArray) { if (samples.maxOf { abs(it) } > 0.1f) words += "w${words.size + 1}" }
            override fun text() = words.joinToString(" ")
            override fun finish() = text()
            override fun close() {}
        }
    }

    private class WholeModel : OfflineDecoder {
        override fun prepare() {}
        override fun decode(samples: FloatArray) = "hello"
    }

    /** Speaks [ms] of a voice into [session], in the microphone's 100 ms pieces; amplitude 0 is silence. */
    private fun say(session: RealtimeSession, amplitude: Int, ms: Int) = repeat(ms / 100) {
        val pcm = tone(amplitude, 100)
        val bytes = ByteArray(pcm.size * 2) { i -> (if (i % 2 == 0) pcm[i / 2].toInt() else pcm[i / 2].toInt() shr 8).toByte() }
        session.sendAudio(bytes, bytes.size)
    }

    private fun live(heard: Heard, gate: VoiceGate?) = LiveOfflineSession(LiveModel(), heard, Inline(), gate = gate)
    private fun whole(heard: Heard, gate: VoiceGate?) = OfflineSession(WholeModel(), heard, Inline(), gate = gate)
    private fun sessions(gate: VoiceGate?) = listOf(Heard().let { it to live(it, gate) }, Heard().let { it to whole(it, gate) })

    @Test fun `the enrolled voice is written`() = sessions(OwnVoice.gate(OWNER_PRINT, FakeEmbedder())).forEach { (heard, session) ->
        say(session, OWNER, 3_000)
        say(session, 0, 1_000) // the pause closes the phrase
        assertEquals(1, heard.finals.size)
        assertNull(heard.failure)
    }

    @Test fun `a clearly different voice is not written, and its live text goes away`() = sessions(OwnVoice.gate(OWNER_PRINT, FakeEmbedder())).forEach { (heard, session) ->
        say(session, OTHER, 3_000)
        assertTrue("its live text was on the screen", heard.shown.isNotEmpty())
        say(session, 0, 1_000)
        assertEquals(emptyList<String>(), heard.finals)
        assertEquals(ServerMessage.Partial(""), heard.messages.last())
        // The owner speaks next: written as usual.
        say(session, OWNER, 3_000)
        say(session, 0, 1_000)
        assertEquals(1, heard.finals.size)
    }

    @Test fun `a different voice still open when the user stops is not written either`() = sessions(OwnVoice.gate(OWNER_PRINT, FakeEmbedder())).forEach { (heard, session) ->
        say(session, OTHER, 3_000)
        session.end()
        assertEquals(emptyList<String>(), heard.finals)
        assertEquals(listOf(ServerMessage.Partial(""), ServerMessage.Finished(null)), heard.messages.takeLast(2))
    }

    @Test fun `an unsure voice is written`() = sessions(OwnVoice.gate(OWNER_PRINT, FakeEmbedder())).forEach { (heard, session) ->
        say(session, UNSURE, 3_000)
        say(session, 0, 1_000)
        assertEquals(1, heard.finals.size)
    }

    @Test fun `a short phrase is written whoever said it, without asking the model`() {
        val model = FakeEmbedder()
        sessions(OwnVoice.gate(OWNER_PRINT, model)).forEach { (heard, session) ->
            say(session, OTHER, 1_000)
            say(session, 0, 1_000)
            assertEquals(1, heard.finals.size)
        }
        assertEquals(0, model.calls)
    }

    @Test fun `with no enrollment nothing changes`() = sessions(OwnVoice.gate(null, FakeEmbedder())).forEach { (heard, session) ->
        say(session, OTHER, 3_000)
        say(session, 0, 1_000)
        assertEquals(1, heard.finals.size)
    }

    @Test fun `with the model missing nothing changes`() = sessions(OwnVoice.gate(OWNER_PRINT, null)).forEach { (heard, session) ->
        say(session, OTHER, 3_000)
        say(session, 0, 1_000)
        assertEquals(1, heard.finals.size)
    }

    @Test fun `a voice model that fails keeps the text and the dictation`() = sessions(OwnVoice.gate(OWNER_PRINT, FakeEmbedder().apply { fail = true })).forEach { (heard, session) ->
        say(session, OTHER, 3_000)
        say(session, 0, 1_000)
        assertEquals(1, heard.finals.size)
        assertNull(heard.failure)
    }

    @Test fun `a recording kept while the model downloads comes back sample for sample`() {
        val pcm = shortArrayOf(0, 1, -1, Short.MAX_VALUE, Short.MIN_VALUE, 1234, -4321)
        org.junit.Assert.assertArrayEquals(pcm, OwnVoice.pcmOf(OwnVoice.pcmBytes(pcm)))
        org.junit.Assert.assertEquals(14, OwnVoice.pcmBytes(pcm).size)
    }
}
