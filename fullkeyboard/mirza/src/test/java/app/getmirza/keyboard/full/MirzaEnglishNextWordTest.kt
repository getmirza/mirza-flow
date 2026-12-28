package app.getmirza.keyboard.full

import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import java.io.File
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

/**
 * The English next-word model (owner, 21 Dec 2026: «برای انگلیسی هم می‌خوایمش»): a pack of its own that is downloaded,
 * never in the APK; asked only while the English keys are up and its model is on the phone, in an ordinary text field
 * that is not private; and the Persian model is asked as before. A stand-in plays the model ([MirzaNextWordLm.engine],
 * [MirzaNextWordLm.Model.words]); the real file's answers are checked by [MirzaLmLanguageTest].
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaEnglishNextWordTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val en = MirzaLmLanguage.ENGLISH
    private val kb = KeyboardHarness()
    private var started = false
    private val askedEnglish = mutableListOf<Pair<List<String>, String>>()
    private val askedPersian = mutableListOf<Pair<List<String>, String>>()
    private val waiting = ArrayDeque<Runnable>()
    private lateinit var site: PackTestServer
    private lateinit var root: File
    private val fast = MirzaNextWordLm.Speed(20, 5.0, 5.0, 5.0, 6.0)
    private val fakeModel = ByteArray(64) { if (it == 0) 0x08.toByte() else it.toByte() }
    private val fakePieces = "▁hello\t-1\n▁don't\t-2\n".toByteArray(Charsets.UTF_8)
    private val fakeEngine = object : MirzaNextWordLm.Engine {
        override fun benchmark() = LongArray(20) { 5_000_000L }
        override fun predict(context: List<String>, prefix: String) = listOf("world")
        override fun close() {}
    }
    private val events = ArrayList<Pair<String, Map<String, Any?>>>()
    private val oldWorker = MirzaNextWordLm.worker
    private val oldEngine = MirzaNextWordLm.engine
    private val oldGate = MirzaNextWordLm.gate
    private val oldGateDelay = MirzaNextWordLm.gateDelayMs
    private val oldReport = MirzaNextWordLm.report
    private val oldHasEngine = MirzaNextWordLm.hasEngine
    private val oldAllowed = MirzaNextWordLm.allowed

    @Before
    fun setUp() {
        site = PackTestServer()
        root = File(context.filesDir, "lm-en-packs-test").apply { deleteRecursively() }
        context.getSharedPreferences(en.prefs, Context.MODE_PRIVATE).edit().clear().commit()
        MirzaNextWordLm.engine = { _, _ -> fakeEngine }
        MirzaNextWordLm.gateDelayMs = 0
        MirzaNextWordLm.gate = { fast }
        MirzaNextWordLm.report = { events += it }
        MirzaNextWordLm.hasEngine = { true }
        // As under the tests' app: the service starts no loader of its own; a test loads a model itself.
        MirzaNextWordLm.allowed = false
        MirzaNextWordLm.words = null
        MirzaNextWordLm.english.unload()
    }

    @After
    fun tearDown() {
        site.close()
        MirzaNextWordLm.worker = oldWorker
        MirzaNextWordLm.engine = oldEngine
        MirzaNextWordLm.gate = oldGate
        MirzaNextWordLm.gateDelayMs = oldGateDelay
        MirzaNextWordLm.report = oldReport
        MirzaNextWordLm.hasEngine = oldHasEngine
        MirzaNextWordLm.allowed = oldAllowed
        MirzaNextWordLm.words = null
        MirzaNextWordLm.unload()
        MirzaNextWordLm.english.unload()
        MirzaPacks.resetForTests()
        if (started) kb.stop()
    }

    // ---- The keys: which model is asked ------------------------------------------------------------------------

    /** The keyboard with a stand-in for each model; [english] null: the English model is not on the phone. */
    private fun keyboard(english: ((List<String>, String) -> List<String>)?, persian: (List<String>, String) -> List<String> = { _, _ -> listOf("خوبی") }) {
        MirzaNextWordLm.worker = java.util.concurrent.Executor { waiting += it }
        MirzaNextWordLm.words = MirzaNextWordLm.Words { c, p -> askedPersian += c to p; persian(c, p) }
        MirzaNextWordLm.english.words = english?.let { model -> MirzaNextWordLm.Words { c, p -> askedEnglish += c to p; model(c, p) } }
        started = true
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) } // the first open is voice
        kb.reopen()
    }

    private fun englishKeys() = kb.press(KeyCodes.MODE_ALPHABET)

    private fun answer() {
        while (waiting.isNotEmpty()) waiting.removeFirst().run()
        kb.idle()
    }

    @Test
    fun `on the English keys the English model's words come after a word and while one is typed`() {
        keyboard({ _, prefix -> listOf("world", "wonderful", "i").filter { it.startsWith(prefix) } })
        englishKeys()
        kb.type("hello")
        kb.space()
        answer()
        assertEquals(listOf("hello") to "", askedEnglish.last())
        val strip = kb.service.strip()
        assertTrue("the model's words take the first places: $strip", strip.take(2) == listOf("world", "wonderful"))
        assertTrue("«i» is written with its capital: $strip", "I" in strip && "i" !in strip)
        kb.type("wo")
        answer()
        assertEquals(listOf("hello") to "wo", askedEnglish.last())
        assertEquals("the typed word stays first", "wo", kb.service.strip().first())
        assertTrue("the model's word is offered: ${kb.service.strip()}", "world" in kb.service.strip())
        assertTrue("the Persian model is not asked on the English keys: $askedPersian", askedPersian.isEmpty())
    }

    @Test
    fun `the Persian keys ask the Persian model only, and the English keys ask nothing without the English model`() {
        keyboard({ _, _ -> listOf("world") })
        kb.type("سلام")
        kb.space()
        answer()
        assertEquals(listOf("سلام") to "", askedPersian.last())
        assertTrue("the Persian model's word is on the strip: ${kb.service.strip()}", "خوبی" in kb.service.strip())
        assertTrue("the English model is not asked on the Persian keys: $askedEnglish", askedEnglish.isEmpty())

        // Not downloaded: the English keys keep the tables alone, and the Persian model is not asked in its place.
        MirzaNextWordLm.english.unload()
        askedPersian.clear()
        englishKeys()
        kb.type("hello"); kb.space(); kb.type("w")
        answer()
        assertTrue("asked: $askedEnglish $askedPersian", askedEnglish.isEmpty() && askedPersian.isEmpty())
        assertTrue("shown: ${kb.service.strip()}", "world" !in kb.service.strip() && "خوبی" !in kb.service.strip())
    }

    @Test
    fun `space writes on the English keys what it wrote without the model`() {
        fun typed(): String {
            englishKeys()
            kb.type("hello"); kb.space(); answer(); kb.type("wo"); answer(); kb.space(); answer()
            return kb.field.value
        }
        keyboard({ _, prefix -> listOf("world", "wonderful").filter { it.startsWith(prefix) } })
        val withModel = typed()
        assertTrue("the model was asked", askedEnglish.isNotEmpty())
        keyboard(null)
        assertEquals(typed(), withModel)
    }

    @Test
    fun `a private field and a password field ask the English model nothing`() {
        keyboard({ _, _ -> listOf("world") })
        englishKeys()
        kb.service.privateMode(true)
        kb.type("hello"); kb.space(); kb.type("w")
        answer()
        kb.service.privateMode(false)
        kb.open(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        kb.type("hello"); kb.space(); kb.type("w")
        answer()
        assertTrue("asked: $askedEnglish", askedEnglish.isEmpty())
        assertTrue("shown: ${kb.service.strip()}", "world" !in kb.service.strip())
    }

    @Test
    fun `an offensive word of the English model is never offered`() {
        keyboard({ _, _ -> listOf("fucking", "world") })
        englishKeys()
        kb.type("hello")
        kb.space()
        answer()
        val strip = kb.service.strip()
        assertTrue("$strip", "world" in strip && strip.none { it.equals("fucking", ignoreCase = true) })
    }

    @Test
    fun `an answer asked before the English model was switched off is not shown`() {
        keyboard({ _, _ -> listOf("world") })
        englishKeys()
        kb.type("hello")
        kb.space()
        MirzaNextWordLm.english.unload() // its pack was taken back while the question waits on the worker
        answer()
        assertTrue("the switched-off model is not asked: $askedEnglish", askedEnglish.isEmpty())
        assertTrue("nothing of it is shown: ${kb.service.strip()}", "world" !in kb.service.strip())
        assertNotNull("the Persian model stays", MirzaNextWordLm.ready())
    }

    // ---- The pack: its own download, off until it is on the phone ---------------------------------------------

    /** A new start of the app: a new store on the same files. */
    private fun start(): MirzaPackStore {
        MirzaPacks.resetForTests()
        val s = MirzaPackStore(root, MirzaPacks::valid, MirzaPacks::report, { 100L * 24 * 60 * 60 * 1000 }, MirzaPacks::switchedOff, TestRemote.KEYS, { TestRemote.WHO })
        MirzaPacks.useForTests(context, s)
        s.boot() // this start's packs are fixed now; the word tables are not read, so the other tests find them as they expect
        return s
    }

    private fun sync(s: MirzaPackStore) = MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report) {}.syncPacks()

    private fun publish(language: MirzaLmLanguage, version: Int = 1) {
        site.publish(language.model, version, fakeModel)
        site.publish(language.pieces, version, fakePieces)
    }

    @Test
    fun `the English model is a pack of its own with the same limits as the Persian one, and is in no build`() {
        assertEquals("language_model_en", en.model.id)
        assertEquals("language_model_en_pieces", en.pieces.id)
        for ((mine, persian) in listOf(en.model to MirzaPackKind.LANGUAGE_MODEL, en.pieces to MirzaPackKind.LANGUAGE_MODEL_PIECES)) {
            assertEquals("no built-in copy", "" to 0, mine.asset to mine.builtin)
            assertTrue(mine.readable)
            assertEquals(listOf(persian.maxBytes, persian.maxRows.toLong(), persian.maxWords.toLong()), listOf(mine.maxBytes, mine.maxRows.toLong(), mine.maxWords.toLong()))
            assertEquals(mine, MirzaPackKind.of(mine.id))
        }
        assertTrue("an ONNX file", MirzaPacks.valid(en.model, fakeModel))
        assertFalse("not an ONNX file", MirzaPacks.valid(en.model, ByteArray(64)))
        // The real pieces file (16,000 lines, 281 KB) passes the pack's own checks; a broken one does not.
        assertTrue(MirzaPacks.valid(en.pieces, javaClass.getResource("/nextword_lm_en_pieces.tsv")!!.readBytes()))
        assertFalse(MirzaPacks.valid(en.pieces, "▁hello\tnot a number\n".toByteArray()))
        // The real model fits the kind's limit, and no model file is in the app's assets (debug or release).
        assertTrue("13,039,175 bytes fit", 13_039_175L <= en.model.maxBytes && 13_039_175L <= MirzaPackPolicy.MAX_PACK_BYTES)
        for (dir in listOf("src/main/assets", "src/debug/assets")) {
            val names = File(dir).list().orEmpty().filter { it.endsWith(".onnx") }
            assertTrue("$dir: $names", names.all { it == MirzaNextWordLm.MODEL } && (dir != "src/main/assets" || names.isEmpty()))
        }
    }

    @Test
    fun `nothing is downloaded before the person asks for the English model, and Persian use downloads the Persian model only`() {
        publish(en)
        publish(MirzaLmLanguage.PERSIAN)
        val s = start()
        sync(s)
        assertEquals(0, s.have(en.model))
        assertTrue("the site names the pack: the models page may offer it", MirzaPacks.modelListed(en))
        s.markUsed("persian")
        sync(s)
        assertEquals("the Persian model came", 1, s.have(MirzaPackKind.LANGUAGE_MODEL))
        assertEquals("the English one did not", 0, s.have(en.model))
        assertEquals(0, s.have(en.pieces))
        s.markUsed(en.useMark)
        sync(s)
        assertEquals(1, s.have(en.model))
        assertEquals(1, s.have(en.pieces))
    }

    @Test
    fun `the English row is offered only while the site names its pack`() {
        val s = start()
        publish(MirzaLmLanguage.PERSIAN)
        sync(s)
        assertFalse("the site has no English pack yet", MirzaPacks.modelListed(en))
        publish(en)
        sync(s)
        assertTrue(MirzaPacks.modelListed(en))
        assertTrue("kept on the phone", start().let { MirzaPacks.modelListed(en) })
    }

    @Test
    fun `a first English model downloaded while the keyboard runs is read at once and loads beside the Persian one`() {
        publish(en)
        publish(MirzaLmLanguage.PERSIAN)
        val s = start()
        s.markUsed(en.useMark)
        s.markUsed("persian")
        sync(s)
        assertNull("no model in this start", MirzaPacks.modelInUse(en))
        assertTrue(s.activateFirstModel(en))
        assertNotNull(MirzaPacks.modelInUse(en))
        assertNull("the Persian pair waits for its own turn", MirzaPacks.modelInUse())
        assertTrue(s.activateFirstModel())
        MirzaNextWordLm.english.load(context)
        MirzaNextWordLm.load(context)
        assertNotNull("the English model loads from its pack", MirzaNextWordLm.english.words)
        assertNotNull("and the Persian one from its own", MirzaNextWordLm.words)
        assertEquals(MirzaNextWordLm.State.Ready::class, MirzaNextWordLm.english.state::class)
        assertEquals(listOf("world"), MirzaNextWordLm.english.words!!.words(listOf("hello"), ""))
        val gates = events.filter { it.first == "full_lm_speed_gate" }.map { it.second["kind"] }
        assertEquals("each model's speed gate names its own kind", listOf("language_model_en", "language_model"), gates)
        s.shown()
        assertNotNull("the next start keeps it", start().let { MirzaPacks.modelInUse(en) })
    }

    @Test
    fun `an English model that waits for the English keys through many starts is kept, then confirmed when it is read`() {
        publish(en)
        start().let { it.markUsed(en.useMark); sync(it) }
        // The keyboard starts again and again in Persian: the English model is never read, and that is no failed start.
        repeat(MirzaPackPolicy.MAX_ATTEMPTS + 2) { start().shown() }
        val s = start()
        assertNotNull("still in use", s.inUse(en.model))
        assertEquals(emptyList<String>(), s.refused(en.model))
        MirzaNextWordLm.english.load(context)
        assertNotNull(MirzaNextWordLm.english.words)
        s.shown()
        assertNotNull("confirmed: the next starts keep it", start().let { MirzaPacks.modelInUse(en) })
        assertTrue(en.onDemand)
        assertFalse("the Persian model is read with the keyboard, as before", MirzaLmLanguage.PERSIAN.onDemand)
    }

    @Test
    fun `a slow phone drops the English model only, and the Persian one stays`() {
        publish(en)
        publish(MirzaLmLanguage.PERSIAN)
        start().let { it.markUsed(en.useMark); it.markUsed("persian"); sync(it) }
        val slow = MirzaNextWordLm.Speed(20, 40.0, 40.0, 50.0, 60.0)
        var s = start()
        MirzaNextWordLm.load(context)
        assertNotNull(MirzaNextWordLm.words)
        s.shown() // the Persian model is the confirmed one
        repeat(3) {
            s = start()
            MirzaNextWordLm.gate = { slow }
            MirzaNextWordLm.english.load(context)
            assertNull(MirzaNextWordLm.english.words)
            s.shown()
        }
        assertTrue("the English kind is stopped for this install", s.slowStopped(en.model))
        assertFalse("the Persian kind is not", s.slowStopped(MirzaPackKind.LANGUAGE_MODEL))
        val next = start()
        assertNull(next.inUse(en.model))
        assertNull(next.inUse(en.pieces))
        assertNotNull("the Persian model is still in use", MirzaPacks.modelInUse())
        sync(next)
        assertEquals("not downloaded again", 0, start().have(en.model))
    }

    @Test
    fun `the site taking the English pack back switches the English model off and leaves the Persian one`() {
        publish(en)
        publish(MirzaLmLanguage.PERSIAN)
        start().let { it.markUsed(en.useMark); it.markUsed("persian"); sync(it) }
        val s = start()
        MirzaNextWordLm.english.load(context)
        MirzaNextWordLm.load(context)
        assertNotNull(MirzaNextWordLm.english.words)
        MirzaPacks.switchedOff(setOf(en.model, en.pieces))
        assertNull(MirzaNextWordLm.english.words)
        assertEquals(MirzaNextWordLm.State.Off, MirzaNextWordLm.english.state)
        assertNotNull("the Persian model is still asked", MirzaNextWordLm.words)
        assertNotNull(s.inUse(MirzaPackKind.LANGUAGE_MODEL))
    }

    // ---- The licence line --------------------------------------------------------------------------------------

    @Test
    fun `the English model's licence notice names every text it learned from`() {
        val notice = MirzaLicences.notices.single { it.text == MirzaLicences.NEXTWORD_LM_EN }
        assertTrue(notice.title, notice.title.any { it in '\u0600'..'\u06FF' } || notice.title == "English next-word model")
        for (r in listOf("HuggingFaceFW/fineweb", "ODC-By", "allenai/soda", "CC BY 4.0", "Tatoeba", "CC BY 2.0 FR", "OpenAssistant/oasst1",
            "HuggingFaceTB/everyday-conversations-llama3.1-2k", "Apache License 2.0", "ONNX Runtime", "language_model_en")) {
            assertTrue("the notice lacks «$r»", notice.text.contains(r))
        }
        assertTrue("the Persian model's notice is as it was", MirzaLicences.notices.any { it.text == MirzaLicences.NEXTWORD_LM })
        assertFalse("the model is downloaded: no data file of it is shipped", MirzaLicences.DATA_FILES.values.any { it == "NEXTWORD_LM_EN" })
        val fork = File("../MIRZA_FORK.md").readText()
        for (r in listOf("language_model_en", "allenai/soda", "HuggingFaceFW/fineweb", "OpenAssistant/oasst1", "NEXTWORD_LM_EN")) assertTrue("MIRZA_FORK.md lacks «$r»", fork.contains(r))
    }
}
