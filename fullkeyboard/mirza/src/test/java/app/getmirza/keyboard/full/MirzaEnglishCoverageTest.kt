package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** The app speaks English too (owner, 31 Dec 2026): a text a person reads carries both languages. */
class MirzaEnglishCoverageTest {
    @Test
    fun noPersianTextGoesToTheScreenWithoutItsEnglish() {
        val onlyPersian = Regex("\\btr\\(\\s*\"[^\"\\n]*[آ-ی][^\"\\n]*\"\\s*(\\+\\s*\"[^\"\\n]*\"\\s*)*,?\\s*\\)")
        val found = File("src").walk()
            .filter { it.extension == "kt" && "/test" !in it.path }
            .flatMap { file -> onlyPersian.findAll(file.readText()).map { "${file.name}: ${it.value.take(60)}" } }
            // The language choice names Persian in Persian, in both languages.
            .filterNot { it == "MirzaKeysSettings.kt: tr(\"فارسی\")" }
            .toList()
        assertEquals(emptyList<String>(), found)
    }
}
