package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Test

/** The tables' completions of the word being typed, ranked by the next-word model ([MirzaNextWordLm.toRank], [MirzaNextWordLm.ranked]). */
class MirzaCompletionLmTest {
    // The engine's strip while «خو» is typed: the typed word, the word space writes («خوب»), then the tables' words.
    private val list = listOf<CharSequence>("خو", "خوب", "خواب", "خوبی", "خودم", "حق")

    @Test
    fun theWordsToRankAreTheModelsWordsThenTheTablesCompletions() {
        // Not the typed word, not the word space writes, not a correction that does not start with the letters typed.
        assertEquals(listOf("خوبی", "خواب", "خودم"), MirzaNextWordLm.toRank(list, 1, "خو", listOf("خوبی")))
        // After a finished word there is nothing typed to complete: the model's words only.
        assertEquals(listOf("سلام"), MirzaNextWordLm.toRank(listOf("و", "که"), -1, "", listOf("سلام")))
    }

    @Test
    fun theModelsScoresOrderThemAndTheStripKeepsTheTypedWordAndTheWordSpaceWrites() {
        val words = MirzaNextWordLm.toRank(list, 1, "خو", listOf("خوبی"))
        val ranked = MirzaNextWordLm.ranked(words, doubleArrayOf(-6.0, -9.0, -2.0))
        assertEquals(listOf("خودم", "خوبی", "خواب"), ranked)
        assertEquals(listOf("خو", "خوب", "خودم", "خوبی", "خواب", "حق"), MirzaNextWordLm.merge(list, 1, "خو", ranked).map { it.toString() })
    }

    @Test
    fun withoutScoresTheModelsOwnWordsStayAsBefore() {
        val words = MirzaNextWordLm.toRank(list, 1, "خو", listOf("خوبی"))
        // No answer in time: the model's own words only, as before this change.
        assertEquals(listOf("خوبی"), MirzaNextWordLm.ranked(words, null, own = 1))
        // A word the model cannot score goes after the scored ones.
        assertEquals(listOf("خواب", "خوبی", "خودم"), MirzaNextWordLm.ranked(words, doubleArrayOf(-6.0, -2.0, Double.NaN)))
    }
}
