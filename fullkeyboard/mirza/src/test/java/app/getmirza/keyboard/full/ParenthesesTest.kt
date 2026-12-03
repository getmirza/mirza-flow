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

    // Owner, 2 Dec (emulator, Chrome's address bar): «سلام (خوبی)» came out reversed. An address bar is mostly a
    // search box; after a Persian word the key writes the shape it shows, as in a text field.
    @Test
    fun `پ۱۴ in an address bar a parenthesis after a persian word writes the shape it shows, an address stays plain`() {
        assertEquals(')'.code, MirzaParentheses.written('('.code, rtlKeys = true, FieldKind.URL, persianBefore = true))
        assertEquals('('.code, MirzaParentheses.written(')'.code, rtlKeys = true, FieldKind.URL, persianBefore = true))
        assertEquals('('.code, MirzaParentheses.written('('.code, rtlKeys = true, FieldKind.URL, persianBefore = false))
        assertEquals('('.code, MirzaParentheses.written('('.code, rtlKeys = false, FieldKind.URL, persianBefore = true))
        for (kind in listOf(FieldKind.PASSWORD, FieldKind.EMAIL, FieldKind.PHONE, FieldKind.NUMBER, FieldKind.CARD, FieldKind.ONE_TIME_CODE)) {
            assertEquals("$kind", '('.code, MirzaParentheses.written('('.code, rtlKeys = true, kind, persianBefore = true))
        }
        assertTrue(MirzaParentheses.persianBefore("سلام "))
        assertTrue(MirzaParentheses.persianBefore("hello سلام ۱۲ "))
        assertFalse(MirzaParentheses.persianBefore("example.com/"))
        assertFalse(MirzaParentheses.persianBefore("سلام\nhello "))
        assertFalse(MirzaParentheses.persianBefore("سلام\n"))
        assertFalse(MirzaParentheses.persianBefore(""))
    }

    /**
     * Rule 1 changed by the owner, 3 Dec (not a weakening): on the Persian keys in Persian text either key opens or
     * closes by the text before the cursor; the shape on the key decides only when the app gives no text.
     */
    @Test
    fun `پ۱۴ on the persian keys either parenthesis key opens or closes by the text before it`() {
        for (key in listOf('('.code, ')'.code)) {
            fun w(before: String, kind: FieldKind = FieldKind.TEXT, persianBefore: Boolean = false) =
                MirzaParentheses.written(key, rtlKeys = true, kind, persianBefore, before).toChar()
            assertEquals("start of the field", '(', w(""))
            assertEquals("after a space", '(', w("سلام "))
            assertEquals("start of a line", '(', w("سلام\n"))
            assertEquals("after an opening bracket", '(', w("سلام ("))
            assertEquals("after a word, one open", ')', w("سلام (خوب"))
            assertEquals("nested", ')', w("سلام ((خوب)"))
            assertEquals("after a space while one is open", ')', w("سلام (خوب "))
            assertEquals("all closed, after a space", '(', w("سلام (خوب) "))
            assertEquals("a list marker", ')', w("الف"))
            assertEquals("a list marker on a new line", ')', w("سلام\n۱"))
            assertEquals("a lone closing one after a word", ')', w("من"))
            assertEquals("a bracket open on an earlier line does not count", '(', w("(سلام\n"))
            assertEquals("after the keyboard's mark and its bracket", ')', w("${MirzaParentheses.RLM}(hello"))
            assertEquals("address bar after a persian word", '(', w("سلام ", FieldKind.URL, persianBefore = true))
            assertEquals("address bar, an address", key.toChar(), w("example.com/", FieldKind.URL))
            assertEquals("english keys", key.toChar(), MirzaParentheses.written(key, rtlKeys = false, FieldKind.TEXT, before = "سلام ").toChar())
            assertEquals("password", key.toChar(), MirzaParentheses.written(key, rtlKeys = true, FieldKind.PASSWORD, before = "سلام ").toChar())
        }
        for (other in "[]<>{}«»") assertEquals(other.code, MirzaParentheses.written(other.code, rtlKeys = true, FieldKind.TEXT, before = "سلام "))
    }

    /** Without the text before the cursor (the app gives none) the shape on the key still decides. */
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
}
