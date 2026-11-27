package app.getmirza.qalam

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every Persian text the user can read has its English beside it (plan step 10ب, owner 5 Nov: «همه‌ی صفحات دو زبان را
 * داشته باشند»). Reads the sources of both apps and the shared part, and fails when a Persian string literal is
 * neither inside tr("fa", "en"), nor half of a ("فارسی", "English") pair given to an enum or a constructor, nor on the
 * list of Persian that stays Persian on purpose (scripts/i18n/keep.txt: text for the server, patterns that read
 * Persian, the word «فارسی» itself). A new screen written with only Persian fails here, before anyone sees it.
 */
class EnglishCoverageTest {
    private val literal = Regex("\"((?:[^\"\\\\\\n]|\\\\.)*)\"")
    private val persian = Regex("[\\u0600-\\u06FF]")
    private val pair = Regex("tr\\(\\s*\"(?:[^\"\\\\\\n]|\\\\.)*\"\\s*,\\s*\"(?:[^\"\\\\\\n]|\\\\.)*\"\\s*\\)")
    private val neighbours = Regex("\"(?:[^\"\\\\\\n]|\\\\.)*[\\u0600-\\u06FF](?:[^\"\\\\\\n]|\\\\.)*\"\\s*,\\s*\"(?:[^\"\\\\\\n\\u0600-\\u06FF]|\\\\.)*\"")

    /** Files that are about Persian itself (spoken numbers, Jalali months, spoken voice commands, filler words): all of their Persian is data. */
    private val persianByNature = setOf("PersianItn.kt", "VoiceCommands.kt", "VoiceCommandRunner.kt", "KeptWords.kt")

    @Test
    fun `a pair keeps the spaces at its ends, so joined pieces do not run together`() {
        val pairParts = Regex("tr\\(\\s*\"((?:[^\"\\\\\\n]|\\\\.)*)\"\\s*,\\s*\"((?:[^\"\\\\\\n]|\\\\.)*)\"\\s*\\)")
        val roots = listOf("src/main/java", "../dictation/src/main/java", "../keyboard/src/main/java").map(::File)
        val bad = ArrayList<String>()
        for (root in roots) root.walkTopDown().filter { it.extension == "kt" }.forEach { file ->
            file.readLines().forEachIndexed { i, line ->
                for (m in pairParts.findAll(line)) {
                    val (fa, en) = m.destructured
                    if (fa.endsWith(" ") != en.endsWith(" ") || fa.startsWith(" ") != en.startsWith(" ")) bad += "${file.name}:${i + 1}: \"$fa\" / \"$en\""
                }
            }
        }
        assertTrue("Pairs whose English lost a space at an end (${bad.size}):\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test
    fun `no Persian text is left without English`() {
        val keep = File("../scripts/i18n/keep.txt").takeIf { it.isFile }?.readLines()
            ?.filter { it.isNotBlank() && !it.startsWith("#") }?.map { it.substringBefore("\t") }?.toSet().orEmpty()
        val roots = listOf("src/main/java", "../dictation/src/main/java", "../keyboard/src/main/java").map(::File)
        val missing = ArrayList<String>()
        for (root in roots) {
            root.walkTopDown().filter { it.extension == "kt" && it.name !in persianByNature }.forEach { file ->
                file.readLines().forEachIndexed { i, raw ->
                    val line = raw.trim()
                    if (line.startsWith("//") || line.startsWith("*") || line.startsWith("/*")) return@forEachIndexed
                    val code = neighbours.replace(pair.replace(raw, ""), "")
                    for (m in literal.findAll(code)) {
                        val text = m.groupValues[1]
                        if (persian.containsMatchIn(text) && text !in keep) missing += "${file.name}:${i + 1}: $text"
                    }
                }
            }
        }
        assertTrue("Persian text without English (${missing.size}):\n" + missing.take(40).joinToString("\n"), missing.isEmpty())
    }
}
