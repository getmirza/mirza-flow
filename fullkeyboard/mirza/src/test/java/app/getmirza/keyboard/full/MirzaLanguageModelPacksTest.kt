package app.getmirza.keyboard.full

import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import android.content.Context
import java.io.File

/**
 * The next-word model as a content pack (keyboard/UPDATES.md, section 7; MIRZA_FORK.md): downloaded only after Persian
 * use, loaded from the pack at the next start, dropped by its speed gate after three slow answers (and not downloaded
 * again on that install), and a missing file keeps the word tables. Each start is a new [MirzaPackStore] and a reset
 * [MirzaPacks]. The packs and the loader run on a stand-in model ([fakeModel], [fakePieces], [MirzaNextWordLm.engine]),
 * so these tests need no model files; every pack here is newer than the built-in copy every build ships; the real-model golden tests are [MirzaLmPredictorTest] and [MirzaLmPiecesTest].
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaLanguageModelPacksTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var site: PackTestServer
    private lateinit var root: File
    private val now = 100L * 24 * 60 * 60 * 1000
    private val fast = MirzaNextWordLm.Speed(20, 5.0, 5.0, 5.0, 6.0)
    private val slow = MirzaNextWordLm.Speed(20, 40.0, 40.0, 50.0, 60.0)
    /** Passes the pack's own checks: an ONNX file starts with its version field (0x08), at least 16 bytes. */
    private val fakeModel = ByteArray(64) { if (it == 0) 0x08.toByte() else it.toByte() }
    private val fakePieces = "▁سلام\t-1.0\nخوبی\t-2.0\n".toByteArray(Charsets.UTF_8)
    private val fakeEngine = object : MirzaNextWordLm.Engine {
        override fun benchmark() = LongArray(20) { 5_000_000L }
        override fun predict(context: List<String>, prefix: String) = listOf("خوبی")
        override fun close() {}
    }
    private val oldEngine = MirzaNextWordLm.engine
    private val oldGate = MirzaNextWordLm.gate
    private val oldLookups = MirzaNextWordLm.lookups
    private val oldGateDelay = MirzaNextWordLm.gateDelayMs
    private val oldReport = MirzaNextWordLm.report
    private val oldHasEngine = MirzaNextWordLm.hasEngine
    private val events = ArrayList<Pair<String, Map<String, Any?>>>()
    /** The version every build ships in its assets (owner, 1 Dec 2026); a pack is downloaded only when newer. */
    private val B = MirzaPackKind.LANGUAGE_MODEL.builtin

    @Before
    fun setUp() {
        site = PackTestServer()
        root = File(context.filesDir, "lm-packs-test").apply { deleteRecursively() }
        MirzaNextWordLm.engine = { _, _ -> fakeEngine }
        MirzaNextWordLm.gateDelayMs = 0
        MirzaNextWordLm.gate = { fast }
        MirzaNextWordLm.lookups = { MirzaNextWordLm.Speed(100, 25.0, 24.0, 31.0, 40.0) }
        MirzaNextWordLm.report = { events += it }
        MirzaNextWordLm.hasEngine = { true }
        MirzaNextWordLm.allowed = true
        MirzaNextWordLm.words = null
    }

    @After
    fun tearDown() {
        site.close()
        MirzaNextWordLm.engine = oldEngine
        MirzaNextWordLm.gate = oldGate
        MirzaNextWordLm.lookups = oldLookups
        MirzaNextWordLm.gateDelayMs = oldGateDelay
        MirzaNextWordLm.report = oldReport
        MirzaNextWordLm.hasEngine = oldHasEngine
        MirzaNextWordLm.words = null
        MirzaPacks.resetForTests()
    }

    /** A new start of the app: a new store on the same files, and the keyboard's tables read once. */
    private fun start(): MirzaPackStore {
        MirzaPacks.resetForTests()
        val s = MirzaPackStore(root, MirzaPacks::valid, MirzaPacks::report, { now }, MirzaPacks::switchedOff, TestRemote.KEYS, { TestRemote.WHO })
        MirzaPacks.useForTests(context, s)
        MirzaPacks.installTables()
        return s
    }

    /** The keyboard was used in Persian, then the look downloads what the site lists. */
    private fun downloadAfterPersian() {
        val s = start()
        s.markUsed("persian")
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report) {}.syncPacks()
    }

    private fun publishModel(version: Int = B + 1) {
        site.publish(MirzaPackKind.LANGUAGE_MODEL, version, fakeModel)
        site.publish(MirzaPackKind.LANGUAGE_MODEL_PIECES, version, fakePieces)
    }

    /** One start of the keyboard's model loader; then the input view shows (the way back is confirmed). */
    private fun oneStart(gate: MirzaNextWordLm.Speed): MirzaPackStore {
        val s = start()
        MirzaNextWordLm.gate = { gate }
        MirzaNextWordLm.words = null
        MirzaNextWordLm.load(context)
        s.shown()
        return s
    }

    @Test
    fun `a first model downloaded while the keyboard runs is read at once, not only at the next start`() {
        // Owner, 15 Dec 2026: the model downloaded on the first run's models page works on the try screen.
        publishModel()
        val s = start()
        assertNull("no model in this start", MirzaPacks.modelInUse())
        s.markUsed("persian")
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report) {}.syncPacks()
        assertTrue("the downloaded pair comes into use now", s.activateFirstModel())
        assertNotNull("this process reads it", MirzaPacks.modelInUse())
        MirzaNextWordLm.words = null
        MirzaNextWordLm.load(context)
        assertNotNull("the model loads from it", MirzaNextWordLm.words)
        s.shown()
        assertNotNull("the next start keeps it", start().let { MirzaPacks.modelInUse() })
    }

    @Test
    fun `a model already in use is never switched under the keyboard`() {
        publishModel()
        downloadAfterPersian()
        val s = oneStart(fast)
        publishModel(B + 2)
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report) {}.syncPacks()
        assertFalse("a newer model waits for the next start", s.activateFirstModel())
        assertEquals("${B + 1}", MirzaPacks.modelInUse()!!.modelRef.substringBefore(':'))
    }

    @Test
    fun `no model is downloaded before the keyboard was used in Persian`() {
        publishModel()
        val s = start()
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report) {}.syncPacks()
        assertEquals("only the built-in copy", B, s.have(MirzaPackKind.LANGUAGE_MODEL))
    }

    @Test
    fun `downloaded after Persian use, the next start loads it and a fast phone keeps it`() {
        publishModel()
        downloadAfterPersian()
        val s = oneStart(fast)
        assertNotNull("the model in use is loaded", MirzaNextWordLm.words)
        assertEquals(B + 1, s.have(MirzaPackKind.LANGUAGE_MODEL))
        assertTrue("the file is kept", root.resolve("language_model").listFiles().orEmpty().isNotEmpty())
    }

    @Test
    fun `a slow phone drops the model at the third slow gate, not downloaded again, and the word tables stay`() {
        publishModel()
        downloadAfterPersian()
        oneStart(slow); assertNull(MirzaNextWordLm.words)
        oneStart(slow); assertNull(MirzaNextWordLm.words)
        val s = oneStart(slow)
        assertNull(MirzaNextWordLm.words)
        assertTrue("the kind is stopped for this install", s.slowStopped(MirzaPackKind.LANGUAGE_MODEL))
        assertEquals("the model file is gone", 0, root.resolve("language_model").listFiles().orEmpty().size)
        // A later look does not download it again.
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), start(), OkHttpClient(), 19, MirzaPacks::report) {}.syncPacks()
        assertEquals("only the built-in copy", B, start().have(MirzaPackKind.LANGUAGE_MODEL))
        // The word tables are read as before.
        var table = ""
        MirzaPacks.load(context, MirzaPackKind.NEXT_WORDS) { table = it }
        assertTrue("the built-in next-word table is read", table.isNotEmpty())
    }

    @Test
    fun `a missing model file keeps the word tables and loads no model`() {
        publishModel()
        downloadAfterPersian()
        root.resolve("language_model").listFiles().orEmpty().forEach { it.delete() }
        oneStart(fast)
        assertNull("no model without its file", MirzaNextWordLm.words)
        var table = ""
        MirzaPacks.load(context, MirzaPackKind.NEXT_WORDS) { table = it }
        assertTrue("the next-word table is read", table.isNotEmpty())
    }

    @Test
    fun `a model the speed gate stopped is not promoted from pending at a later start`() {
        publishModel(B + 1)
        downloadAfterPersian()
        val s = start()
        val inUse = s.inUse(MirzaPackKind.LANGUAGE_MODEL) // this process reads the first pack
        assertNotNull("the first pack is in use", inUse)
        publishModel(B + 2)
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report) {}.syncPacks()
        s.drop(MirzaPackKind.LANGUAGE_MODEL, inUse!!, "slow") // the second pack waits as pending meanwhile
        val next = start()
        assertNull("no model is in use while the speed gate stops it", next.inUse(MirzaPackKind.LANGUAGE_MODEL))
        assertNull("its pieces are not in use either", next.inUse(MirzaPackKind.LANGUAGE_MODEL_PIECES))
    }

    @Test
    fun `a model the speed gate stopped does not fall back to the confirmed one`() {
        publishModel(B + 1)
        downloadAfterPersian()
        oneStart(fast) // version 1 is confirmed: its input view showed
        publishModel(B + 2)
        downloadAfterPersian()
        // Version 2 is in use and not confirmed; the loader's three slow gates for it drop it, and the confirmed version 1
        // must not come back in its place.
        start()
        MirzaNextWordLm.gate = { slow }
        repeat(3) { MirzaNextWordLm.words = null; MirzaNextWordLm.load(context) }
        assertNull(MirzaNextWordLm.words)
        assertNull("the confirmed version 1 is not read either", start().inUse(MirzaPackKind.LANGUAGE_MODEL))
        assertNull(start().inUse(MirzaPackKind.LANGUAGE_MODEL_PIECES))
    }

    @Test
    fun `a model whose starts ended without an answer is refused, and its file is not read again`() {
        publishModel(B + 1)
        downloadAfterPersian()
        oneStart(fast) // version 1 is confirmed
        val ref = start().inUse(MirzaPackKind.LANGUAGE_MODEL)!!
        // Its file is broken: a start that read and hashed it first would call it damaged (not refused) instead.
        root.resolve("language_model").listFiles().orEmpty().forEach { it.writeBytes(ByteArray(64)) }
        // Two starts ended without an answer (the process died while the model loaded), as the loader counted them.
        context.getSharedPreferences("mirza_nextword_lm", Context.MODE_PRIVATE).edit()
            .putString("tried", "pack:$ref").putInt("tries", 2).commit()
        val s = start()
        MirzaNextWordLm.words = null
        MirzaNextWordLm.load(context)
        assertNull(MirzaNextWordLm.words)
        assertTrue("refused for good: ${s.refused(MirzaPackKind.LANGUAGE_MODEL)}", ref in s.refused(MirzaPackKind.LANGUAGE_MODEL))
        assertNull("not in use any more", start().inUse(MirzaPackKind.LANGUAGE_MODEL))
    }

    @Test
    fun `a model the phone ran out of memory for is dropped but not refused, so it can come back`() {
        publishModel(B + 1)
        downloadAfterPersian()
        MirzaNextWordLm.engine = { _, _ -> throw OutOfMemoryError("the test phone is short of memory") }
        val s = start()
        assertNotNull(s.inUse(MirzaPackKind.LANGUAGE_MODEL))
        runCatching { MirzaNextWordLm.load(context) }
        assertNull(MirzaNextWordLm.words)
        assertEquals("not the pack's fault: not refused", emptyList<String>(), start().refused(MirzaPackKind.LANGUAGE_MODEL))
        assertNull("dropped for this start", start().inUse(MirzaPackKind.LANGUAGE_MODEL))
        downloadAfterPersian()
        assertEquals("downloaded again", B + 1, start().have(MirzaPackKind.LANGUAGE_MODEL))
    }

    @Test
    fun `a model the engine cannot read is dropped and refused for good`() {
        publishModel(B + 1)
        downloadAfterPersian()
        MirzaNextWordLm.engine = { _, _ -> throw IllegalStateException("not an ONNX model") }
        val ref = start().inUse(MirzaPackKind.LANGUAGE_MODEL)!!
        runCatching { MirzaNextWordLm.load(context) }
        assertNull(MirzaNextWordLm.words)
        assertTrue("refused: ${start().refused(MirzaPackKind.LANGUAGE_MODEL)}", ref in start().refused(MirzaPackKind.LANGUAGE_MODEL))
    }

    @Test
    fun `a switch-off during the speed gate keeps the model off`() {
        publishModel(B + 1)
        downloadAfterPersian()
        start() // this start uses version 1
        MirzaNextWordLm.gate = { _ -> MirzaNextWordLm.unload(); fast } // the packs switch goes off in the gate's wait
        MirzaNextWordLm.load(context)
        assertNull("the model came back after its switch-off", MirzaNextWordLm.words)
    }

    @Test
    fun `the speed gate's result is reported once, as numbers and the kind's name only`() {
        publishModel(B + 1)
        downloadAfterPersian()
        oneStart(slow)
        val gate = events.filter { it.first == "full_lm_speed_gate" }
        assertEquals("one report: $events", 1, gate.size)
        assertEquals(mapOf("kind" to "language_model", "result" to "slow", "p50_ms" to 40.0, "p95_ms" to 50.0, "max_ms" to 60.0,
            "slow_count" to 1, "abi" to android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()), gate.single().second)
    }

    @Test
    fun `an exhausted count of unanswered starts is reported once`() {
        publishModel(B + 1)
        downloadAfterPersian()
        oneStart(fast)
        val ref = start().inUse(MirzaPackKind.LANGUAGE_MODEL)!!
        context.getSharedPreferences("mirza_nextword_lm", Context.MODE_PRIVATE).edit()
            .putString("tried", "pack:$ref").putInt("tries", 2).commit()
        events.clear()
        MirzaNextWordLm.load(context)
        assertEquals(listOf(mapOf("kind" to "language_model", "tries" to 2)), events.filter { it.first == "full_lm_tries_exhausted" }.map { it.second })
    }

    @Test
    fun `a model the phone ran out of memory for three times is refused, so it is not downloaded in a loop`() {
        publishModel(B + 1)
        downloadAfterPersian()
        oneStart(fast) // version 1 is in use and confirmed (no unconfirmed-start rollback in the way)
        val ref = start().inUse(MirzaPackKind.LANGUAGE_MODEL)!!
        // Each cycle: the model is downloaded again, in use at the start, and the phone runs out of memory with it.
        fun memoryDrop() {
            downloadAfterPersian()
            val s = start()
            s.inUse(MirzaPackKind.LANGUAGE_MODEL)
            s.drop(MirzaPackKind.LANGUAGE_MODEL, ref, "memory")
        }
        memoryDrop()
        memoryDrop()
        assertEquals("two memory drops: still downloadable", emptyList<String>(), start().refused(MirzaPackKind.LANGUAGE_MODEL))
        memoryDrop()
        assertTrue("three memory drops: refused", ref in start().refused(MirzaPackKind.LANGUAGE_MODEL))
    }

    private val lmPrefs get() = context.getSharedPreferences("mirza_nextword_lm", Context.MODE_PRIVATE)

    @Test
    fun `an exhausted count of unanswered starts is reported once per install, not at every start`() {
        publishModel(B + 1)
        downloadAfterPersian()
        oneStart(fast)
        val ref = start().inUse(MirzaPackKind.LANGUAGE_MODEL)!!
        lmPrefs.edit().putString("tried", "pack:$ref").putInt("tries", 2).commit()
        events.clear()
        repeat(3) { MirzaNextWordLm.words = null; MirzaNextWordLm.load(context) }
        assertEquals(1, events.count { it.first == "full_lm_tries_exhausted" })
    }

    @Test
    fun `a start whose engine throws resets the count of unanswered starts`() {
        publishModel(B + 1)
        downloadAfterPersian()
        MirzaNextWordLm.engine = { _, _ -> throw OutOfMemoryError("the test phone is short of memory") }
        start()
        runCatching { MirzaNextWordLm.load(context) }
        assertEquals("a start that ended with an answer (an error) is not an unanswered one", 0, lmPrefs.getInt("tries", -1))
    }

    @Test
    fun `a phone without the engine reads no model file, counts no start and says so once per install`() {
        publishModel(B + 1)
        downloadAfterPersian()
        var opened = 0
        MirzaNextWordLm.engine = { _, _ -> opened++; fakeEngine }
        MirzaNextWordLm.hasEngine = { false }
        repeat(3) { start(); MirzaNextWordLm.words = null; MirzaNextWordLm.load(context) }
        assertNull(MirzaNextWordLm.words)
        assertEquals("the engine is never asked", 0, opened)
        assertEquals("no start is counted (no file was read)", -1, lmPrefs.getInt("tries", -1))
        assertEquals("said once: $events", 1, events.count { it.first == "full_lm_no_engine" })
    }

    @Test
    fun `a lone half of the model waits for its partner, it is not rolled back or refused`() {
        site.publish(MirzaPackKind.LANGUAGE_MODEL_PIECES, B + 1, fakePieces)
        downloadAfterPersian()
        repeat(MirzaPackPolicy.MAX_ATTEMPTS + 2) { oneStart(fast) }
        val s = start()
        assertEquals("the pieces wait", B + 1, s.have(MirzaPackKind.LANGUAGE_MODEL_PIECES))
        assertEquals("not refused", emptyList<String>(), s.refused(MirzaPackKind.LANGUAGE_MODEL_PIECES))
        assertNull("no pair yet: the built-in pair is used", MirzaPacks.modelInUse())
        site.publish(MirzaPackKind.LANGUAGE_MODEL, B + 1, fakeModel)
        downloadAfterPersian()
        start()
        assertNotNull("the pair is complete and used", MirzaPacks.modelInUse())
    }

    @Test
    fun `a model and pieces of different versions are never used together`() {
        site.publish(MirzaPackKind.LANGUAGE_MODEL, B + 2, fakeModel)
        site.publish(MirzaPackKind.LANGUAGE_MODEL_PIECES, B + 1, fakePieces)
        downloadAfterPersian()
        repeat(MirzaPackPolicy.MAX_ATTEMPTS + 2) { oneStart(fast) }
        val s = start()
        assertNull("mixed versions: the built-in pair is used", MirzaPacks.modelInUse())
        assertEquals("neither half is refused", emptyList<String>(), s.refused(MirzaPackKind.LANGUAGE_MODEL) + s.refused(MirzaPackKind.LANGUAGE_MODEL_PIECES))
    }

    @Test
    fun `the model's real answer times on this phone are reported once per start, as numbers only`() {
        publishModel(B + 1)
        downloadAfterPersian()
        oneStart(fast)
        events.clear()
        repeat(120) { MirzaNextWordLm.words!!.words(listOf("سلام"), "") }
        val speed = events.filter { it.first == "full_lm_speed" }
        assertEquals("one report: $events", 1, speed.size)
        assertEquals(setOf("runs", "p50_ms", "p95_ms", "max_ms", "abi", "gate_lookup_p50_ms", "gate_lookup_p95_ms", "gate_lookup_max_ms"), speed.single().second.keys)
        assertEquals(MirzaNextWordLm.SPEED_RUNS, speed.single().second["runs"])
    }

    @Test
    fun `slow whole answers do not switch the model off - only the per-run gate decides, and they go to full_lm_speed`() {
        // Owner's decision (10 Dec 2026): the gate's whole-answer measure is telemetry beside the real answers' times.
        publishModel(B + 1)
        downloadAfterPersian()
        oneStart(fast) // per-run p95 5 ms; whole answers p95 31 ms (setUp)
        assertNotNull("the model stays on", MirzaNextWordLm.words)
        val gate = events.single { it.first == "full_lm_speed_gate" }.second
        assertEquals("on", gate["result"])
        assertEquals("the gate event is as before", setOf("kind", "result", "p50_ms", "p95_ms", "max_ms", "slow_count", "abi"), gate.keys)
        events.clear()
        repeat(MirzaNextWordLm.SPEED_RUNS) { MirzaNextWordLm.words!!.words(listOf("سلام"), "") }
        val speed = events.single { it.first == "full_lm_speed" }.second
        assertEquals(31.0, speed["gate_lookup_p95_ms"])
        assertEquals(24.0, speed["gate_lookup_p50_ms"])
    }

    @Test
    fun `fast whole answers do not keep a model whose single runs are slow`() {
        MirzaNextWordLm.lookups = { MirzaNextWordLm.Speed(100, 5.0, 5.0, 6.0, 7.0) }
        publishModel(B + 1)
        downloadAfterPersian()
        oneStart(slow)
        assertNull(MirzaNextWordLm.words)
        assertEquals("slow", events.single { it.first == "full_lm_speed_gate" }.second["result"])
    }
}
