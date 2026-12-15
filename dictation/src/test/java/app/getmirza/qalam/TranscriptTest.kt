package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptTest {
    @Test
    fun `progress says how much audio the server heard`() {
        assertEquals(ServerMessage.Progress(13_440), parseServerMessage("""{"type":"progress","received_ms":13440}"""))
    }

    @Test
    fun `parses each server message type`() {
        assertEquals(ServerMessage.Partial("سل"), parseServerMessage("""{"type":"partial","text":"سل"}"""))
        assertEquals(ServerMessage.Final("سلام"), parseServerMessage("""{"type":"final","text":"سلام"}"""))
        assertEquals(ServerMessage.Finished("t1"), parseServerMessage("""{"type":"finished","task_uid":"t1"}"""))
        assertEquals(ServerMessage.Finished(null), parseServerMessage("""{"type":"finished"}"""))
        assertEquals(ServerMessage.Error("boom"), parseServerMessage("""{"type":"error","detail":"boom"}"""))
        assertEquals(ServerMessage.Unknown, parseServerMessage("not json"))
        assertEquals(ServerMessage.Unknown, parseServerMessage("""{"type":"other"}"""))
    }

    @Test
    fun `accumulator keeps finals and replaces partial`() {
        val acc = TranscriptAccumulator()
        acc.apply(ServerMessage.Final("سلام "))
        acc.apply(ServerMessage.Partial("دن"))
        acc.apply(ServerMessage.Partial("دنیا"))
        assertEquals("سلام دنیا", acc.liveText)
        assertEquals("سلام ", acc.finalText)
        acc.apply(ServerMessage.Final("دنیا"))
        assertEquals("سلام دنیا", acc.finalText)
        assertEquals("", acc.partial)
        acc.reset()
        assertEquals("", acc.liveText)
    }

    @Test
    fun `realtime url swaps scheme and appends path`() {
        assertEquals(
            "wss://getmirza.ir/api/ai/v1/transcribes/realtime",
            realtimeUrl("https://getmirza.ir/api/ai/v1/"),
        )
        assertEquals("ws://10.0.2.2:8000/api/transcribes/realtime", realtimeUrl("http://10.0.2.2:8000/api"))
    }

    @Test
    fun `config declares raw pcm`() {
        val cfg = JSONObject(realtimeConfigJson(16_000))
        assertEquals("pcm_s16le", cfg.getString("audio_format"))
        assertEquals(16_000, cfg.getInt("sample_rate"))
        assertEquals(1, cfg.getInt("num_channels"))
        assertEquals("fa", cfg.getJSONArray("language_hints").getString(0))
        assertTrue(!cfg.has("attempt_id"))
    }

    @Test
    fun `config names the attempt so the server charges it once`() {
        val cfg = JSONObject(realtimeConfigJson(16_000, attemptId = "op-1"))
        assertEquals("op-1", cfg.getString("attempt_id"))
    }

    @Test
    fun `the Qalam live text says its reconnects carry new audio`() {
        // Qalam app (owner, 13 Nov): live links of one recording add up on the server.
        val cfg = JSONObject(realtimeConfigJson(16_000, attemptId = "rec-1", attemptMode = ATTEMPT_SEGMENTS))
        assertEquals("rec-1", cfg.getString("attempt_id"))
        assertEquals("segments", cfg.getString("attempt_mode"))
        // The keyboard's links replay the dictation: no mode, as before.
        assertTrue(!JSONObject(realtimeConfigJson(16_000, attemptId = "op-1")).has("attempt_mode"))
        // A mode without an attempt means nothing and is not sent.
        assertTrue(!JSONObject(realtimeConfigJson(16_000, attemptMode = ATTEMPT_SEGMENTS)).has("attempt_mode"))
    }

    @Test fun `an error keeps the server's code, so no credit can be told apart`() {
        val m = parseServerMessage("""{"type":"error","error_code":"insufficient_quota","detail":"x"}""") as ServerMessage.Error
        assertEquals("insufficient_quota", m.code)
        assertEquals(true, m.noCredit)
        val exhausted = parseServerMessage("""{"type":"error","error_code":"subscription_exhausted","detail":"x"}""") as ServerMessage.Error
        assertEquals(true, exhausted.noCredit)
        val other = parseServerMessage("""{"type":"error","detail":"Realtime session failed"}""") as ServerMessage.Error
        assertEquals(null, other.code)
        assertEquals(false, other.noCredit)
    }

    // Toolkit 0.1.184 (coordinator, 2 Dec): the server cleans the dictation itself when the link asks for it, so the
    // flag is sent with cleanup on and no rewrite style; never otherwise.
    @Test
    fun `the link asks the server to clean up only with cleanup on and no style`() {
        assertEquals(true, JSONObject(realtimeConfigJson(16_000, cleanup = true)).optBoolean("cleanup"))
        assertTrue(!JSONObject(realtimeConfigJson(16_000, cleanup = false)).has("cleanup"))
        assertTrue(!JSONObject(realtimeConfigJson(16_000, cleanup = true, style = "formal")).has("cleanup"))
        assertTrue(!JSONObject(realtimeConfigJson(16_000)).has("cleanup"))
    }
}
