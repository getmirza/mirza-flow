package app.getmirza.qalam

import app.getmirza.qalam.UpdateDownloads.Phase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The install the person asked for holds the offer back only while its download runs or its file is ready. */
class InstallAskTest {
    private fun saved(phase: Phase, version: String? = "0.3.5") = UpdateDownloads.State(phase, version)

    // Item 2: the «install asked» mark holds the offer back only while its download runs or its file is ready.
    @Test fun `the install asked mark holds only while its download runs or its file is ready`() {
        assertTrue(UpdateCheck.installStillAsked("0.3.5", "0.3.5", saved(Phase.DOWNLOADING)))
        assertTrue(UpdateCheck.installStillAsked("0.3.5", "0.3.5", saved(Phase.READY)))
    }

    @Test fun `an install asked mark with no download behind it does not hold the offer back`() {
        assertFalse(UpdateCheck.installStillAsked("0.3.5", "0.3.5", saved(Phase.IDLE, null)))
        assertFalse(UpdateCheck.installStillAsked("0.3.5", "0.3.5", saved(Phase.FAILED)))
        assertFalse(UpdateCheck.installStillAsked(null, "0.3.5", saved(Phase.DOWNLOADING)))
        assertFalse(UpdateCheck.installStillAsked("0.3.4", "0.3.5", saved(Phase.DOWNLOADING, "0.3.5")))
    }
}
