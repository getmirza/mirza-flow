package app.getmirza.qalam

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject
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
        engineFiles = mapOf("arm64-v8a" to mapOf(
            "engine.jar" to OfflinePackShare.Pin(sha(jar), jar.size.toLong()),
            "libsherpa-onnx-jni.so" to OfflinePackShare.Pin(sha(lib), lib.size.toLong()),
        )),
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

    /** Checked, then installed as when the person taps «نصب» on the confirmation. */
    private fun import(zip: File, phoneAbi: String = "arm64-v8a"): OfflinePackShare.Imported {
        val v = OfflinePackShare.verify(zip, phoneAbi, pins, File(root, "recv/tmp"))
        return if (v.result != OfflinePackShare.Result.OK) v else OfflinePackShare.install(v, engineTo, modelTo = { modelTo })
    }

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
        assertTrue("every engine part has its size", app.engineFiles.values.all { m -> m.values.all { it.bytes > 0 } })
        assertTrue(app.models.isNotEmpty())
        assertFalse("NGC model never shared", app.models.any { !OfflinePackShare.mayShare(it) && OfflinePackShare.shareable(it.id) })
    }

    // ---- Security review of alpha64: sizes, names, duplicates, atomic install ----

    private val manifest = JSONObject().put("format", 1).put("model", "test-model").put("engine", "2.0.1").put("abi", "arm64-v8a").toString()

    /** A pack written by hand: [entries] in order (name to bytes), as an attacker would. */
    private fun pack(name: String, entries: List<Pair<String, ByteArray>>): File {
        val f = File(root, name)
        ZipOutputStream(f.outputStream()).use { z ->
            for ((n, b) in entries) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
        }
        return f
    }

    private fun goodEntries() = listOf(OfflinePackShare.MANIFEST to manifest.toByteArray(), OfflinePackShare.NOTICE to "n".toByteArray(),
        "engine/engine.jar" to jar, "engine/libsherpa-onnx-jni.so" to lib) + modelBytes.map { "model/${it.key}" to it.value }

    @Test
    fun `a deflate bomb is refused with little written to disk`() {
        // 200 MB of zeros under a pinned name: compresses to about 200 KB.
        val bomb = File(root, "bomb.zip")
        ZipOutputStream(bomb.outputStream()).use { z ->
            for ((n, b) in goodEntries().filter { it.first != "model/model.onnx" }) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            z.putNextEntry(ZipEntry("model/model.onnx"))
            val zeros = ByteArray(1 shl 20)
            repeat(200) { z.write(zeros) }
            z.closeEntry()
        }
        val work = File(root, "recv/tmp")
        var peak = 0L
        val r = OfflinePackShare.verify(bomb, "arm64-v8a", pins, work, onWrite = { peak = maxOf(peak, it) })
        assertEquals(OfflinePackShare.Result.BAD_CHECKSUM, r.result)
        assertTrue("at most the pinned size plus one read is written: $peak", peak <= 4096 + 65_536)
        assertFalse(File(modelTo, "model.onnx").exists())
    }

    @Test
    fun `a part of the wrong size is refused`() {
        val e = goodEntries().map { if (it.first == "engine/engine.jar") it.first to (jar + 0) else it }
        assertEquals(OfflinePackShare.Result.BAD_CHECKSUM, import(pack("size.zip", e)).result)
    }

    @Test
    fun `a duplicate entry is refused`() {
        val e = goodEntries() + ("model/tokens.txt" to "x".toByteArray())
        val f = File(root, "dup.zip")
        // java.util.zip refuses to write a duplicate name; write the second one under a near name and patch the bytes.
        ZipOutputStream(f.outputStream()).use { z -> for ((n, b) in e.dropLast(1)) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
            z.putNextEntry(ZipEntry("model/tokens.tx_")); z.write("x".toByteArray()); z.closeEntry() }
        val bytes = f.readBytes()
        val needle = "model/tokens.tx_".toByteArray()
        var i = 0
        while (true) {
            i = indexOf(bytes, needle, i); if (i < 0) break
            bytes[i + needle.size - 1] = 't'.code.toByte(); i++
        }
        f.writeBytes(bytes)
        assertEquals(OfflinePackShare.Result.NOT_A_PACK, import(f).result)
    }

    private fun indexOf(h: ByteArray, n: ByteArray, from: Int): Int {
        outer@ for (i in from..h.size - n.size) { for (j in n.indices) if (h[i + j] != n[j]) continue@outer; return i }
        return -1
    }

    @Test
    fun `an entry that is not pinned is refused`() {
        assertEquals(OfflinePackShare.Result.NOT_A_PACK, import(pack("extra.zip", goodEntries() + ("model/extra.bin" to ByteArray(8)))).result)
    }

    @Test
    fun `zip-slip names are refused`() {
        for (n in listOf("../evil", "model/../../evil", "/abs/evil", "model\\..\\evil")) {
            assertEquals(n, OfflinePackShare.Result.NOT_A_PACK, import(pack("slip.zip", goodEntries() + (n to ByteArray(4)))).result)
        }
        assertFalse(File(root, "evil").exists())
    }

    @Test
    fun `too many entries are refused`() {
        val e = goodEntries() + (1..200).map { "pad/$it" to ByteArray(1) }
        assertEquals(OfflinePackShare.Result.NOT_A_PACK, import(pack("many.zip", e)).result)
    }

    @Test
    fun `a big manifest is refused`() {
        val big = JSONObject(manifest).put("pad", "x".repeat(100_000)).toString()
        val e = listOf(OfflinePackShare.MANIFEST to big.toByteArray()) + goodEntries().drop(1)
        assertEquals(OfflinePackShare.Result.NOT_A_PACK, import(pack("bigman.zip", e)).result)
    }

    @Test
    fun `a pack with a model that may not be shared is refused`() {
        val ngc = spec.copy(id = "ngc-model", license = "NGC terms of use")
        val p = pins.copy(models = pins.models + ngc)
        val m = JSONObject(manifest).put("model", "ngc-model").toString()
        val f = pack("ngc.zip", listOf(OfflinePackShare.MANIFEST to m.toByteArray()) + goodEntries().drop(1))
        assertEquals(OfflinePackShare.Result.NOT_A_PACK, OfflinePackShare.verify(f, "arm64-v8a", p, File(root, "recv/tmp")).result)
    }

    @Test
    fun `a failure midway keeps the old install working`() {
        // An old install of the same model and engine is in place.
        assertEquals(OfflinePackShare.Result.OK, import(built()).result)
        val oldModel = File(modelTo, "model.onnx").readBytes()
        val oldLib = File(engineTo, "libsherpa-onnx-jni.so").readBytes()
        // The move into place fails after the engine went in: nothing of the new one stays, the old one still works.
        val v = OfflinePackShare.verify(built(), "arm64-v8a", pins, File(root, "recv/tmp"))
        val r = OfflinePackShare.install(v, engineTo, modelTo = { modelTo },
            beforeMove = { step -> if (step == "model") throw java.io.IOException("disk full") })
        assertEquals(OfflinePackShare.Result.IO_ERROR, r.result)
        assertTrue(File(modelTo, "model.onnx").readBytes().contentEquals(oldModel))
        assertTrue(File(engineTo, "libsherpa-onnx-jni.so").readBytes().contentEquals(oldLib))
        assertTrue(modelBytes.keys.all { File(modelTo, it).isFile })
        assertFalse("the work folder is gone", File(root, "recv/tmp").exists())
    }

    // ---- Re-check of alpha65 ----

    // Finding 4: the activity is exported; checking installs nothing. Only install() (the person's «نصب») does.
    @Test
    fun `checking a pack installs nothing until it is installed`() {
        val v = OfflinePackShare.verify(built(), "arm64-v8a", pins, File(root, "recv/tmp"))
        assertEquals(OfflinePackShare.Result.OK, v.result)
        assertEquals(spec.id, v.model?.id)
        assertFalse(File(engineTo, "engine.jar").exists())
        assertFalse(File(modelTo, "model.onnx").exists())
        OfflinePackShare.discard(v)
        assertFalse("a cancelled check leaves nothing behind", File(root, "recv/tmp").exists())
    }

    // Finding 1: the phone died between moving the old folder aside and moving the new one in.
    @Test
    fun `a folder left aside by a stopped install is put back, or dropped when the new one is in place`() {
        val target = File(root, "inst/models/m").apply { mkdirs(); File(this, "a").writeText("new") }
        val aside = File(root, "inst/models/m.old").apply { mkdirs(); File(this, "a").writeText("old") }
        OfflinePackShare.recover(listOf(target))
        assertFalse("both there: the aside copy goes", aside.exists())
        assertEquals("new", File(target, "a").readText())
        target.deleteRecursively()
        File(root, "inst/models/m.old").apply { mkdirs(); File(this, "a").writeText("old") }
        OfflinePackShare.recover(listOf(target))
        assertEquals("only the aside copy: it comes back", "old", File(target, "a").readText())
        assertFalse(File(root, "inst/models/m.old").exists())
    }

    // Finding 2: the entry count from the end of the file, before opening it as a zip.
    @Test
    fun `a file announcing too many entries is refused before it is opened`() {
        val f = pack("count.zip", goodEntries())
        val b = f.readBytes()
        val eocd = (b.size - 22 downTo 0).first { b[it] == 0x50.toByte() && b[it + 1] == 0x4b.toByte() && b[it + 2] == 5.toByte() && b[it + 3] == 6.toByte() }
        b[eocd + 10] = 0xFF.toByte(); b[eocd + 11] = 0xFF.toByte() // total entries 65535
        f.writeBytes(b)
        assertEquals(OfflinePackShare.Result.NOT_A_PACK, OfflinePackShare.verify(f, "arm64-v8a", pins, File(root, "recv/tmp")).result)
        assertEquals(65535, OfflinePackShare.announcedEntries(f))
    }

    @Test
    fun `the biggest pack size comes from the pins`() {
        val most = OfflinePackShare.maxPackBytes(pins)
        assertEquals(lib.size + jar.size + modelBytes.values.sumOf { it.size } + 2 * 64 * 1024 + OfflinePackShare.MARGIN_BYTES, most)
        val app = OfflinePackShare.maxPackBytes(OfflinePackShare.appPins())
        assertTrue("about 220 MB, not 900: $app", app in 150_000_000L..260_000_000L)
    }

    // Finding 5: a model the app no longer offers is never selected by an import.
    @Test
    fun `a model the app does not offer is refused`() {
        val legacy = spec.copy(id = "legacy", offered = false)
        val p = pins.copy(models = pins.models + legacy)
        val m = JSONObject(manifest).put("model", "legacy").toString()
        val f = pack("legacy.zip", listOf(OfflinePackShare.MANIFEST to m.toByteArray()) + goodEntries().drop(1))
        assertEquals(OfflinePackShare.Result.NOT_A_PACK, OfflinePackShare.verify(f, "arm64-v8a", p, File(root, "recv/tmp")).result)
        assertFalse(OfflinePackShare.appPins().models.any { !it.offered })
    }

    // Finding 6: an unknown file is "not a pack" whatever phone type it names; a full disk has its own answer.
    @Test
    fun `names are checked before the phone type, and a full disk is no bad file`() {
        val m = JSONObject(manifest).put("abi", "x86_64").toString()
        val f = pack("unknown.zip", listOf(OfflinePackShare.MANIFEST to m.toByteArray()) + goodEntries().drop(1) + ("model/extra.bin" to ByteArray(8)))
        assertEquals(OfflinePackShare.Result.NOT_A_PACK, OfflinePackShare.verify(f, "arm64-v8a", pins, File(root, "recv/tmp")).result)
        val noRoom = OfflinePackShare.verify(built(), "arm64-v8a", pins, File(root, "recv/tmp"), onWrite = { throw java.io.IOException("ENOSPC") })
        assertEquals(OfflinePackShare.Result.IO_ERROR, noRoom.result)
    }

    // Coordinator, 2 Dec: one size for a pack everywhere, the file the person sends or receives; the installed size
    // only as a second clause. Measured: the light model with the x86_64 engine made a 42,921,218-byte file.
    @Test
    fun `the size shown is the file's, the same on the share button and the confirmation`() {
        val light = OfflineModels.all.first { it.id == "shenava-stream-32m" }
        val file = OfflinePackShare.packBytes(light, "x86_64")
        assertTrue("near the real 42.9 MB file: $file", file in 42_800_000L..43_100_000L)
        assertEquals("۴۳ مگابایت، پس از نصب ۷۱", OfflinePackShare.sizeText(light, "x86_64"))
        // Every model that is shared has its file size.
        for (m in OfflinePackShare.appPins().models) assertTrue(m.id, OfflinePackShare.packBytes(m, "arm64-v8a") > 0)
    }
}
