package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Test

class MirzaStartedPhraseTest {
    private fun offer(typed: String, list: List<String>, index: Int = -1): Pair<List<String>, Int> {
        val l = list.map { it as CharSequence }.toMutableList()
        val i = MirzaHalfSpace.offerStartedPhrase(typed, l, index)
        return l.map { it.toString() } to i
    }

    @Test
    fun `the first letters of insha'allah offer it with its half-space`() {
        for (typed in listOf("انشا", "انشاء", "انشال", "انشالل", "انشاالله")) {
            assertEquals(typed, "ان‌شاءالله", offer(typed, listOf(typed, "انشا", "انشاء")).first.getOrNull(2))
        }
    }

    @Test
    fun `too few letters or another word change nothing`() {
        assertEquals(listOf("انش", "انشا"), offer("انش", listOf("انش", "انشا")).first)
        assertEquals(listOf("سلام"), offer("سلام", listOf("سلام")).first)
    }

    @Test
    fun `a phrase already in the list is not added twice and the chosen index follows its word`() {
        assertEquals(listOf("انشا", "ان‌شاءالله"), offer("انشا", listOf("انشا", "ان‌شاءالله")).first)
        val (list, index) = offer("انشا", listOf("انشا", "x", "y"), index = 2)
        assertEquals("ان‌شاءالله", list[2])
        assertEquals(3, index)
    }
}
