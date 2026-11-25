package app.getmirza.keyboard.full

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.getmirza.keyboard.full.bench.TypingQualityBenchTest
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/** Wave 2a review, D3 (release gate): the Leipzig attribution is in the app's settings and matches MIRZA_FORK.md. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = TypingQualityBenchTest.BenchApp::class)
class MirzaLicencesTest {
    private fun texts(v: View): List<String> =
        (if (v is TextView) listOf(v.text.toString()) else emptyList()) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()

    @Test
    fun theSettingsShowTheDictionaryAttribution() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val section = MirzaKeysSettings.sections(activity).last()
        assertTrue(section.title, section.title == "دربارهٔ کیبرد و مجوزها" || section.title == "About and licences")
        val shown = texts(section.view!!).joinToString("\n")
        val required = MirzaLicences.LEIPZIG_CORPORA + listOf(
            "Leipzig Corpora Collection", "Universität Leipzig", "Goldhahn", "LREC 2012", "CC BY 4.0",
            "https://creativecommons.org/licenses/by/4.0/", "https://wortschatz.uni-leipzig.de", "word frequencies",
            "AnySoftKeyboard", "Apache License 2.0", "Noto Sans Arabic", "Open Font License",
        )
        for (r in required) assertTrue("settings lack «$r»", shown.contains(r))
        val fork = File("../MIRZA_FORK.md").readText()
        for (r in MirzaLicences.LEIPZIG_CORPORA + listOf("CC BY 4.0", "Goldhahn", "MirzaLicences.kt")) assertTrue("MIRZA_FORK.md lacks «$r»", fork.contains(r))
    }
}
