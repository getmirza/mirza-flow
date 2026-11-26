package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** پ۸ (A7, review 1): the slide's cursor steps on the screen, in Persian, English and mixed text, and its edges. */
class MirzaCursorSlideTest {
    private fun steps(text: String, at: Int, vararg left: Boolean): List<Int?> {
        val slide = MirzaCursorSlide(text, at)
        return left.map { slide.step(it) }
    }

    @Test
    fun `persian - left goes on in the text, right goes back`() {
        assertEquals(listOf(3), steps("سلام دوست", 2, true))
        assertEquals(listOf(1), steps("سلام دوست", 2, false))
    }

    @Test
    fun `english - left goes back, right goes on`() {
        assertEquals(listOf(1), steps("hello", 2, true))
        assertEquals(listOf(3), steps("hello", 2, false))
    }

    @Test
    fun `mixed - each word as it is shown`() {
        // «سلام hello»: shown right to left, «hello» left to right inside it.
        assertEquals(listOf(7), steps("سلام hello", 8, true))
        assertEquals(listOf(9), steps("سلام hello", 8, false))
        assertEquals(listOf(2), steps("سلام hello", 1, true))
        // English line with a Persian word: «hi سلام there».
        assertEquals(listOf(1), steps("hi سلام there", 2, true))
    }

    @Test
    fun `a slide through a whole mixed line visits every place once and stops at the edge`() {
        for (text in listOf("سلام hello دوست", "hi سلام there", "سلام دوست", "hello world", "۱۲۳ abc ۴۵۶")) {
            for (left in listOf(true, false)) {
                // From the visual edge the slide moves away from, through every place to the other edge.
                val from = MirzaCursorSlide(text, 0).let { s -> var last = 0; while (true) { last = s.step(!left) ?: break }; last }
                val slide = MirzaCursorSlide(text, from)
                val seen = mutableListOf(from)
                while (true) seen += slide.step(left) ?: break
                assertEquals("$text, left=$left: every place once: $seen", (0..text.length).toSet(), seen.toSet())
                assertEquals("$text, left=$left: no place twice: $seen", text.length + 1, seen.size)
                assertNull("stops at the edge", slide.step(left))
            }
        }
    }

    @Test
    fun `at the start and end of the field nothing moves`() {
        assertNull("Persian text end is its left edge", MirzaCursorSlide("سلام", 4).step(true))
        assertNull("Persian text start is its right edge", MirzaCursorSlide("سلام", 0).step(false))
        assertNull("English start", MirzaCursorSlide("hello", 0).step(true))
        assertNull("English end", MirzaCursorSlide("hello", 5).step(false))
        assertNull("empty field", MirzaCursorSlide("", 0).step(true))
        assertNull("empty field", MirzaCursorSlide("", 0).step(false))
    }

    @Test
    fun `the line is cut at line breaks`() {
        val (line, at) = MirzaCursorSlide.line("first\nسلام", " دوست\nlast")
        assertEquals("سلام دوست", line)
        assertEquals(4, at)
    }
}
