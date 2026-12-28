package app.getmirza.keyboard.full

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MirzaCodeLikeWordTest {
    @Test fun `letters ended by a digit are left as typed`() = assertTrue(MirzaCodeLikeWord.skipsCorrection('7'.code, "x "))
    @Test fun `a persian digit counts too`() = assertTrue(MirzaCodeLikeWord.skipsCorrection('۷'.code, null))
    @Test fun `letters right after a digit are left as typed`() = assertTrue(MirzaCodeLikeWord.skipsCorrection(' '.code, "ab12"))
    @Test fun `an ordinary word at a space is still corrected`() = assertFalse(MirzaCodeLikeWord.skipsCorrection(' '.code, "hello "))
    @Test fun `no separator and no text before is still corrected`() = assertFalse(MirzaCodeLikeWord.skipsCorrection(0, null))
}
