package app.getmirza.qalam

import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The undo notice names the window from [DictationController.UNDO_MS] (owner, 28 Nov: one second, not three). */
class UndoWindowTextTest {
    @Before fun language() { AppLanguage.current = Lang.FA }
    // AppLanguage is process-wide: leave it as the other tests expect it (Persian, the default).
    @After fun restoreLanguage() { AppLanguage.current = Lang.FA }

    @Test fun `the notice says the undo window in Persian digits from UNDO_MS`() {
        val text = undoWindowText(DictationController.UNDO_MS)
        assertTrue(text, text.contains("تا ۱ ثانیه"))
        assertFalse(text, text.contains("۳"))
    }

    @Test fun `the English notice says one second and never three`() {
        AppLanguage.current = Lang.EN
        val text = undoWindowText(DictationController.UNDO_MS)
        assertTrue(text, text.contains("within 1 second"))
        assertFalse(text, text.contains("3"))
    }

    @Test fun `the notice follows the window when it changes`() {
        assertTrue(undoWindowText(3_000L).contains("تا ۳ ثانیه"))
    }
}
