package app.getmirza.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Owner, 3 Dec (alpha70 phone): after «بررسی به‌روزرسانی» found a version and it downloads, Settings shows its progress
 * right there under the version line — an open ring with the percent — then «نصب» when it is done, or a clear
 * failure line with «دوباره».
 */
class UpdateFooterTest {
    private fun look(phase: KeyboardUpdates.Phase, percent: Int? = null) = UpdateFooter.look(KeyboardUpdates.Progress(phase, percent))

    @Test fun `nothing on offer - nothing under the version line`() {
        assertNull(look(KeyboardUpdates.Phase.NONE))
    }

    @Test fun `downloading - an open ring with the percent and no button`() {
        val l = look(KeyboardUpdates.Phase.DOWNLOADING, 45)!!
        assertEquals(45, l.ring)
        assertEquals("۴۵٪", l.percent)
        assertEquals("در حال دریافت نسخه‌ی تازه…", l.line)
        assertNull(l.button)
    }

    @Test fun `downloading with no size yet - a turning ring and no percent`() {
        val l = look(KeyboardUpdates.Phase.DOWNLOADING, null)!!
        assertEquals(UpdateFooter.TURNING, l.ring)
        assertNull(l.percent)
    }

    @Test fun `done - «نصب»`() {
        val l = look(KeyboardUpdates.Phase.READY)!!
        assertNull(l.ring)
        assertEquals("نسخه‌ی تازه دریافت شد.", l.line)
        assertEquals("نصب", l.button)
    }

    @Test fun `failed - a clear line and «دوباره»`() {
        val l = look(KeyboardUpdates.Phase.FAILED)!!
        assertNull(l.ring)
        assertEquals("دریافت نسخه‌ی تازه کامل نشد. اتصال اینترنت را بررسی کنید و دوباره امتحان کنید.", l.line)
        assertEquals("دوباره", l.button)
        assertEquals(true, l.failed)
    }

    @Test fun `a file that failed its check - said plainly, and no «دوباره» (it would fetch the same bad file)`() {
        val l = look(KeyboardUpdates.Phase.REFUSED)!!
        assertEquals("فایل نسخه‌ی تازه سالم نبود و نصب نمی‌شود. نسخه‌ی بعدی خودش می‌آید.", l.line)
        assertNull(l.button)
        assertEquals(true, l.failed)
    }

    @Test fun `a percent out of range is kept between 0 and 100`() {
        assertEquals(100, look(KeyboardUpdates.Phase.DOWNLOADING, 130)!!.ring)
        assertEquals(0, look(KeyboardUpdates.Phase.DOWNLOADING, -5)!!.ring)
    }
}
