package app.getmirza.keyboard.full

import androidx.core.util.Pair
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import java.io.File
import java.util.zip.GZIPInputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The strip on the English keys with no model on the phone (owner, 31 Dec 2026: «Avail» did not offer availability),
 * on the words of the app's own English list that begin with «av», with their real frequencies.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaEnglishSuggestionsTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        val line = Regex("word=(av[^,]*),f=(\\d+)")
        ShadowTestWordList.override = GZIPInputStream(File("../addons/languages/english/pack/dictionary/en_wordlist.combined.gz").inputStream())
            .bufferedReader().useLines { lines -> lines.mapNotNull { line.find(it) }.map { Pair.create(it.groupValues[1], it.groupValues[2].toInt()) }.toList() }
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) }
        kb.reopen()
        kb.press(KeyCodes.MODE_ALPHABET)
    }

    @After
    fun tearDown() {
        ShadowTestWordList.override = null
        kb.stop()
    }

    /**
     * The in-memory list of the tests reaches words up to twice the typed length, so «availability» (12 letters) is
     * checked with the phone's own answer in the engine's SuggestTest; here «available» beats «availed» and «avails».
     */
    @Test
    fun `avail offers available first, and space writes avail`() {
        kb.type("avail")
        assertEquals(listOf("avail", "available"), kb.service.strip().take(2).map { it.lowercase() })
        kb.space()
        assertEquals("avail", kb.field.value.trim().lowercase())
    }
}
