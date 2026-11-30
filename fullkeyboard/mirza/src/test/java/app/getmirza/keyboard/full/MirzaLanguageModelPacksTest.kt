package app.getmirza.keyboard.full

import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
 * [MirzaPacks]; the model's real files are needed (scripts/nextword_lm_assets.sh), otherwise the tests are skipped.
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
    private val modelFile = File("src/lmtest/assets/${MirzaNextWordLm.MODEL}")
    private val piecesFile = File("src/lmtest/assets/${MirzaNextWordLm.PIECES}")

    @Before
    fun setUp() {
        site = PackTestServer()
        root = File(context.filesDir, "lm-packs-test").apply { deleteRecursively() }
        MirzaNextWordLm.gateDelayMs = 0
        MirzaNextWordLm.gate = { fast }
        MirzaNextWordLm.allowed = true
        MirzaNextWordLm.words = null
    }

    @After
    fun tearDown() {
        site.close()
        MirzaNextWordLm.gate = { lm -> lm.benchmark(); MirzaNextWordLm.speed(lm.benchmark()) }
        MirzaNextWordLm.gateDelayMs = 5_000L
        MirzaNextWordLm.words = null
        MirzaPacks.resetForTests()
    }

    /** A new start of the app: a new store on the same files, and the keyboard's tables read once. */
    private fun start(): MirzaPackStore {
        MirzaPacks.resetForTests()
        val s = MirzaPackStore(root, MirzaPacks::valid, MirzaPacks::report, { now }, MirzaPacks::switchedOff)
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

    private fun publishModel() {
        site.publish(MirzaPackKind.LANGUAGE_MODEL, 1, modelFile.readBytes())
        site.publish(MirzaPackKind.LANGUAGE_MODEL_PIECES, 1, piecesFile.readBytes())
    }

    private fun assumeModel() = assumeTrue("the model's files are not in this checkout", modelFile.isFile && piecesFile.isFile)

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
    fun `no model is downloaded before the keyboard was used in Persian`() {
        assumeModel()
        publishModel()
        val s = start()
        MirzaPackSync(MirzaPackConfig.build(true, "stable", site.base), s, OkHttpClient(), 19, MirzaPacks::report) {}.syncPacks()
        assertEquals(0, s.have(MirzaPackKind.LANGUAGE_MODEL))
    }

    @Test
    fun `downloaded after Persian use, the next start loads it and a fast phone keeps it`() {
        assumeModel()
        publishModel()
        downloadAfterPersian()
        val s = oneStart(fast)
        assertNotNull("the model in use is loaded", MirzaNextWordLm.words)
        assertEquals(1, s.have(MirzaPackKind.LANGUAGE_MODEL))
        assertTrue("the file is kept", root.resolve("language_model").listFiles().orEmpty().isNotEmpty())
    }

    @Test
    fun `a slow phone drops the model at the third slow gate, not downloaded again, and the word tables stay`() {
        assumeModel()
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
        assertEquals(0, start().have(MirzaPackKind.LANGUAGE_MODEL))
        // The word tables are read as before.
        var table = ""
        MirzaPacks.load(context, MirzaPackKind.NEXT_WORDS) { table = it }
        assertTrue("the built-in next-word table is read", table.isNotEmpty())
    }

    @Test
    fun `a missing model file keeps the word tables and loads no model`() {
        assumeModel()
        publishModel()
        downloadAfterPersian()
        root.resolve("language_model").listFiles().orEmpty().forEach { it.delete() }
        oneStart(fast)
        assertNull("no model without its file", MirzaNextWordLm.words)
        var table = ""
        MirzaPacks.load(context, MirzaPackKind.NEXT_WORDS) { table = it }
        assertTrue("the next-word table is read", table.isNotEmpty())
    }
}
