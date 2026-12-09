package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.BidiReading.Field.FIRST_LETTER
import app.getmirza.keyboard.full.BidiReading.Field.LEFT_TO_RIGHT
import app.getmirza.keyboard.full.BidiReading.Field.RIGHT_TO_LEFT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec پ۱۴ (owner, 27 Nov): the parenthesis rules of [MirzaParentheses], and the table of what a reader sees for the
 * text the keyboard writes (keyboard/PARENTHESES.md). The same cases typed through the real keyboard are in
 * [MirzaParenthesesTest].
 */
class ParenthesesTest {
    private val rlm = "‏"

    // ---- what a reader sees of a written text ----

    @Test
    fun `پ۱۴ persian text with parentheses reads right in an ordinary field without any mark`() {
        for (text in listOf(
            "سلام (Google) خوبی",
            "قیمت (۲۰۰ تومان)",
            "سلام (دنیا)",
            "سلام (Google)",
            "سلام (۲۰۰)",
            "الف)",
            "سلام Google (test) خوبی",
            "(سلام) دنیا",
        )) {
            assertEquals("ordinary field: $text", text, BidiReading.fromRight(text, FIRST_LETTER))
            assertEquals("right-to-left field: $text", text, BidiReading.fromRight(text, RIGHT_TO_LEFT))
        }
    }

    @Test
    fun `پ۱۴ an english sentence with a persian word in parentheses reads right`() {
        val text = "Hello (سلام) world"
        assertEquals(text, BidiReading.fromLeft(text, FIRST_LETTER))
        assertEquals(text, BidiReading.fromLeft(text, LEFT_TO_RIGHT))
    }

    @Test
    fun `پ۱۴ a persian line that starts with a latin word in parentheses needs the mark in an ordinary field`() {
        val text = "(test) سلام"
        assertEquals("without a mark the line turns left to right: the latin word lands at the left, after the persian word", "سلام(test) ", BidiReading.fromRight(text, FIRST_LETTER))
        assertEquals("with the mark before the parenthesis it reads as written", text, BidiReading.fromRight(rlm + text, FIRST_LETTER))
        assertEquals("a right-to-left field needs none", text, BidiReading.fromRight(text, RIGHT_TO_LEFT))
        assertEquals("and the mark does no harm there", text, BidiReading.fromRight(rlm + text, RIGHT_TO_LEFT))
    }

    @Test
    fun `پ۱۴ persian text in a field fixed left to right - what is right and what no mark can mend`() {
        // Right: the pair holds Persian or digits, so both parentheses turn with the Persian text.
        for (text in listOf("قیمت (۲۰۰ تومان)", "سلام (دنیا)", "سلام (۲۰۰)")) {
            assertEquals(text, BidiReading.fromRight(text, LEFT_TO_RIGHT))
        }
        // Known limits (PARENTHESES.md): a Latin word in such a line is out of place with or without parentheses, and
        // a mark next to the parenthesis does not mend it; the line itself would have to turn.
        assertEquals("خوبی (Google) سلام", BidiReading.fromRight("سلام (Google) خوبی", LEFT_TO_RIGHT))
        assertEquals("خوبی Google سلام", BidiReading.fromRight("سلام Google خوبی", LEFT_TO_RIGHT))
        assertNotEquals("سلام (Google) خوبی", BidiReading.fromRight("سلام $rlm(Google)$rlm خوبی", LEFT_TO_RIGHT))
        // A line that ends with a lone «)»: it lands at the far right. A mark after it would mend it here and be a
        // stray mark in every other field; the keyboard cannot see which field it is in.
        assertEquals(")الف", BidiReading.fromRight("الف)", LEFT_TO_RIGHT))
    }

    // ---- the rules ----

    /**
     * Rule 1, changed by the owner on 4 Dec 2026 (not a weakening; it replaces the shape rule and the 3 Dec context
     * rule): the key labelled «(» always stores U+0028 and the key labelled «)» always U+0029. So «سلام (خوبی)» is
     * stored in the order a writer presses the keys, and a right-to-left line draws the opening one as «)» at the
     * right of the enclosed word: the Persian shape.
     */
    @Test
    fun `پ۱۴ the stored opening and closing parentheses read right and are drawn in the persian shape`() {
        val text = "سلام (خوبی)"
        assertEquals('('.code, text.codePointAt(5))
        assertEquals(')'.code, text.codePointAt(10))
        for (f in listOf(FIRST_LETTER, RIGHT_TO_LEFT, LEFT_TO_RIGHT)) assertEquals("$f", text, BidiReading.fromRight(text, f))
        assertEquals("U+0028 is drawn «)» at the right of the word", ')', BidiReading.shape(text, 5, FIRST_LETTER))
        assertEquals("U+0029 is drawn «(» at its left", '(', BidiReading.shape(text, 10, FIRST_LETTER))
    }

    /**
     * Case 14 (owner, 7 Dec 2026, replaces the 4 Dec rule): on right-to-left keys in ordinary text the key labelled «(»
     * stores U+0029 and the key labelled «)» stores U+0028, so a right-to-left line draws the shape on the key. In the
     * finished sentence the pair now faces outward; the owner accepted it knowingly (the setting goes back).
     */
    @Test
    fun `پ۱۴ the key shape rule stores the other parenthesis on right-to-left keys and reads in the typed order`() {
        assertEquals(')'.code, MirzaParentheses.written('('.code, swapped = true))
        assertEquals('('.code, MirzaParentheses.written(')'.code, swapped = true))
        assertEquals("not swapped: what the key shows", '('.code, MirzaParentheses.written('('.code, swapped = false))
        assertEquals(')'.code, MirzaParentheses.written(')'.code, swapped = false))
        for (c in "[]{}<>«»a۱ ") assertEquals("only parentheses change: «$c»", c.code, MirzaParentheses.written(c.code, swapped = true))
        // The opening key, a word, the closing key: stored ")خوبی(" after «سلام »; the pair is drawn «(» at the right and
        // «)» at the left of the word (outward), and the order of the reading is the typed order.
        val text = "سلام )خوبی("
        assertEquals('(', BidiReading.shape(text, 5, FIRST_LETTER))
        assertEquals(')', BidiReading.shape(text, 10, FIRST_LETTER))
        for (f in listOf(FIRST_LETTER, RIGHT_TO_LEFT)) assertEquals("$f", text, BidiReading.fromRight(text, f))
    }

    @Test
    fun `پ۱۴ the brackets of a text key are swapped one by one and nothing else changes`() {
        assertEquals("a)b(c", MirzaParentheses.writtenText("a(b)c", opening = true, closing = true).toString())
        assertEquals(")(", MirzaParentheses.writtenText("()", opening = true, closing = true).toString())
        assertEquals("no bracket: the same text", "سلام [x]", MirzaParentheses.writtenText("سلام [x]", opening = true, closing = true).toString())
        // Review 2 of 9 Dec 2026: «(» and «)» in a text key each follow their own key's rule.
        assertEquals("a(b(c", MirzaParentheses.writtenText("a(b)c", opening = false, closing = true).toString())
        assertEquals("a)b)c", MirzaParentheses.writtenText("a(b)c", opening = true, closing = false).toString())
    }

    @Test
    fun `پ۱۴ the mark is wanted before the character the opening key stored, whichever it is`() {
        assertTrue(MirzaParentheses.opensLine(")", ')'))
        assertTrue(MirzaParentheses.opensLine("سلام\n)", ')'))
        assertFalse("the character written is the one that counts", MirzaParentheses.opensLine("(", ')'))
        assertFalse(MirzaParentheses.opensLine(")", '('))
        assertFalse("a persian letter already turned the line", MirzaParentheses.opensLine("سلام )", ')'))
        assertTrue(MirzaParentheses.endsWithMarked("$rlm)"))
        assertFalse(MirzaParentheses.endsWithMarked(")"))
    }

    @Test
    fun `پ۱۴ the mark is wanted only for an opening parenthesis with no letter before it in its line`() {
        assertTrue(MirzaParentheses.opensLine("("))
        assertTrue(MirzaParentheses.opensLine("سلام\n("))
        assertTrue(MirzaParentheses.opensLine("hello\n۱. ("))
        assertTrue("digits and signs have no direction of their own", MirzaParentheses.opensLine("12 - ("))
        assertFalse("a persian letter already turned the line", MirzaParentheses.opensLine("سلام ("))
        assertFalse("a latin letter before it: an english line", MirzaParentheses.opensLine("hello ("))
        assertFalse("already marked", MirzaParentheses.opensLine("$rlm("))
        assertFalse("not after an opening parenthesis", MirzaParentheses.opensLine("سلام"))
        assertFalse(MirzaParentheses.opensLine(")"))
        assertFalse(MirzaParentheses.opensLine(""))
        assertFalse("the start of the line is out of sight: not known", MirzaParentheses.opensLine("1".repeat(MirzaParentheses.LOOK_BEHIND - 1) + "("))
    }

    @Test
    fun `پ۱۴ a mark and its parenthesis are told apart from a plain parenthesis for the backspace`() {
        assertTrue(MirzaParentheses.endsWithMarked("$rlm("))
        assertTrue(MirzaParentheses.endsWithMarked("سلام\n$rlm("))
        assertFalse(MirzaParentheses.endsWithMarked("("))
        assertFalse(MirzaParentheses.endsWithMarked("$rlm(t"))
        assertFalse(MirzaParentheses.endsWithMarked(rlm))
        assertFalse(MirzaParentheses.endsWithMarked(""))
    }

    /** Review 1, finding 9: a line ends where the layout starts a new paragraph (class B: \n, \r, U+0085, U+2029). */
    @Test
    fun `پ۱۴ a line starts after every paragraph end, not after a line break inside a paragraph`() {
        for (end in "\n\r\u0085\u2029") assertTrue("U+%04X".format(end.code), MirzaParentheses.opensLine("سلام$end("))
        // U+2028 breaks the line and not the paragraph: the Persian word before it still gives the direction, so the
        // parenthesis stays in a right-to-left stretch and the Latin word reads in its place without a mark.
        val text = "سلام\u2028(hello) خوبی"
        assertEquals(1, java.text.Bidi(text, java.text.Bidi.DIRECTION_DEFAULT_LEFT_TO_RIGHT).getLevelAt(5))
        assertEquals(text, BidiReading.fromRight(text, FIRST_LETTER))
        assertFalse(MirzaParentheses.opensLine("سلام\u2028("))
    }

    @Test
    fun `پ۱۴ only a mark the keyboard wrote in this session of the field is its own`() {
        val marks = MirzaParentheses.OwnMarks()
        assertFalse(marks.any(1))
        marks.wrote(5, session = 1)
        marks.wrote(40, session = 1)
        assertTrue(marks.any(1))
        assertFalse("another place", marks.take(6, session = 1))
        assertFalse("another session of the field: nothing is known any more", marks.take(5, session = 2))
        assertFalse(marks.any(1))
        marks.wrote(5, session = 2)
        assertTrue(marks.take(5, session = 2))
        assertFalse("taken once", marks.take(5, session = 2))
        repeat(100) { marks.wrote(it, session = 3) }
        assertTrue("the newest are kept", marks.take(99, session = 3))
        assertFalse("the oldest are forgotten", marks.take(0, session = 3))
    }

    @Test
    fun `پ۱۴ an opening bracket or quote is told by its own class, not by its shape`() {
        for (c in "([{«“‘‹\uFD3F") assertTrue("«$c» opens", MirzaParentheses.opens(c.code))
        // A closing bracket, and what stands before a word in ordinary text.
        for (c in ")]}»”’›\uFD3E،,.:؛!؟-'\" aا۱1\n\u200C\u200F") assertFalse("«$c» does not open", MirzaParentheses.opens(c.code))
    }

    /**
     * Review 3 of ae70ac73, finding 1: the closing key after a stretch of the other direction writes the bracket and a
     * direction mark when no bracket alone is right at the line's end, before either script and after a full stop.
     * Where a bracket alone is right, or marks are not allowed (an address field), no mark.
     */
    @Test
    fun `پ۱۴ a closing bracket after a stretch of the other direction takes the mark that keeps the pair together`() {
        fun choice(before: String, rtlKeys: Boolean, marks: Boolean = true) = MirzaParentheses.choice(before, ')'.code, rtlKeys, marks)!!
        fun closing(c: MirzaParentheses.Choice) = "${MirzaParentheses.written(')'.code, c.swapped).toChar()}${c.mark ?: ""}"
        assertEquals("Google سرویس (جیمیل)", "(\u200F", closing(choice("Google سرویس )جیمیل", rtlKeys = true)))
        assertEquals("سلام (hello)", "(\u200F", closing(choice("سلام )hello", rtlKeys = false)))
        assertEquals("hi سلام)", ")\u200E", closing(choice("hi سلام", rtlKeys = true)))
        assertNull("print(x): the pair is right alone", choice("تابع print(x", rtlKeys = false).mark)
        assertNull("a Persian pair: no stretch of the other direction", choice("سلام )خوبی", rtlKeys = true).mark)
        assertNull("no mark where marks are not written", choice("Google سرویس )جیمیل", rtlKeys = true, marks = false).mark)
        assertTrue(MirzaParentheses.endsWithClosingMark("x(\u200F"))
        assertTrue(MirzaParentheses.endsWithClosingMark("x)\u200E"))
        assertFalse(MirzaParentheses.endsWithClosingMark("\u200F("))
        assertFalse(MirzaParentheses.endsWithClosingMark("x\u200F"))
    }
}
