package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * «کپی همه» on an output hands over text people paste into a chat (owner, 2026-11-16). Heading marks («### ») and
 * list dashes read as noise there; the words, the order and the tables stay exactly as written.
 */
class ReadableCopyTest {
    @Test fun headingsLoseTheirMarksAndListsGetBullets() {
        val md = "### تصمیم‌ها\n- نسخهٔ آزمایشی اول.\n* انتشار پنجشنبه.\n\n## کارها\n1. علی: آزمون"
        assertEquals("تصمیم‌ها\n• نسخهٔ آزمایشی اول.\n• انتشار پنجشنبه.\n\nکارها\n1. علی: آزمون", ReadableCopy.of(md))
    }

    @Test fun checklistsAndNestedItemsKeepTheirIndent() {
        assertEquals("☐ بلیت\n☑ هتل\n  • صبحانه", ReadableCopy.of("- [ ] بلیت\n- [x] هتل\n  - صبحانه"))
    }

    @Test fun tablesBoldAndPlainTextStayAsWritten() {
        val md = "| مسئول | کار |\n|---|---|\n| علی | آزمون |\n\nمتن **مهم** و #هشتگ"
        assertEquals(md, ReadableCopy.of(md))
    }
}
