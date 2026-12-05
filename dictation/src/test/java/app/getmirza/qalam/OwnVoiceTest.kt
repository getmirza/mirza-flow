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
}
