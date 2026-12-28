package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.ToggleRow
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.dictionaries.DictionaryAddOnAndBuilder
import com.menny.android.anysoftkeyboard.AnyApplication
import com.sun.net.httpserver.HttpServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest

/**
 * Owner, 13 Dec 2026: the added languages' word lists are not in the APK; each is downloaded when the language is
 * switched on. These tests drive the real settings page, a real HTTP server on 127.0.0.1 and the real files in
 * `addons/languages/dist`: a switch-on asks for the right address, a failed or wrong download leaves the language on
 * its layout alone (never a crash, never a half file in use), a good one is used by the engine's dictionary add-on,
 * and the APK's resources hold no word list for the downloaded languages.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaLanguageDictsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val tr = MirzaLanguageDicts.forLocale("tr")!!
    private val dist = File("../addons/languages/dist")
    private val real get() = File(dist, "files/${tr.fileName}").readBytes()

    private lateinit var server: HttpServer
    @Volatile private var answer: () -> Pair<Int, ByteArray> = { 200 to real }
    @Volatile private var hits = 0
    private val scheduled = ArrayList<MirzaLanguageDicts.Entry>()
    private val cancelled = ArrayList<MirzaLanguageDicts.Entry>()
    private val events = ArrayList<String>()
    private val oldSchedule = MirzaLanguageDicts.scheduleWork
    private val oldCancel = MirzaLanguageDicts.cancelWork
    private val oldReport = MirzaLanguageDicts.report

    @Before
    fun setUp() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { ex ->
                hits++
                val (status, body) = answer()
                ex.sendResponseHeaders(status, body.size.toLong())
                ex.responseBody.write(body)
                ex.close()
            }
            start()
        }
        MirzaLanguageDicts.testBase = "http://127.0.0.1:${server.address.port}/"
        MirzaLanguageDicts.scheduleWork = { _, e -> scheduled += e }
        MirzaLanguageDicts.cancelWork = { _, e -> cancelled += e }
        MirzaLanguageDicts.report = { events += it.first }
        MirzaLanguageDicts.install(context)
        MirzaLanguageDicts.ALL.forEach { MirzaLanguageDicts.release(context, it) }
        scheduled.clear(); cancelled.clear(); events.clear()
    }

    @After
    fun tearDown() {
        server.stop(0)
        MirzaLanguageDicts.ALL.forEach { MirzaLanguageDicts.release(context, it) }
        MirzaLanguageDicts.testBase = null
        MirzaLanguageDicts.scheduleWork = oldSchedule
        MirzaLanguageDicts.cancelWork = oldCancel
        MirzaLanguageDicts.report = oldReport
        DictionaryAddOnAndBuilder.sMirzaDownloadedFiles = null
    }

    private fun page(): View = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[0].view!!
    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun row(page: View, name: String) = all(page).filterIsInstance<ToggleRow>().first { it.contentDescription == name }
    private fun captionOf(row: ToggleRow) = all(row).filterIsInstance<TextView>().first { it.text.toString() != row.contentDescription.toString() && it.id == View.NO_ID }

    private fun turkishBuilder() = AnyApplication.getExternalDictionaryFactory(context).allAddOns.first { it.language == "tr" }

    // ---- switching on --------------------------------------------------------------------------------------------

    @Test
    fun `switching a language on asks for its word list at the site's address, and switching it off drops it`() {
        val page = page()
        val row = row(page, "ترکی استانبولی")
        assertFalse("off at first", row.isChecked)
        assertTrue("nothing asked before the switch", scheduled.isEmpty())

        row.performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper() // the page repaints its line on the main thread
        assertEquals(listOf(tr), scheduled)
        assertEquals("https://getmirza.ir/app/keyboard-full/packs/dict-tr-1.dict", scheduled.single().url)
        assertEquals(MirzaLanguageDicts.State.DOWNLOADING, MirzaLanguageDicts.state(context, tr))
        assertTrue("the row says it is downloading and that typing works", captionOf(row).text.toString().contains("دریافت"))
        assertTrue(events.contains("full_langdict_requested"))

        row.performClick() // off again
        org.robolectric.shadows.ShadowLooper.idleMainLooper()
        assertEquals(listOf(tr), cancelled)
        assertEquals(MirzaLanguageDicts.State.NONE, MirzaLanguageDicts.state(context, tr))
        assertEquals("no line for a language that is off", View.GONE, captionOf(row).visibility)
    }

    @Test
    fun `a language that is on without a word list is asked for at the keyboard's start, once`() {
        val factory = AnyApplication.getKeyboardFactory(context)
        MirzaLanguageDicts.ensure(context, factory.enabledIds) // Persian, English, Arabic: bundled
        assertTrue(scheduled.isEmpty())
        MirzaLanguageDicts.ensure(context, factory.enabledIds + MirzaFullKeyboardApp.GERMAN_KEYBOARD_ID)
        assertEquals(listOf("de"), scheduled.map { it.locale })
        MirzaLanguageDicts.ensure(context, factory.enabledIds + MirzaFullKeyboardApp.GERMAN_KEYBOARD_ID)
        assertEquals("a pending request is not repeated", 1, scheduled.size)
    }

    // ---- the download --------------------------------------------------------------------------------------------

    @Test
    fun `a good download is kept and the engine's dictionary add-on uses it from then on`() {
        val builder = turkishBuilder()
        assertTrue("the add-on declares a downloaded list", builder.isDownloaded)
        val before = builder.hashCode()
        assertNull("no word list yet: layout only, no suggestions, no crash", builder.createDictionary())

        assertEquals(MirzaLanguageDicts.Outcome.OK, MirzaLanguageDicts.download(context, tr))
        assertTrue(MirzaLanguageDicts.finished(context, tr, MirzaLanguageDicts.Outcome.OK, 0))
        assertEquals(MirzaLanguageDicts.State.READY, MirzaLanguageDicts.state(context, tr))
        assertEquals(tr.sizeBytes, MirzaLanguageDicts.readyFile(context, tr)!!.length())
        assertNotEquals("the setup is rebuilt when the file arrives", before, builder.hashCode())
        // The engine's add-on now points at the checked file; building the native dictionary needs the device's library.
        assertEquals(MirzaLanguageDicts.readyFile(context, tr), builder.downloadedFile())
        assertTrue(events.contains("full_langdict_ready"))
        assertTrue(File(context.filesDir, "language-dicts").listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test
    fun `a failed download leaves the language on its layout, shows a retry and never blocks typing`() {
        answer = { 503 to ByteArray(0) }
        assertEquals(MirzaLanguageDicts.Outcome.NETWORK, MirzaLanguageDicts.download(context, tr))
        assertNull(MirzaLanguageDicts.readyFile(context, tr))
        server.stop(0) // and now no server at all
        assertEquals(MirzaLanguageDicts.Outcome.NETWORK, MirzaLanguageDicts.download(context, tr))

        val page = page()
        val row = row(page, "ترکی استانبولی")
        row.performClick()
        assertFalse("a network miss is tried again by the worker", MirzaLanguageDicts.finished(context, tr, MirzaLanguageDicts.Outcome.NETWORK, 0))
        assertTrue("then it gives up", MirzaLanguageDicts.finished(context, tr, MirzaLanguageDicts.Outcome.NETWORK, 3))
        assertEquals(MirzaLanguageDicts.State.FAILED, MirzaLanguageDicts.state(context, tr))
        assertTrue(events.contains("full_langdict_failed"))

        // The language is still there: its keyboard loads with its letters and its dictionary add-on gives nothing, quietly.
        val keyboard = AnyApplication.getKeyboardFactory(context).getAddOnById(MirzaFullKeyboardApp.TURKISH_KEYBOARD_ID)!!.createKeyboard(com.anysoftkeyboard.keyboards.Keyboard.KEYBOARD_ROW_MODE_NORMAL)!!
        keyboard.loadKeyboard(app.getmirza.keyboard.full.bench.PersianTypingBench.PHONE)
        assertTrue(keyboard.keys.any { it.primaryCode == 'ş'.code })
        assertNull(turkishBuilder().createDictionary())

        // The page shows the failure and a tap on it asks again.
        val page2 = page()
        val failedRow = row(page2, "ترکی استانبولی")
        val caption = captionOf(failedRow)
        assertTrue(caption.text.toString(), caption.text.toString().contains("تلاش دوباره"))
        scheduled.clear()
        caption.performClick()
        assertEquals(listOf(tr), scheduled)
        assertEquals(MirzaLanguageDicts.State.DOWNLOADING, MirzaLanguageDicts.state(context, tr))
    }

    @Test
    fun `a file with the wrong checksum, the wrong length or from a redirect is rejected and never used`() {
        val flipped = real.copyOf().also { it[100] = (it[100] + 1).toByte() }
        answer = { 200 to flipped }
        assertEquals("same length, other bytes", MirzaLanguageDicts.Outcome.REJECTED, MirzaLanguageDicts.download(context, tr))
        assertNull(MirzaLanguageDicts.readyFile(context, tr))
        assertTrue("a rejected file is given up at once, no retry", MirzaLanguageDicts.finished(context, tr, MirzaLanguageDicts.Outcome.REJECTED, 0))
        assertEquals(MirzaLanguageDicts.State.FAILED, MirzaLanguageDicts.state(context, tr))

        answer = { 200 to real + byteArrayOf(1, 2, 3) }
        assertEquals("longer than listed", MirzaLanguageDicts.Outcome.REJECTED, MirzaLanguageDicts.download(context, tr))
        answer = { 200 to real.copyOf(real.size - 10) }
        assertEquals("cut short: tried again later", MirzaLanguageDicts.Outcome.NETWORK, MirzaLanguageDicts.download(context, tr))
        answer = { 302 to ByteArray(0) }
        assertEquals("no redirect is followed", MirzaLanguageDicts.Outcome.NETWORK, MirzaLanguageDicts.download(context, tr))

        val dir = File(context.filesDir, "language-dicts")
        assertTrue("no file, no half file", dir.listFiles().orEmpty().isEmpty())
        assertNull(MirzaLanguageDicts.readyFile(context, tr))
        assertNull(turkishBuilder().createDictionary())
    }

    @Test
    fun `a stale half-size file in the folder is never taken for the word list`() {
        File(context.filesDir, "language-dicts").apply { mkdirs() }.resolve(tr.fileName).writeBytes(real.copyOf(1000))
        assertNull(MirzaLanguageDicts.readyFile(context, tr))
        assertNull(turkishBuilder().createDictionary())
    }

    // ---- what ships ------------------------------------------------------------------------------------------------

    @Test
    fun `the keyboard's table, the published manifest and the files in dist are the same`() {
        val manifest = JSONObject(File(dist, "manifest.json").readText())
        assertEquals(1, manifest.getInt("format"))
        val files = manifest.getJSONArray("files")
        assertEquals(MirzaLanguageDicts.ALL.size, files.length())
        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            val e = MirzaLanguageDicts.forLocale(f.getString("locale"))!!
            assertEquals(e.fileName, f.getString("name"))
            assertEquals(e.url, f.getString("url"))
            assertEquals(e.version, f.getInt("version"))
            assertEquals(e.sizeBytes, f.getLong("size_bytes"))
            assertEquals(e.sha256, f.getString("sha256"))
            val bytes = File(dist, "files/${e.fileName}").readBytes()
            assertEquals(e.sizeBytes, bytes.size.toLong())
            assertEquals(e.sha256, MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
            assertTrue("${e.url} passes the pack address rules", MirzaPackPolicy.trusted(e.url, null))
        }
        val bundled = setOf(MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID, MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID)
        assertEquals("every language but the three bundled ones downloads its word list",
            MirzaLanguages.ALL.map { it.id }.toSet() - bundled, MirzaLanguageDicts.ALL.map { it.keyboardId }.toSet())
    }

    @Test
    fun `the APK holds no word list for the downloaded languages, and the bundled ones keep theirs`() {
        val bundledPacks = setOf("persian", "english", "arabic")
        val downloadedPacks = File("../addons/languages").listFiles()!!.filter { File(it, "pack").isDirectory }.map { it.name }.filter { it !in bundledPacks }.sorted()
        assertTrue("the added packs are found", downloadedPacks.size >= 20)
        for (name in downloadedPacks) {
            val raw = runCatching { Class.forName("com.anysoftkeyboard.language.$name.pack.R\$raw") }.getOrNull()
            assertTrue("$name: no raw dictionary resource compiled in", raw == null || raw.fields.none { it.name.startsWith("${name}_words") })
            val arrays = runCatching { Class.forName("com.anysoftkeyboard.language.$name.pack.R\$array") }.getOrNull()
            assertTrue("$name: no dictionary array", arrays == null || arrays.fields.none { it.name == "${name}_words_dict_array" })
            val pack = File("../addons/languages/$name/pack/src/main/res")
            assertTrue("$name: no .dict in res/raw", pack.resolve("raw").listFiles().orEmpty().none { it.name.endsWith(".dict") })
            assertTrue("$name: the add-on declares a downloaded dictionary", pack.resolve("xml/${name}_dictionaries.xml").readText().contains("downloadedDictionary=\"true\""))
            assertTrue("$name: its layout stays in the app", pack.resolve("xml/${name}_qwerty.xml").isFile)
        }
        val persian = Class.forName("com.anysoftkeyboard.language.persian.pack.R\$raw")
        assertTrue("positive control: Persian still ships its list", persian.fields.any { it.name == "persian_words_1" })
    }
}
