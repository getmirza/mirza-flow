package app.getmirza.qalam

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner, 2 Dec: a downloaded offline model goes to another phone as one file, so that phone needs no download. The
 * receiving side checks every part against the hashes pinned in the app before anything is installed, refuses a pack
 * for another phone type, and works with no network (these tests have none: they only read and write folders).
 */
class OfflinePackShareTest {
    private val root = Files.createTempDirectory("packshare").toFile()

    @After fun tearDown() { root.deleteRecursively() }

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private val modelBytes = mapOf("tokens.txt" to "a\nb\n".toByteArray(), "model.onnx" to ByteArray(4096) { (it % 251).toByte() })
    private val jar = "dex".toByteArray()
    private val lib = ByteArray(2048) { (it % 13).toByte() }

    private val spec = OfflineModelSpec(
        id = "test-model", language = "fa", runtime = ModelRuntime.NEMO_CTC, label = { "" }, note = { "" }, dir = "models/test",
        files = modelBytes.map { (n, b) -> ModelFile(n, b.size.toLong(), sha(b), emptyList()) },
        peakRamMb = 10, license = "Apache-2.0",
    )
    private val pins = OfflinePackShare.Pins(
        engineVersion = "2.0.1",
        engineFiles = mapOf("arm64-v8a" to mapOf("engine.jar" to sha(jar), "libsherpa-onnx-jni.so" to sha(lib))),
        models = listOf(spec),
    )

    /** A phone that has the engine and the model. */
    private fun sender(): Pair<File, File> {
        val engine = File(root, "send/engine").apply { mkdirs() }
        File(engine, "engine.jar").writeBytes(jar)
        File(engine, "libsherpa-onnx-jni.so").writeBytes(lib)
        val model = File(root, "send/model").apply { mkdirs() }
        modelBytes.forEach { (n, b) -> File(model, n).writeBytes(b) }
        return engine to model
    }

    private fun built(): File {
        val (engine, model) = sender()
        return OfflinePackShare.build(engine, model, spec, "arm64-v8a", "2.0.1", File(root, "out"))
    }

    private val engineTo = File(root, "recv/engine")
    private val modelTo = File(root, "recv/model")

    private fun import(zip: File, phoneAbi: String = "arm64-v8a") =
        OfflinePackShare.import(zip, phoneAbi, pins, File(root, "recv/tmp"), engineTo, modelTo = { modelTo })

    @Test
    fun `a good pack installs the engine and the model`() {
        val zip = built()
        assertEquals("mirza-offline-test-model-2.0.1-arm64-v8a.zip", zip.name)
        val r = import(zip)
        assertEquals(OfflinePackShare.Result.OK, r.result)
        assertEquals(spec.id, r.model?.id)
        assertTrue(File(engineTo, "engine.jar").readBytes().contentEquals(jar))
        assertTrue(File(modelTo, "model.onnx").readBytes().contentEquals(modelBytes["model.onnx"]))
        assertTrue("the licence notice goes along", ZipFile(zip).use { it.getEntry("NOTICE.txt") != null })
    }

    @Test
    fun `a tampered pack is refused and nothing is installed`() {
        val good = built()
        val bad = File(root, "bad.zip")
        ZipFile(good).use { z ->
            ZipOutputStream(bad.outputStream()).use { out ->
                for (e in z.entries()) {
                    out.putNextEntry(ZipEntry(e.name))
                    val b = z.getInputStream(e).readBytes()
                    if (e.name == "model/model.onnx") b[100] = (b[100] + 1).toByte()
                    out.write(b)
                    out.closeEntry()
                }
            }
        }
        val r = import(bad)
        assertEquals(OfflinePackShare.Result.BAD_CHECKSUM, r.result)
        assertFalse(File(engineTo, "engine.jar").exists())
        assertFalse(File(modelTo, "model.onnx").exists())
    }

    @Test
    fun `a pack for another phone type is refused`() {
        val r = import(built(), phoneAbi = "x86_64")
        assertEquals(OfflinePackShare.Result.WRONG_ABI, r.result)
        assertFalse(File(modelTo, "model.onnx").exists())
    }

    @Test
    fun `a file that is not a pack is refused`() {
        val junk = File(root, "junk.zip").apply { writeText("hello") }
        assertEquals(OfflinePackShare.Result.NOT_A_PACK, import(junk).result)
    }

    @Test
    fun `a model whose licence does not allow sharing is not shared`() {
        assertTrue(OfflinePackShare.mayShare(spec))
        assertFalse(OfflinePackShare.mayShare(spec.copy(license = "NGC terms of use")))
        assertTrue(OfflinePackShare.mayShare(spec.copy(license = "CC-BY-4.0")))
    }

    @Test
    fun `the app's own pins cover every engine type and every shareable model`() {
        val app = OfflinePackShare.appPins()
        assertEquals(setOf("arm64-v8a", "armeabi-v7a", "x86_64"), app.engineFiles.keys)
        assertTrue(app.models.isNotEmpty())
        assertFalse("NGC model never shared", app.models.any { !OfflinePackShare.mayShare(it) && OfflinePackShare.shareable(it.id) })
    }
}
