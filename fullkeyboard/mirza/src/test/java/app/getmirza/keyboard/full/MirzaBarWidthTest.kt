package app.getmirza.keyboard.full

import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.dictionaries.SuggestionsProvider
import com.anysoftkeyboard.keyboards.Keyboard
import java.io.File
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 26 Nov 2026: "keep the 3 suggestions readable (check widths on a 360 dp-wide screen)". The start-edge toggle
 * takes room from the suggestion strip; on a 360 dp phone each of the three suggestions must still get 80 dp.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w360dp-h640dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaBarWidthTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) // the first open is voice: one tap to the keys
    }

    @After
    fun tearDown() {
        kb.stop()
        SuggestionsProvider.sMirzaPrebuiltNextWords = null
    }

    /** پ۲ at 360 dp: three suggestions with the toggle and the mic beside them still give each one 80 dp or more. */
    @Test
    fun `پ۲ at 360 dp the three suggestions and the toggle leave 80 dp for each suggestion`() {
        val table = MirzaNextWords.parse(File("src/main/assets/persian_nextwords.tsv").readText())
        SuggestionsProvider.sMirzaPrebuiltNextWords = MirzaNextWords.Table(table)
        kb.type("سلام")
        kb.space()
        assertTrue("three suggestions: ${kb.service.strip()}", kb.service.strip().size == 3)
        val density = ApplicationProvider.getApplicationContext<android.content.Context>().resources.displayMetrics.density
        val candidate: View = kb.service.candidateView()!!
        candidate.measure(View.MeasureSpec.makeMeasureSpec(360 * density.toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(46 * density.toInt(), View.MeasureSpec.EXACTLY))
        candidate.layout(0, 0, 360 * density.toInt(), 46 * density.toInt())
        val room = candidate.width - candidate.paddingLeft - candidate.paddingRight
        assertTrue("room for three suggestions: $room px", room >= 3 * 80 * density)
    }
}
