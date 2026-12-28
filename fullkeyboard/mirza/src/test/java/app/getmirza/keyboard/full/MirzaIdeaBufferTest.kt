package app.getmirza.keyboard.full

import com.anysoftkeyboard.api.KeyCodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirzaIdeaBufferTest {
    private fun MirzaIdeaBuffer.type(s: String) = s.forEach { key(it.code, false) }

    @Test fun lettersSpaceAndEnterGoIntoTheBuffer() {
        val b = MirzaIdeaBuffer()
        b.type("hi ali")
        b.key(KeyCodes.ENTER, false)
        assertEquals("hi ali\n", b.text)
    }

    @Test fun shiftMakesACapital() {
        val b = MirzaIdeaBuffer()
        b.key('a'.code, true)
        b.key('b'.code, false)
        assertEquals("Ab", b.text)
    }

    @Test fun deleteRemovesOneLetterAndAWordDeleteRemovesAWord() {
        val b = MirzaIdeaBuffer()
        b.type("one two")
        b.key(KeyCodes.DELETE, false)
        assertEquals("one tw", b.text)
        b.key(KeyCodes.DELETE_WORD, false)
        assertEquals("one ", b.text)
        val e = MirzaIdeaBuffer()
        assertTrue(e.key(KeyCodes.DELETE, false)) // empty: nothing breaks
        assertEquals("", e.text)
    }

    @Test fun persianLettersAreKept() {
        val b = MirzaIdeaBuffer()
        b.type("سلام")
        assertEquals("سلام", b.text)
    }

    @Test fun layoutKeysAreLeftToTheKeyboard() {
        val b = MirzaIdeaBuffer()
        assertFalse(b.key(KeyCodes.SHIFT, false))
        assertFalse(b.key(KeyCodes.MODE_SYMBOLS, false))
        assertEquals("", b.text)
    }
}
