package app.getmirza.keyboard.full

import app.getmirza.keyboard.full.BidiReading.Field.FIRST_LETTER
import app.getmirza.keyboard.full.BidiReading.Field.LEFT_TO_RIGHT
import app.getmirza.keyboard.full.BidiReading.Field.RIGHT_TO_LEFT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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

    @Test
    fun `پ۱۴ on the persian keys a parenthesis key writes the other character, in a text field only`() {
        assertEquals(')'.code, MirzaParentheses.written('('.code, rtlKeys = true, FieldKind.TEXT))
        assertEquals('('.code, MirzaParentheses.written(')'.code, rtlKeys = true, FieldKind.TEXT))
        assertEquals('('.code, MirzaParentheses.written('('.code, rtlKeys = false, FieldKind.TEXT))
        assertEquals(')'.code, MirzaParentheses.written(')'.code, rtlKeys = false, FieldKind.TEXT))
        for (kind in FieldKind.values().filter { it != FieldKind.TEXT }) {
            assertEquals("$kind", '('.code, MirzaParentheses.written('('.code, rtlKeys = true, kind))
            assertEquals("$kind", ')'.code, MirzaParentheses.written(')'.code, rtlKeys = true, kind))
        }
        for (other in "[]<>{}«»ا a1۱") assertEquals(other.code, MirzaParentheses.written(other.code, rtlKeys = true, FieldKind.TEXT))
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
}
