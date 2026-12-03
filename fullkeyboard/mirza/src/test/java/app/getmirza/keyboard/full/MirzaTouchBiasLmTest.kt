package app.getmirza.keyboard.full

import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The next-word model's next-letter odds blended into the touch areas' letter table ([MirzaTouchBias.setModelRow]). */
class MirzaTouchBiasLmTest {
    // A small table: three letters, the same row for every context (no preference).
    private val table = MirzaTouchTable.parse("fa\t*\tبتخ\nfa\t\t0,0,0\nfa\tس\t0,0,0\n")

    private fun bias() = MirzaTouchBias().also {
        it.table = table
        it.language = "fa"
        it.setContext("", 0, wordStart = true)
    }

    @Test
    fun theModelsNextLetterOddsFromItsWords() {
        // The model's words after «سلام» at the start of a word: «خوبی» and «خوب» start with «خ», «تو» with «ت».
        val odds = MirzaTouchBias.nextLetters(table.language("fa")!!, "", listOf("خوبی" to -1.0, "خوب" to -2.0, "تو" to -3.0))!!
        assertTrue("خ likelier than ت: ${odds.toList()}", odds[2] > odds[1])
        assertTrue("ت likelier than ب, which no word has: ${odds.toList()}", odds[1] > odds[0])
        // The letters typed so far are skipped; a word that ends there gives no next letter; a half-space is not a letter.
        val after = MirzaTouchBias.nextLetters(table.language("fa")!!, "خو", listOf("خو" to -1.0, "خوب" to -2.0, "خو‌ت" to -9.0))!!
        assertTrue(after[0] > after[1])
        assertEquals(null, MirzaTouchBias.nextLetters(table.language("fa")!!, "خو", listOf("خو" to -1.0)))
    }

    @Test
    fun theModelsRowMovesTheAreasOnlyForTheWordItWasMadeFor() {
        val b = bias()
        assertEquals(MirzaTouchAreas.ON, b.prepare())
        assertEquals(0f, b.bias('خ'.code), 1e-6f)
        b.setModelRow("", floatArrayOf(-2f, 0f, 3f))
        assertEquals(MirzaTouchAreas.ON, b.prepare())
        assertTrue("خ grows: ${b.bias('خ'.code)}", b.bias('خ'.code) > 0f)
        assertTrue("ب shrinks: ${b.bias('ب'.code)}", b.bias('ب'.code) < 0f)
        // Another letter was typed: the row was for the word before it, the table alone again.
        b.setContext("س", 1, wordStart = true)
        b.prepare()
        assertEquals(0f, b.bias('خ'.code), 1e-6f)
    }

    @Test
    fun theShiftKeepsItsMaximumAndAFieldWithoutTheAreasStaysOff() {
        val b = bias()
        b.setModelRow("", floatArrayOf(-50f, 0f, 50f))
        b.prepare()
        assertTrue(b.bias('خ'.code) <= 1f && b.bias('ب'.code) >= -1f)
        b.fieldAllows = false
        assertEquals(MirzaTouchAreas.OFF, b.prepare())
    }
}
