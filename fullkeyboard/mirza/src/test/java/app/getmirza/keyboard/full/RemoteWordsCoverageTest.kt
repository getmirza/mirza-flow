package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every Persian text of the app can be reworded over the air (owner, 29 Dec 2026): it goes through `tr(...)`. This test
 * reads the sources and names each Persian string that does not. A new one is put in `tr`; only a string no person reads
 * (a word list, a pattern) is added to [NOT_SHOWN], and only a pair that is shown with `tr(it.fa, it.en)` to [SHOWN_LATER].
 */
class RemoteWordsCoverageTest {
    private class Text(val line: Int, val text: String, val calls: List<String>)

    @Test
    fun `every Persian text goes through tr`() {
        val missed = ArrayList<String>()
        var seen = 0
        for (root in listOf("../../dictation/src/main", "../../keyboard/src/main", "src/main")) {
            for (file in File(root).walk().filter { it.extension == "kt" }) {
                val name = file.nameWithoutExtension
                if (name in NOT_SHOWN) continue
                for (t in texts(file.readText())) {
                    seen++
                    val call = t.calls.lastOrNull().orEmpty()
                    if ("tr" in t.calls || SHOWN_LATER[name]?.let { it == "*" || call in it.split(' ') } == true || ALLOWED.any { it in t.text }) continue
                    missed += "$name.kt:${t.line}: ${t.text}"
                }
            }
        }
        assertTrue("the sources were read: $seen", seen > 1_000)
        assertEquals("put these in tr(...)", "", missed.joinToString("\n"))
    }

    @Test
    fun `the reader finds a text outside tr, and not one inside it or in a comment`() {
        val found = texts("val a = tr(\"درون\", \"in\")\n// \"توضیح\"\n/* \"توضیح\" */ val c = '\"'\nshow(\"بیرون \${tr(\"درون\")}\")\n")
        assertEquals(listOf("tr", "show"), found.map { it.calls.last() })
        assertEquals(4, found.last().line)
    }

    /** The strings of [src] with two Persian letters or more, each with the names of the calls it stands in. */
    private fun texts(src: String): List<Text> {
        val out = ArrayList<Text>()
        val calls = ArrayList<String>()
        var i = 0
        fun end(from: Int): Int {
            if (src.startsWith("\"\"\"", from)) return src.indexOf("\"\"\"", from + 3) + 3
            var k = from + 1
            while (src[k] != '"') when {
                src[k] == '\\' -> k += 2
                src.startsWith("\${", k) -> {
                    k += 2
                    var depth = 1
                    while (depth > 0) if (src[k] == '"') k = end(k) else { if (src[k] == '{') depth++ else if (src[k] == '}') depth--; k++ }
                }
                else -> k++
            }
            return k + 1
        }
        while (i < src.length) when {
            src.startsWith("//", i) -> i = src.indexOf('\n', i).let { if (it < 0) src.length else it }
            src.startsWith("/*", i) -> i = src.indexOf("*/", i) + 2
            src[i] == '\'' -> i = if (src[i + 1] == '\\') src.indexOf('\'', i + 3) + 1 else i + 3
            src[i] == '"' -> {
                val to = end(i)
                val text = src.substring(i, to)
                if (text.count { it in 'ء'..'ی' } >= 2) out += Text(src.substring(0, i).count { it == '\n' } + 1, text, calls.toList())
                i = to
            }
            src[i] == '(' -> { calls += src.substring(0, i).takeLast(60).trimEnd().takeLastWhile { it.isLetterOrDigit() || it == '_' }; i++ }
            src[i] == ')' -> { calls.removeLastOrNull(); i++ }
            else -> i++
        }
        return out
    }

    private companion object {
        /** Files whose other Persian strings are word lists, patterns and letters: read by code, not by people. */
        val NOT_SHOWN = setOf(
            "KeptWords", "PersianItn", "FieldContext", "VoiceCommands", "EndOfSpeech", "MirzaTypoFix", "MirzaHalfSpace", "MirzaWrongLanguage",
            "MirzaClipKinds", "MirzaWritingHint", "MirzaVault", "MirzaCode", "MirzaNextWordLm", "MirzaDigits", "MirzaTone", "MirzaSymbols", "Dates", "QualityHub", "PersianTidy",
        )

        /** Texts kept as data and shown with `tr`, by the call that holds them ("*": the whole file). */
        val SHOWN_LATER = mapOf(
            "AppIdentity" to "AppName", "MirzaFullKeyboardApp" to "AppName", "KeyboardApp" to "AppName", "DevReport" to "listOf",
            "TraceConsentText" to "*", "UpdateCard" to "Triple", "WaitReason" to "SERVER_DOWN NO_INTERNET NO_CREDIT SLOW_LINK",
            "MirzaAiRow" to "Target MirzaAiRow Chip", "MirzaRewrite" to "MirzaRewrite", "MirzaTranslateTargets" to "Target",
            "MirzaEmojiPanel" to "Triple", "MirzaStickers" to "listOf", "MirzaTonePage" to "mapOf to", "MirzaPrivacy" to "Line PHONE SERVER",
            "MirzaKeysSettings" to "Language MIRZA SAMSUNG GOOGLE CUSTOM PERSIAN LATIN AUTO NO_ROW BOTH_LATIN BOTH_PERSIAN",
            "MirzaPreviousKeyboard" to "SAMSUNG GBOARD SWIFTKEY IPHONE OTHER", "ServerActionState" to "SIGN_IN CANCEL",
            // Poets' names and month names stand as data beside what the person reads.
            "MirzaIranianTexts" to "setOf", "MirzaSavedTexts" to "listOf",
        )

        /** Single strings: letters, words the code looks for, a language's name in its own script, texts built of `tr` parts. */
        val ALLOWED = listOf(
            "آدرس|ادرس|نشانی", // MirzaMisses: words the code looks for in a field's label
            "\"پیام\"", "\"فارسی\"", "\"فا\"", "\"فایل بیلد\"", "ض ص ث ق", "ش س ی ب", "ظ ط ز ر", "کد ورود\\\\s", "سلام، من با میرزا", "فردا ساعت ده جلسه", "mailto:",
            "[0-9۰-۹٠-٩]", "\"في\"", "\"اب\"", "آابپتثجچ", "\"امروز\"", "\${tr(origin.fa", "\"بازنویسی نشد؛ متن شما دست نخورد\"",
        )
    }
}
