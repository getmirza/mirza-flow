package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Owner, 3 Dec («اشتراک‌ها»: "here I must see my offline models and my options"): each offline model shows its state —
 * on the phone, downloadable, or downloading with a circular progress — and its actions: download, delete, «ارسال به
 * گوشی دیگر» for shareable ones, and choosing the one that is used.
 */
class OfflineRowLookTest {
    private fun look(
        onPhone: Boolean = false, active: Boolean = false, offlineMode: Boolean = true, coming: Boolean = false,
        fraction: Float? = null, keptMb: Int = 0, fits: Boolean = true, otherBusy: Boolean = false, shareable: Boolean = false,
    ) = OfflineRowLook.look(onPhone, active, offlineMode, coming, fraction, keptMb, fits, otherBusy, shareable)

    @Test fun `on the phone and used, with offline on - «فعال», shareable ones can be sent`() {
        val l = look(onPhone = true, active = true, shareable = true)
        assertEquals("فعال", l.tag)
        assertNull(l.ring)
        assertEquals(listOf(OfflineRowLook.Action.SHARE), l.actions)
    }

    @Test fun `on the phone and chosen while dictation is online - «انتخاب‌شده», not «فعال»`() {
        assertEquals("انتخاب‌شده", look(onPhone = true, active = true, offlineMode = false).tag)
    }

    @Test fun `on the phone, not used - it can be chosen, deleted, and sent when shareable`() {
        val l = look(onPhone = true, shareable = true)
        assertEquals("دانلود شده", l.tag)
        assertEquals(listOf(OfflineRowLook.Action.USE, OfflineRowLook.Action.DELETE, OfflineRowLook.Action.SHARE), l.actions)
        assertEquals(listOf(OfflineRowLook.Action.USE, OfflineRowLook.Action.DELETE), look(onPhone = true, shareable = false).actions)
    }

    @Test fun `not on the phone - it can be downloaded`() {
        val l = look()
        assertNull(l.tag)
        assertEquals(listOf(OfflineRowLook.Action.DOWNLOAD), l.actions)
    }

    @Test fun `downloading - a circular progress with the percent, and stop`() {
        val l = look(coming = true, fraction = 0.4f)
        assertEquals(40, l.ring)
        assertEquals("٪۴۰", l.tag)
        assertEquals(listOf(OfflineRowLook.Action.STOP), l.actions)
        assertEquals(OfflineRowLook.TURNING, look(coming = true, fraction = null).ring)
    }

    @Test fun `half downloaded - continue or delete, and another download running - wait`() {
        assertEquals(listOf(OfflineRowLook.Action.DELETE, OfflineRowLook.Action.CONTINUE), look(keptMb = 30).actions)
        assertEquals("نیمه‌کاره", look(keptMb = 30).tag)
        assertEquals(emptyList<OfflineRowLook.Action>(), look(otherBusy = true).actions)
    }

    @Test fun `too heavy for this phone - said, and no download`() {
        val l = look(fits = false)
        assertEquals("برای این گوشی سنگین است", l.tag)
        assertEquals(emptyList<OfflineRowLook.Action>(), l.actions)
    }
}
