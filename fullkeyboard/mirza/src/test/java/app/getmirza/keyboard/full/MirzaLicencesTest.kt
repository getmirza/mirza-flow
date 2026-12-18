package app.getmirza.keyboard.full

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import app.getmirza.keyboard.full.bench.TypingQualityBenchTest
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import java.io.File
import org.junit.Assert.assertEquals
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
        assertTrue(section.title, section.title == "درباره‌ی کیبورد و مجوزها" || section.title == "About and licences")
        val shown = texts(section.view!!).joinToString("\n")
        val required = MirzaLicences.LEIPZIG_CORPORA + listOf(
            "Leipzig Corpora Collection", "Universität Leipzig", "Goldhahn", "LREC 2012", "CC BY 4.0",
            "https://creativecommons.org/licenses/by/4.0/", "https://wortschatz.uni-leipzig.de", "word frequencies",
            "AnySoftKeyboard", "Apache License 2.0", "Unicode License v3", "Unicode, Inc.", "MASC", "Attribution 3.0", "Tanzil Project", "OpenSubtitles", "Noto Sans Arabic", "Open Font License",
            // The Persian and English keys' font (owner, 4 Dec): Vazirmatn, SIL OFL 1.1, with its copyright line.
            "Vazirmatn", "The Vazirmatn Project Authors", "https://github.com/rastikerdar/vazirmatn",
            // The next-word model (owner, 1 Dec 2026: shipped in every build) names every text it learned from.
            "Reza2kn/persian-asr-text-2.69M-deduped", "Maral/conversational-persian-subtitles", "Kamtera/Persian-conversational-dataset",
            "aictsharif/persian-sentiment-comments", "yeganehmohammadi98/persian-multi-source-corpus", "mohammadkrb/fineweb2-HQ-persian",
            "divarofficial/real_estate_ads", "ODC-By", "ODbL", "MIT", "CC BY 4.0", "ONNX Runtime",
            // ONNX Runtime's MIT licence travels with its binary: the copyright line and the permission notice in full.
            "Copyright (c) Microsoft Corporation", "Permission is hereby granted, free of charge",
            "The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.",
            "THE SOFTWARE IS PROVIDED \"AS IS\", WITHOUT WARRANTY OF ANY KIND",
        )
        for (r in required) assertTrue("settings lack «$r»", shown.contains(r))
        // Shenava Rizeh v1.5 and tinyasr (GPL-3.0-or-later, owner accepted 3 Dec): both named, with where their source is.
        for (r in listOf("Shenava Rizeh v1.5", "https://huggingface.co/Reza2kn/Shenava-Rizeh-v1.5", "tinyasr", "https://github.com/dkaraush/tinyasr",
            "GPL-3.0-or-later", "https://www.gnu.org/licenses/gpl-3.0.html", "Silero VAD",
            // The complete source of libqalam_tinyasr.so is public on our site (GPL, 4 Dec): the repository is private.
            "https://getmirza.ir/app/engine/source/qalam-tinyasr-source-5144cc9d.tar.gz")) assertTrue("settings lack «$r»", shown.contains(r))
        val fork = File("../MIRZA_FORK.md").readText()
        for (r in MirzaLicences.LEIPZIG_CORPORA + listOf("CC BY 4.0", "Goldhahn", "MirzaLicences.kt", "Vazirmatn", "Vazirmatn-OFL.txt")) assertTrue("MIRZA_FORK.md lacks «$r»", fork.contains(r))
    }

    @Test
    fun everyShippedDataFileHasALicenceEntryAndATableRow() {
        val root = File("..")
        val shipped = buildList {
            File(root, "mirza/src/main/assets").listFiles()!!.forEach { add("mirza/src/main/assets/${it.name}") }
            // Every pack folder: a language added later must bring its licence entry and table row too.
            for (lang in File(root, "addons/languages").listFiles()!!.filter { File(it, "pack").isDirectory }.map { it.name }.sorted()) {
                val pack = "addons/languages/$lang/pack"
                for ((dir, ext) in listOf("dictionary" to ".gz", "src/main/res/raw" to ".dict", "src/main/res/xml" to "_autotext.xml", "dictionary/prebuilt" to ".xml")) {
                    File(root, "$pack/$dir").listFiles()?.filter { it.isFile && it.name.endsWith(ext) }?.forEach { add("$pack/$dir/${it.name}") }
                }
            }
            // The added languages' word lists are not in the APK: they are published from here (DEPLOYING_LANGUAGE_DICTS.md).
            File(root, "addons/languages/dist/files").listFiles()!!.filter { it.name.endsWith(".dict") }.forEach { add("addons/languages/dist/files/${it.name}") }
            add("addons/languages/english/pack/dictionary/inputs")
        }
        assertTrue("no data files found", shipped.size > 15)
        val fork = File(root, "MIRZA_FORK.md").readText()
        for (f in shipped) {
            assertTrue("no licence entry for $f", MirzaLicences.DATA_FILES.containsKey(f))
            assertTrue("MIRZA_FORK.md table lacks $f", fork.contains(f.substringAfterLast('/')))
        }
        for (f in MirzaLicences.DATA_FILES.keys) assertTrue("listed but missing: $f", File(root, f).exists())
    }

    /**
     * Owner, 15 Dec 2026: AI models are downloaded later, never built into the app. The model is not in the release's
     * assets; the debug copy (tests, debug builds, the pack on the site) is the file the build checks.
     */
    @Test
    fun theNextWordModelIsNotInTheReleaseAndTheDebugCopyHasItsChecksum() {
        for (name in listOf(MirzaNextWordLm.MODEL, MirzaNextWordLm.PIECES)) assertTrue("$name is in the release's assets", !File("src/main/assets", name).exists())
        val assets = File("src/debug/assets")
        val sums = File("nextword_lm.sha256").readLines().filter { it.isNotBlank() }.associate { l -> l.split(Regex("\\s+")).let { it[1] to it[0] } }
        for (name in listOf(MirzaNextWordLm.MODEL, MirzaNextWordLm.PIECES)) {
            val f = File(assets, name)
            assertTrue("$name is not in the app's assets", f.isFile)
            val sha = java.security.MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
            assertTrue("$name checksum differs from nextword_lm.sha256", sums[name] == sha)
            assertTrue("no licence entry for $name", MirzaLicences.DATA_FILES.containsKey("mirza/src/debug/assets/$name"))
        }
    }

    // Owner, 3 Dec (alpha72 phone): "at least its LTR must be right". Each English notice is laid out left to right and
    // left-aligned, under a short Persian heading and line that say what it covers, closed until tapped.
    @Test
    fun eachNoticeIsAClosedSectionWithAPersianHeadingAndItsEnglishTextLeftToRight() {
        val activity = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val view = MirzaLicences.section(activity).view!!
        val notices = MirzaLicences.notices
        assertTrue(notices.size >= 10)
        val all = generateSequence(listOf(view)) { level -> level.flatMap { v -> if (v is ViewGroup) (0 until v.childCount).map(v::getChildAt) else emptyList() }.ifEmpty { null } }.flatten().toList()
        for (n in notices) {
            val body = all.filterIsInstance<TextView>().single { it.text.toString() == n.text }
            assertEquals("${n.title}: closed at first", View.GONE, body.visibility)
            assertEquals(View.LAYOUT_DIRECTION_LTR, body.layoutDirection)
            assertEquals(View.TEXT_DIRECTION_LTR, body.textDirection)
            assertEquals(android.view.Gravity.LEFT, body.gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK)
            val head = all.filterIsInstance<TextView>().single { it.text.toString() == n.title }
            assertTrue(n.title, n.title.any { it in '\u0600'..'\u06FF' })
            assertTrue(n.line, all.filterIsInstance<TextView>().any { it.text.toString() == n.line } && n.line.any { it in '\u0600'..'\u06FF' })
            val row = generateSequence(head as View) { it.parent as? View }.first { it.isClickable }
            assertEquals("${n.title}: the screen reader hears it is closed", "بسته", androidx.core.view.ViewCompat.getStateDescription(row).toString())
            row.performClick()
            assertEquals("${n.title}: opens on a tap", View.VISIBLE, body.visibility)
            assertEquals("${n.title}: the screen reader hears it is open", "باز", androidx.core.view.ViewCompat.getStateDescription(row).toString())
        }
        assertTrue(notices.first().title, notices.first().line.contains("CC BY 4.0"))
    }
}
