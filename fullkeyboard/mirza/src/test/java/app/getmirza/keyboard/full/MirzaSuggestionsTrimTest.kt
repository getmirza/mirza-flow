package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The strip's three places (keyboard/TYPING_BENCH.md, English): the typed word takes the first place, and a word that
 * only differs by case from a word already shown («i» typed, «I» from the dictionary) takes no place of its own.
 */
class MirzaSuggestionsTrimTest {
    private fun trim(words: List<String>, highlighted: Int) =
        MirzaSuggestionsPolicy.trim(words, highlighted).let { it.suggestions.map { s -> s.toString() } to it.highlightedIndex }

    @Test
    fun aWordInAnotherCaseTakesNoSecondPlace() {
        assertEquals(listOf("i", "in", "is") to 0, trim(listOf("i", "I", "in", "is"), 0))
    }

    @Test
    fun theHighlightMovesWhenADuplicateBeforeItIsDropped() {
        assertEquals(listOf("x", "y") to 1, trim(listOf("x", "X", "y"), 2))
    }

    @Test
    fun aHighlightOnADroppedWordIsCleared() {
        assertEquals(listOf("a", "b", "c") to -1, trim(listOf("a", "b", "c", "d"), 3))
    }

    @Test
    fun theStripStaysAtThreeWordsWithoutDuplicates() {
        assertEquals(listOf("a", "b", "c") to 1, trim(listOf("a", "b", "c", "d"), 1))
    }

    @Test
    fun aHighlightOnACaseTwinMovesToTheWordKeptInItsPlace() {
        // Space commits the highlighted word: when that word is the dropped twin, the kept word takes the highlight.
        assertEquals(listOf("i", "in", "is") to 0, trim(listOf("i", "I", "in", "is"), 1))
    }

    @Test
    fun twoEntriesWithTheSameTextBothKeepTheirPlace() {
        // Two saved texts masked alike («••••9012») are different texts: each keeps its place (review of #85, finding 3).
        assertEquals(listOf("••••9012", "••••9012", "x") to 0, trim(listOf("••••9012", "••••9012", "x"), 0))
    }
}
