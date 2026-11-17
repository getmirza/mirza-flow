package app.getmirza.qalam

import com.k2fsa.sherpa.onnx.OnlineProbe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Nemotron-style models: the language goes in as a prompt, audio is fed in steps, the tail is flushed. */
class StreamingBridgeTest {
    @Before fun clean() = OnlineProbe.reset()

    @Test fun `builds a streaming transducer config with the language prompt`() {
        val loader = StreamingBridgeTest::class.java.classLoader!!
        val bridge = SherpaStreamingBridge(loader, "/m/encoder.onnx", "/m/decoder.onnx", "/m/joiner.onnx", "/m/tokens.txt", languagePrompt = "fa-IR")
        val cfg = OnlineProbe.config!!
        assertEquals("/m/encoder.onnx", cfg.modelConfig.transducer.encoder)
        assertEquals("/m/decoder.onnx", cfg.modelConfig.transducer.decoder)
        assertEquals("/m/joiner.onnx", cfg.modelConfig.transducer.joiner)
        assertEquals("/m/tokens.txt", cfg.modelConfig.tokens)
        assertEquals(2, cfg.modelConfig.numThreads)
        assertFalse("one utterance, no endpoint splitting", cfg.enableEndpoint)
        assertEquals("greedy_search", cfg.decodingMethod)

        val text = bridge.decode(FloatArray(16_000))
        assertEquals("fa-IR", OnlineProbe.options["language"])
        // 0.5 s of silence first (else the first word can drop), the audio, then a silent tail to flush the last chunk.
        assertEquals(8_000 + 16_000 + 32_000, OnlineProbe.fed)
        assertTrue(OnlineProbe.finished)
        assertTrue(OnlineProbe.decodes > 0)
        assertEquals("live 56000", text)
        assertEquals(1, OnlineProbe.streamsReleased)

        bridge.close()
        assertTrue(OnlineProbe.recognizerReleased)
    }

    @Test fun `no prompt means the model's own default`() {
        val bridge = SherpaStreamingBridge(StreamingBridgeTest::class.java.classLoader!!, "e", "d", "j", "t", languagePrompt = null)
        bridge.decode(FloatArray(1600))
        assertFalse(OnlineProbe.options.containsKey("language"))
    }
}
