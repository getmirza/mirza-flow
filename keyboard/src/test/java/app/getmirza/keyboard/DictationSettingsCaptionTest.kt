package app.getmirza.keyboard

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Owner, 4 Dec: the full keyboard's «تنظیمات دیکته» row said «حباب», but that build has no bubble. */
class DictationSettingsCaptionTest {
    @Test fun `without the floating button the caption does not name the bubble`() {
        val caption = dictationSettingsCaption(bubble = false)
        assertFalse(caption, caption.contains("حباب") || caption.contains("Bubble", ignoreCase = true))
        assertTrue(caption, caption.contains("مرتب‌سازی") || caption.contains("cleanup"))
    }

    @Test fun `with the floating button the caption names it`() {
        val caption = dictationSettingsCaption(bubble = true)
        assertTrue(caption, caption.contains("حباب") || caption.contains("Bubble"))
    }
}
