package app.getmirza.qalam

import app.getmirza.qalam.UpdateDownloads.Phase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A stopped download must end as failed, and «به‌روزرسانی» must not wait on a download that no work runs for. */
class UpdateDownloadStopTest {
    private fun saved(phase: Phase, version: String? = "0.3.5") = UpdateDownloads.State(phase, version)

    // Item 1: WorkManager stopped the download (not the person): it did not finish and must say so.
    @Test fun `a download the system stopped while running counts as stopped mid-download`() {
        assertTrue(UpdateCheck.stoppedMidDownload(saved(Phase.DOWNLOADING), "0.3.5"))
    }

    @Test fun `a download that is not running, or is another version, is not stopped mid-download`() {
        assertFalse(UpdateCheck.stoppedMidDownload(saved(Phase.IDLE, null), "0.3.5"))
        assertFalse(UpdateCheck.stoppedMidDownload(saved(Phase.READY), "0.3.5"))
        assertFalse(UpdateCheck.stoppedMidDownload(saved(Phase.FAILED), "0.3.5"))
        assertFalse(UpdateCheck.stoppedMidDownload(saved(Phase.DOWNLOADING, "0.3.6"), "0.3.5"))
    }

    // Item 1: «به‌روزرسانی» must not wait on a saved «در حال دریافت» that no work is running for.
    @Test fun `a saved downloading state with no work behind it is stale and restarts`() {
        assertTrue(UpdateCheck.downloadIsStale(saved(Phase.DOWNLOADING), "0.3.5", workAlive = false))
    }

    @Test fun `a download that really runs, or a ready file, is not stale`() {
        assertFalse(UpdateCheck.downloadIsStale(saved(Phase.DOWNLOADING), "0.3.5", workAlive = true))
        assertFalse(UpdateCheck.downloadIsStale(saved(Phase.READY), "0.3.5", workAlive = false))
        assertFalse(UpdateCheck.downloadIsStale(saved(Phase.DOWNLOADING, "0.3.6"), "0.3.5", workAlive = false))
    }
}
