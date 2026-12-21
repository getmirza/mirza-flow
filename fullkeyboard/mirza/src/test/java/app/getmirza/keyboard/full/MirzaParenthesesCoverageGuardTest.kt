package app.getmirza.keyboard.full

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A layout file that has a key typing a parenthesis (code 40 or 41, or a bracket in its popup, label or text) must be
 * named here, covered by the matrix (MirzaParenthesesMatrixTest, MirzaParenthesesTouchTest) or left out for a reason.
 * A new or changed layout with a bracket key fails this test until someone decides which it is. Plain JVM test: it
 * reads the XML files, nothing else.
 */
class MirzaParenthesesCoverageGuardTest {
    private val module = File(System.getProperty("user.dir")!!) // fullkeyboard/mirza
    private val root = module.parentFile

    private val covered = mapOf(
        "ime/app/src/main/res/xml/mirza_symbols_fa.xml" to "Persian symbols page: key roads, touch, sequences",
        "ime/app/src/main/res/xml/mirza_symbols_en.xml" to "English and Arabic symbols page: key roads, touch, sequences",
        "ime/app/src/main/res/xml/mirza_symbols_code.xml" to "code page: key roads, touch, sequences",
        "ime/app/src/main/res/xml/simple_phone_symbols.xml" to "phone signs page: pads test and phone sequence",
        "ime/app/src/main/res/xml/simple_phone.xml" to "phone pad: its label only names brackets; the pads test checks it types none by itself",
        "ime/app/src/main/res/xml/simple_numbers.xml" to "number pad: popup of the star key, pads test",
        "ime/app/src/main/res/xml/simple_alt_numbers.xml" to "number pad variant with keys 40/41, pads test (if no field shows it, the pads test says so)",
        "ime/app/src/main/res/xml/ext_symbols.xml" to "symbols popup of the symbols key (XML popup road)",
        "ime/app/src/main/res/xml/ext_kbd_top_row_numbers.xml" to "number row of the English and Arabic letters: shifted and popup roads",
        "ime/app/src/main/res/xml/ext_kbd_top_row_numbers_simple.xml" to "number row variant: same keys as above",
        "addons/languages/persian/pack/src/main/res/xml/persian_qwerty.xml" to "Persian letters (Samsung layout): popup roads of the digits 9 and 0",
        "mirza/src/main/res/xml/persian_qwerty_full.xml" to "Persian letters (Google layout, 32 letters): popup roads of the digits 9 and 0",
        "mirza/src/main/res/xml/persian_qwerty_apple.xml" to "Persian letters (Apple layout, 32 letters): its number row is the Google layout's row above, text for text (MirzaTemplateRowsTest); the matrix itself runs on the Google file",
        // every bottom-row style is switched on in turn by the inventory test
        "ime/app/src/main/res/xml/ext_kbd_bottom_row_aosp.xml" to "bottom row style, inventory loops over every style",
        "ime/app/src/main/res/xml/ext_kbd_bottom_row_minimal.xml" to "bottom row style, inventory loops over every style",
        "ime/app/src/main/res/xml/ext_kbd_bottom_row_minimal_no_emoji.xml" to "bottom row style, inventory loops over every style",
        "ime/app/src/main/res/xml/ext_kbd_bottom_row_ng.xml" to "bottom row style, inventory loops over every style",
        "ime/app/src/main/res/xml/ext_kbd_bottom_row_ng_no_apo.xml" to "bottom row style, inventory loops over every style",
        "ime/app/src/main/res/xml/ext_kbd_bottom_row_regular.xml" to "bottom row style, inventory loops over every style",
        "ime/app/src/main/res/xml/ext_kbd_bottom_row_regular_with_voice.xml" to "bottom row style, inventory loops over every style",
    )

    private val excluded = mapOf(
        "ime/app/src/main/res/xml/symbols.xml" to "the engine's own symbols page; Mirza shows mirza_symbols_* on every language (the inventory test prints the page ids)",
        "ime/app/src/main/res/xml/symbols_alt_16keys.xml" to "16-key layout, not offered by Mirza",
        "ime/app/src/main/res/xml/ext_kbd_top_row_numbers_alt.xml" to "number row style Mirza does not use (it switches the number row on or off only)",
        "addons/languages/arabic/pack/src/main/res/xml/aosp.xml" to "other Arabic layout; Mirza offers only arabic_qwerty (MirzaLanguages)",
        "addons/languages/arabic/pack/src/main/res/xml/linux.xml" to "other Arabic layout; not offered",
        "addons/languages/arabic/pack/src/main/res/xml/lulua.xml" to "other Arabic layout; not offered",
        "addons/languages/arabic/pack/src/main/res/xml/swiftkey.xml" to "other Arabic layout; not offered",
        "addons/languages/english/pack/src/main/res/xml/colemak.xml" to "other English layout; Mirza offers only qwerty",
        "addons/languages/english/pack/src/main/res/xml/halmak.xml" to "other English layout; not offered",
        "addons/languages/english/pack/src/main/res/xml/minimal_qwerty.xml" to "other English layout; not offered",
        "addons/languages/english/pack/src/main/res/xml/qwerty_with_symbols.xml" to "other English layout; not offered",
        "addons/languages/english/pack/src/main/res/xml/qwertz_symbols.xml" to "other English layout; not offered",
        "addons/languages/english/pack/src/main/res/xml/terminal.xml" to "other English layout; not offered",
        "addons/languages/english/pack/src/main/res/xml/workman.xml" to "other English layout; not offered",
    )

    private fun layoutFiles(): List<File> {
        val dirs = listOf(File(root, "ime/app/src/main/res/xml"), File(root, "mirza/src/main/res/xml")) +
            (File(root, "addons/languages").listFiles()?.map { File(it, "pack/src/main/res/xml") } ?: emptyList())
        return dirs.flatMap { it.listFiles { f -> f.extension == "xml" }?.toList() ?: emptyList() }.sortedBy { it.path }
    }

    /** The text of the `<Key>` elements of [file], comments removed, that type or show a bracket. */
    private fun bracketKeys(file: File): List<String> {
        val text = file.readText().replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        val out = ArrayList<String>()
        for (m in Regex("<Key\\b[^>]*?/?>", RegexOption.DOT_MATCHES_ALL).findAll(text)) {
            val key = m.value
            val codes = Regex("android:codes=\"([^\"]*)\"").find(key)?.groupValues?.get(1).orEmpty().split(',').map { it.trim() }
            val attrs = listOf("popupCharacters", "keyLabel", "keyOutputText", "text", "typedText", "keyLabelShifted")
            val hasBracketText = attrs.any { a -> Regex("(?:android|ask):$a=\"([^\"]*)\"").find(key)?.groupValues?.get(1)?.let { v -> v.contains('(') || v.contains(')') || v.contains("\\u0028") || v.contains("\\u0029") } == true }
            if ("40" in codes || "41" in codes || hasBracketText) out += key.replace(Regex("\\s+"), " ")
        }
        return out
    }

    @Test
    fun `every layout file with a bracket key is covered by the matrix or left out for a reason`() {
        val files = layoutFiles()
        assertTrue("the layout folders are found from ${root.path}: ${files.size} files", files.size > 100)
        val unknown = ArrayList<String>()
        val seen = HashSet<String>()
        for (f in files) {
            val rel = f.relativeTo(root).path
            val keys = bracketKeys(f)
            if (keys.isEmpty()) continue
            seen += rel
            if (rel !in covered && rel !in excluded) unknown += "$rel (${keys.size} key(s) with a bracket, e.g. ${keys.first().take(160)})"
        }
        assertTrue("layout files with a bracket key that no list names (add them to covered with the test that checks them, or to excluded with a reason):\n" + unknown.joinToString("\n"), unknown.isEmpty())
        // A listed file that no longer has a bracket key (or no longer exists) is a stale entry: the lists stay true.
        val stale = (covered.keys + excluded.keys).filter { it !in seen }
        assertTrue("entries that name a file with no bracket key now (remove them): $stale", stale.isEmpty())
        assertTrue("a file is either covered or excluded, not both: ${covered.keys.intersect(excluded.keys)}", covered.keys.intersect(excluded.keys).isEmpty())
    }
}
