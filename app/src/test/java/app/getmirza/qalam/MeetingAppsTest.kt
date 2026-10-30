package app.getmirza.qalam

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MeetingAppsTest {
    @Test fun `known meeting and call apps are recognised`() {
        assertTrue(MeetingApps.isMeetingApp("com.google.android.apps.tachyon"))
        assertTrue(MeetingApps.isMeetingApp("ir.nasim"))
        assertTrue(MeetingApps.isMeetingApp("com.google.android.dialer"))
    }

    @Test fun `other apps and no app are not`() {
        assertFalse(MeetingApps.isMeetingApp("com.android.chrome"))
        assertFalse(MeetingApps.isMeetingApp(null))
    }

    @Test fun `the button shows only when it can be used`() {
        assertTrue(MeetingApps.shouldShowChip("ir.nasim", recording = false, dismissedFor = null))
        assertFalse(MeetingApps.shouldShowChip("ir.nasim", recording = true, dismissedFor = null))
        assertFalse(MeetingApps.shouldShowChip("ir.nasim", recording = false, dismissedFor = "ir.nasim"))
        assertTrue(MeetingApps.shouldShowChip("ir.nasim", recording = false, dismissedFor = "com.whatsapp"))
        assertFalse(MeetingApps.shouldShowChip("com.android.chrome", recording = false, dismissedFor = null))
    }
}
