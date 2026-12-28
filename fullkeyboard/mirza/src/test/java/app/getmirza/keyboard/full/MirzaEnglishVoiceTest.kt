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
        assertEquals("en-conformer-small", MirzaEnglishVoice.model(context).id)
        assertTrue(MirzaEnglishVoice.offered(context))
        assertEquals("the model and the engine", 55, MirzaEnglishVoice.missingMb(context))
        OfflineModels.setLanguage(context, "en")
        assertFalse("«مدل صوتی» is this model there", MirzaEnglishVoice.offered(context))
        assertNull(MirzaEnglishVoice.missingMb(context))
        OfflineModels.setLanguage(context, "fa")
        ReflectionHelpers.setStaticField(Build::class.java, "SUPPORTED_ABIS", arrayOf("mips"))
        assertFalse("a phone without the engine", MirzaEnglishVoice.offered(context))
    }

    @Test fun `asked for now it starts at once, and the spoken language stays`() {
        MirzaEnglishVoice.download(context, wifiOnly = false, surface = "test")
        assertEquals(listOf("en-conformer-small"), started.map { it.id })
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
        MirzaEnglishVoice.remove(context)
        assertFalse(MirzaEnglishVoice.ready(context))
        assertFalse(OfflineModel.isReady(context, MirzaEnglishVoice.model(context)))
        assertTrue("the engine stays", EnginePack.isInstalled(context))
        assertEquals("can be offered again", 46, MirzaEnglishVoice.missingMb(context))
    }

    @Test fun `the page has a row for it with its size, and a tap downloads it`() {
        val (_, view) = page()
        assertTrue(texts(view).toString(), texts(view).containsAll(listOf("مدل صوتی انگلیسی", "✗ نصب نشده، ۵۵ مگابایت", "برای دیکته‌ی انگلیسی بدون اینترنت.")))
        row(view).performClick()
        assertEquals(listOf("en-conformer-small"), started.map { it.id })
        assertTrue(MirzaEnglishVoice.wanted(context))
    }

    @Test fun `the page marks it installed and offers to remove it, and has no such row where English is the spoken language`() {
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
            MirzaModelsStatus.englishVoice(ok, downloading, percent, error, wanted, wifiOnly, mb = 55)
        assertEquals("✗ نصب نشده، ۵۵ مگابایت", row())
        assertEquals("منتظر وای‌فای؛ برای دانلود الان بزنید", row(wanted = true, wifiOnly = true))
        assertEquals("در صف دانلود…", row(wanted = true))
        assertEquals("دانلود ۴۰٪", row(downloading = true, percent = 40, wanted = true))
        assertEquals("✗ دانلود نشد", row(error = "دانلود نشد", wanted = true))
        assertTrue(row(ok = true).startsWith("✓"))
    }
}
