package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.getmirza.qalam.EnginePack
import app.getmirza.qalam.ModelDownloads
import app.getmirza.qalam.OfflineModel
import app.getmirza.qalam.OfflineModelSpec
import app.getmirza.qalam.OfflineModels
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.util.ReflectionHelpers

/**
 * «مدل صوتی انگلیسی» (owner, 21 Dec 2026: «مدل صوتی انگلیسی را هم بده»): the models page has a row for the English
 * offline speech model. It is the English model of the offline models (the light one), it is downloaded by the one
 * download of the offline models, it waits for Wi-Fi when the person said so, and it leaves the phone alone.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class, qualifiers = "w411dp-h891dp-mdpi")
class MirzaEnglishVoiceTest {
    private val context get() = androidx.test.core.app.ApplicationProvider.getApplicationContext<Context>()
    private val started = ArrayList<OfflineModelSpec>()
    private var metered = false
    private val oldMetered = MirzaEnglishOffer.metered
    private val made = ArrayList<File>()

    @Before fun setUp() {
        // An arm64 phone: offline dictation is supported.
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("arm64-v8a"))
        OfflineModels.setLanguage(context, "fa")
        MirzaEnglishVoice.clearForTests(context)
        MirzaEnglishVoice.start = { _, model -> started += model; true }
        MirzaEnglishOffer.metered = { metered }
        ModelDownloads.errors.clear()
        online(true)
    }

    @After fun tearDown() {
        MirzaEnglishVoice.clearForTests(context)
        MirzaEnglishOffer.metered = oldMetered
        ModelDownloads.errors.clear()
        MirzaModelsPage.detach()
        made.forEach { it.deleteRecursively() }
    }

    private fun online(on: Boolean) {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        if (on) {
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        }
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    /** The model's files and the engine it runs on, as after a download. */
    private fun onPhone() {
        val spec = MirzaEnglishVoice.model(context)
        val dir = File(context.filesDir, spec.dir).also { made += it; it.mkdirs() }
        spec.runtime.requiredFiles.forEach { File(dir, it).writeText("x") }
        val engine = EnginePack.dir(context).also { made += it; it.mkdirs() }
        listOf(EnginePack.JAR, EnginePack.LIB).forEach { File(engine, it).writeText("x") }
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    private fun page(): Pair<Activity, View> {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val view = MirzaModelsPage.view(activity) {}
        idle()
        return activity to view
    }

    private fun texts(v: View) = views(v).mapNotNull { (it as? TextView)?.text?.toString() }
    private fun row(v: View) = views(v).first { it.contentDescription?.toString() == "مدل صوتی انگلیسی" }

    @Test fun `the model is the light English one of the offline models, and a phone that speaks English has it on the first row`() {
        assertEquals("tiny-en", MirzaEnglishVoice.model(context).id)
        assertTrue(MirzaEnglishVoice.offered(context))
        assertEquals("the model alone, no engine", 37, MirzaEnglishVoice.missingMb(context))
        OfflineModels.setLanguage(context, "en")
        assertFalse("«مدل صوتی» is this model there", MirzaEnglishVoice.offered(context))
        assertNull(MirzaEnglishVoice.missingMb(context))
        OfflineModels.setLanguage(context, "fa")
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("mips"))
        assertFalse("a phone without the engine", MirzaEnglishVoice.offered(context))
    }

    @Test fun `asked for now it starts at once, and the spoken language stays`() {
        MirzaEnglishVoice.download(context, wifiOnly = false, surface = "test")
        assertEquals(listOf("tiny-en"), started.map { it.id })
        assertTrue(MirzaEnglishVoice.wanted(context))
        assertFalse(MirzaEnglishVoice.waitsForWifi(context))
        assertNull("asked for: not offered again", MirzaEnglishVoice.missingMb(context))
        assertEquals("fa", OfflineModels.language(context))
    }

    @Test fun `left to Wi-Fi it waits on mobile data and starts at a keyboard open on Wi-Fi`() {
        metered = true
        MirzaEnglishVoice.download(context, wifiOnly = true, surface = "test")
        MirzaEnglishVoice.resume(context)
        assertTrue("nothing on mobile data", started.isEmpty())
        assertTrue(MirzaEnglishVoice.waitsForWifi(context))
        metered = false
        online(false)
        MirzaEnglishVoice.resume(context)
        assertTrue("no internet: no try", started.isEmpty())
        online(true)
        MirzaEnglishVoice.resume(context)
        assertEquals(1, started.size)
    }

    @Test fun `a failed download is not tried again by itself, only by the person`() {
        MirzaEnglishVoice.download(context, wifiOnly = false, surface = "test")
        ModelDownloads.errors[MirzaEnglishVoice.model(context).id] = "دانلود نشد"
        MirzaEnglishVoice.resume(context)
        assertEquals(1, started.size)
        MirzaEnglishVoice.download(context, wifiOnly = false, surface = "test")
        assertEquals(2, started.size)
    }

    @Test fun `once on the phone it is ready, nothing more is started, and removing it takes its files only`() {
        MirzaEnglishVoice.download(context, wifiOnly = false, surface = "test")
        onPhone()
        assertTrue(MirzaEnglishVoice.ready(context))
        MirzaEnglishVoice.resume(context)
        assertEquals(1, started.size)
        assertFalse("the ask is over", MirzaEnglishVoice.wanted(context))
        rizeh() // Persian has its own file
        MirzaEnglishVoice.remove(context)
        assertFalse(MirzaEnglishVoice.ready(context))
        assertFalse(OfflineModel.isReady(context, MirzaEnglishVoice.model(context)))
        assertTrue("the engine stays", EnginePack.isInstalled(context))
        assertEquals("can be offered again", 37, MirzaEnglishVoice.missingMb(context))
    }

    @Test fun `the page has a row for it with its size, and a tap downloads it`() {
        val (_, view) = page()
        assertTrue(texts(view).toString(), texts(view).containsAll(listOf("مدل صوتی انگلیسی", "✗ نصب نشده، ۳۷ مگابایت", "برای دیکته‌ی انگلیسی بدون اینترنت.")))
        row(view).performClick()
        assertEquals(listOf("tiny-en"), started.map { it.id })
        assertTrue(MirzaEnglishVoice.wanted(context))
    }

    @Test fun `the page marks it installed and offers to remove it, and has no such row where English is the spoken language`() {
        rizeh() // Persian has its own file
        onPhone()
        val (_, view) = page()
        val t = texts(view)
        assertTrue(t.toString(), t.contains("برای دیکته‌ی انگلیسی بدون اینترنت. برای حذف بزنید."))
        row(view).performClick()
        assertTrue("nothing is downloaded over a model on the phone", started.isEmpty())
        MirzaModelsPage.detach()
        OfflineModels.setLanguage(context, "en")
        val (_, english) = page()
        assertFalse(texts(english).contains("مدل صوتی انگلیسی"))
    }

    @Test fun `the row says what a download the person asked for waits for`() {
        fun row(ok: Boolean = false, downloading: Boolean = false, percent: Int? = null, error: String? = null, wanted: Boolean = false, wifiOnly: Boolean = false) =
            MirzaModelsStatus.englishVoice(ok, downloading, percent, error, wanted, wifiOnly, mb = 37)
        assertEquals("✗ نصب نشده، ۳۷ مگابایت", row())
        assertEquals("منتظر وای‌فای (۳۷ مگابایت)؛ برای دانلود الان بزنید", row(wanted = true, wifiOnly = true))
        assertEquals("در صف دانلود…", row(wanted = true))
        assertEquals("دانلود ۴۰٪", row(downloading = true, percent = 40, wanted = true))
        assertEquals("✗ دانلود نشد", row(error = "دانلود نشد", wanted = true))
        assertTrue(row(ok = true).startsWith("✓"))
    }

    // Owner, 31 Dec 2026: every language that is on has its word list and Telegram's voice model of that language.
    private fun voice(language: String) = MirzaVoices.of(language).also { v -> v.clearForTests(context); v.start = { _, model -> started += model; true } }

    private fun files(language: String) {
        val spec = MirzaVoices.of(language).model(context)
        val dir = File(context.filesDir, spec.dir).also { made += it; it.mkdirs() }
        spec.runtime.requiredFiles.forEach { File(dir, it).writeText("x") }
    }

    private fun rizeh() {
        val spec = OfflineModels.byId("rizeh-v15")!!
        val dir = File(context.filesDir, spec.dir).also { made += it; it.mkdirs() }
        spec.runtime.requiredFiles.forEach { File(dir, it).writeText("x") }
    }

    private fun on(vararg languages: String, run: () -> Unit) {
        val old = OfflineModels.enabledLanguages
        OfflineModels.enabledLanguages = { languages.toList() }
        try { run() } finally { OfflineModels.enabledLanguages = old }
    }

    @Test fun `every keyboard language has a word list, and a voice model but for Pashto`() {
        for (language in MirzaLanguages.ALL) {
            val code = MirzaLanguages.code(language.id)
            assertTrue(language.englishName, code != null)
            assertTrue("$code words", code in listOf("fa", "en", "ar") || MirzaLanguageDicts.forLocale(code!!) != null)
            assertEquals("$code voice", code != "ps", MirzaVoices.of(code!!).supported())
        }
    }

    @Test fun `a language that is on can be spoken and has its row, one that is off does not`() = on("fa", "tr") {
        voice("tr")
        assertEquals(listOf("fa", "en", "tr"), OfflineModels.languages(context))
        val (_, view) = page()
        assertTrue(texts(view).contains("مدل صوتی ترکی استانبولی"))
        assertFalse(texts(view).contains("مدل صوتی آلمانی"))
        views(view).first { it.contentDescription?.toString() == "مدل صوتی ترکی استانبولی" }.performClick()
        assertEquals(listOf("tiny-tr"), started.map { it.id })
        assertFalse("the English ask is its own", MirzaEnglishVoice.wanted(context))
    }

    @Test fun `switched off, its model goes, unless a language that is on shares it`() {
        on("fa", "az") {
            voice("tr"); files("tr")
            MirzaVoices.release(context, "tr")
            assertTrue("Azerbaijani runs on it", MirzaVoices.of("az").ready(context))
        }
        on("fa") {
            MirzaVoices.release(context, "az")
            assertFalse(MirzaVoices.of("az").ready(context))
            files("en")
            MirzaVoices.release(context, "en")
            assertTrue("English is spoken without its keys too", MirzaEnglishVoice.ready(context))
        }
    }

    @Test fun `a file the spoken language runs on is not removed with another language`() {
        files("en")
        assertTrue(MirzaEnglishVoice.sharedWithSpoken(context))
        val (_, view) = page()
        assertTrue(texts(view).any { it.contains("با مدل صوتی فارسی یک فایل است") })
        MirzaEnglishVoice.remove(context)
        assertTrue("Persian still works", OfflineModel.isReady(context, OfflineModels.current(context, "fa")))
        assertEquals(listOf("fa"), OfflineModels.holders(context, OfflineModels.byId("tiny-en")!!))
    }

    @Test fun `with Rizeh in use, the shared file belongs to English once it was downloaded for English`() {
        files("en"); rizeh()
        val tinyFa = OfflineModels.byId("tiny-fa")!!
        assertEquals("nobody asked for English", emptyList<String>(), OfflineModels.holders(context, tinyFa))
        assertEquals("but the person is told it goes too", listOf("en"), OfflineModels.lostWith(context, tinyFa))
        OfflineModels.setCurrent(context, OfflineModels.byId("tiny-en")!!)
        assertEquals(listOf("en"), OfflineModels.holders(context, tinyFa))
        assertTrue(runCatching { app.getmirza.qalam.OfflineSetup.deleteModel(context, tinyFa) }.isFailure)
        assertTrue(MirzaEnglishVoice.ready(context))
    }

    // Owner, 1 Jan 2027: a language that is added brings its voice model with it, as its words come.
    @Test fun `a language switched on downloads its voice by itself, on the paid line only on Wi-Fi or by a tap`() = on("fa", "tr", "de", "ps") {
        val turkish = voice("tr"); val german = voice("de"); val pashto = voice("ps") // each clears the saved asks: all before the first one
        turkish.switchedOn(context, "test")
        assertEquals(listOf("tiny-tr"), started.map { it.id })
        metered = true
        german.switchedOn(context, "test")
        assertEquals("not on the paid line", 1, started.size)
        assertTrue(german.waitsForWifi(context))
        german.download(context, wifiOnly = false, surface = "test")
        assertEquals("a tap does", listOf("tiny-tr", "tiny-de"), started.map { it.id })
        // On Wi-Fi at the start, then out of the house: it pauses, unless the person tapped for it.
        metered = false
        var clock = 0L
        val left = turkish.leftWifi(context) { clock += 2_000; clock }
        assertFalse(left())
        metered = true
        assertTrue(left())
        assertFalse("tapped for", german.leftWifi(context)())
        assertTrue("it goes on later", turkish.wanted(context))
        pashto.switchedOn(context, "test")
        assertEquals("Pashto has none", 2, started.size)
    }

    @Test fun `the first run queues the speech model for everyone, one file for Persian and English`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        app.getmirza.qalam.OfflineFallbackDownloads.stop(context)
        MirzaModelsPage.begin(activity)
        assertTrue(app.getmirza.qalam.OfflineFallbackDownloads.isQueued(context))
        assertTrue("never the paid line by itself", app.getmirza.qalam.OfflineFallbackDownloads.isWifiOnly(context))
        assertTrue("English comes in the same file", started.isEmpty())
    }

    @Test fun `a download the person stopped does not start again by itself`() = on("fa", "tr") {
        val turkish = voice("tr")
        turkish.download(context, wifiOnly = false, surface = "test")
        assertEquals(1, started.size)
        ModelDownloads.stoppedByUser += "tiny-tr"
        try {
            MirzaVoices.resume(context)
            assertEquals(1, started.size)
            assertFalse(turkish.wanted(context))
            turkish.download(context, wifiOnly = false, surface = "test")
            assertEquals("asked again", 2, started.size)
            assertTrue("also while it waits", "tiny-tr" !in ModelDownloads.stoppedByUser && turkish.wanted(context))
        } finally { ModelDownloads.stoppedByUser.clear() }
    }

    @Test fun `the spoken language switched off gives the default back`() {
        on("fa", "tr") { voice("tr"); files("tr"); OfflineModels.setLanguage(context, "tr"); assertEquals("tr", OfflineModels.language(context)) }
        on("fa") { MirzaVoices.release(context, "tr") }
        on("fa", "tr") {
            assertTrue(OfflineModels.language(context) in listOf("fa", "en"))
            assertFalse(MirzaVoices.of("tr").ready(context))
        }
    }

    @Test fun `the line under a language says what its voice model is doing`() {
        fun line(supported: Boolean = true, ready: Boolean = false, downloading: Boolean = false, percent: Int? = null, error: String? = null, wanted: Boolean = false, wifi: Boolean = false) =
            MirzaLanguageVoiceRow.text(supported, ready, downloading, percent, error, wanted, mb = 39, waitsForWifi = wifi)
        assertEquals("دانلود مدل صوتی برای دیکته‌ی بدون اینترنت (۳۹ مگابایت)", line())
        assertEquals("دانلود مدل صوتی: ۴۰٪", line(downloading = true, percent = 40))
        assertEquals("مدل صوتی در صف دانلود است…", line(wanted = true))
        assertEquals("مدل صوتی (۳۹ مگابایت) با وای‌فای دانلود می‌شود؛ برای دانلود الان بزنید", line(wanted = true, wifi = true))
        assertEquals("مدل صوتی آماده است؛ بدون اینترنت دیکته کنید.", line(ready = true))
        assertTrue(line(error = "اینترنت قطع شد.").endsWith("تلاش دوباره"))
        assertTrue(line(supported = false).contains("نیست"))
    }
}
