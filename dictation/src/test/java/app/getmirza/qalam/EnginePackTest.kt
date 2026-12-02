package app.getmirza.qalam

import com.k2fsa.sherpa.onnx.Probe
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EnginePackTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(vararg entries: Pair<String, ByteArray>): File {
        val f = tmp.newFile()
        ZipOutputStream(f.outputStream()).use { z ->
            entries.forEach { (name, bytes) -> z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
        }
        return f
    }

    @Test fun `sha256 matches the known value`() {
        val f = tmp.newFile().apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", EnginePackFiles.sha256(f))
    }

    @Test fun `extract writes only the expected files`() {
        val z = zip("engine.jar" to byteArrayOf(1, 2), "libsherpa-onnx-jni.so" to byteArrayOf(3))
        val dest = tmp.newFolder("out")
        EnginePackFiles.extract(z, dest, setOf("engine.jar", "libsherpa-onnx-jni.so"))
        assertArrayEquals(byteArrayOf(1, 2), File(dest, "engine.jar").readBytes())
        assertArrayEquals(byteArrayOf(3), File(dest, "libsherpa-onnx-jni.so").readBytes())
    }

    @Test fun `extract refuses extra files and path tricks`() {
        for (bad in listOf("evil.so", "../engine.jar", "sub/engine.jar")) {
            val z = zip(bad to byteArrayOf(9))
            val dest = tmp.newFolder()
            try {
                EnginePackFiles.extract(z, dest, setOf("engine.jar"))
                fail("accepted $bad")
            } catch (e: IOException) {
                assertTrue(dest.listFiles().isNullOrEmpty())
            }
        }
    }

    @Test fun `the pack for a phone is chosen by its processor type`() {
        assertEquals("arm64-v8a", EnginePack.abi(arrayOf("arm64-v8a", "armeabi-v7a", "armeabi")))
        assertEquals("armeabi-v7a", EnginePack.abi(arrayOf("armeabi-v7a", "armeabi")))
        assertNull(EnginePack.abi(arrayOf("x86"))) // x86_64 has a pack since 2 Dec; 32-bit x86 none
    }

    @Test fun `pack names and urls follow the published layout`() {
        assertEquals("qalam-engine-2.0.1-arm64-v8a.zip", EnginePack.fileName("arm64-v8a"))
        assertEquals("https://getmirza.ir/app/engine/qalam-engine-2.0.1-arm64-v8a.zip", EnginePack.url("arm64-v8a"))
        assertEquals(64, EnginePack.expectedSha256("arm64-v8a").length)
    }

    @Test fun `bridge builds the engine config and decodes through the loaded classes`() {
        val loader = EnginePackTest::class.java.classLoader!!
        val bridge = SherpaBridge(loader, "/m/model.onnx", "/m/tokens.txt")
        val cfg = Probe.config!!
        assertEquals("/m/model.onnx", cfg.modelConfig.nemo.model)
        assertEquals("/m/tokens.txt", cfg.modelConfig.tokens)
        assertEquals(2, cfg.modelConfig.numThreads)
        assertFalse(cfg.modelConfig.debug)
        assertEquals("cpu", cfg.modelConfig.provider)
        assertEquals(16_000, cfg.featConfig.sampleRate)
        assertEquals(80, cfg.featConfig.featureDim)
        assertEquals("greedy_search", cfg.decodingMethod)

        val text = bridge.decode(FloatArray(1600))
        assertEquals("متن 1600", text)
        assertEquals(16_000, Probe.rate)
        assertEquals(1600, Probe.decoded!!.size)
        assertEquals(1, Probe.streamsReleased)

        bridge.close()
        assertTrue(Probe.recognizerReleased)
    }

    // Coordinator, 2 Dec: an x86_64 pack for the emulator and the rare x86_64 phones. A device that reports x86_64 first
    // (the emulator also lists arm64 through its translator, which the engine's library cannot use) gets x86_64.
    @Test
    fun `an x86_64 device gets the x86_64 pack, an arm phone still its own`() {
        assertEquals("x86_64", EnginePack.abi(arrayOf("x86_64", "arm64-v8a")))
        assertEquals("arm64-v8a", EnginePack.abi(arrayOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("6774eb8cadce0de3a4d65746942f71c10db2569f423c7ca4927bbb288a661d32", EnginePack.expectedSha256("x86_64"))
        assertEquals("https://getmirza.ir/app/engine/qalam-engine-2.0.1-x86_64.zip", EnginePack.url("x86_64"))
    }
}
