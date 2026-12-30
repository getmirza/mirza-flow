package app.getmirza.keyboard.full

import android.app.ApplicationExitInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class MirzaExitReportTest {
    private fun exit(at: Long, reason: Int) = MirzaExitReport.Exit(at, reason, 11)

    @Test fun `reports native crashes and freezes once, never ordinary closings`() {
        val exits = listOf(
            exit(50, ApplicationExitInfo.REASON_CRASH_NATIVE),
            exit(40, ApplicationExitInfo.REASON_LOW_MEMORY),
            exit(30, ApplicationExitInfo.REASON_ANR),
            exit(20, ApplicationExitInfo.REASON_CRASH),
            exit(10, ApplicationExitInfo.REASON_CRASH_NATIVE),
        )
        assertEquals(listOf(50L, 30L), MirzaExitReport.fresh(exits, 10).map { it.atMs })
        assertEquals(emptyList<Long>(), MirzaExitReport.fresh(exits, 50).map { it.atMs })
    }

    @Test fun `a keyboard that keeps crashing sends three at most`() {
        assertEquals(3, MirzaExitReport.fresh((1L..9L).map { exit(it, ApplicationExitInfo.REASON_CRASH_NATIVE) }, 0).size)
    }

    @Test fun `a closing from before the update is not counted against the new version`() {
        val e = exit(50, ApplicationExitInfo.REASON_CRASH_NATIVE)
        assertEquals(mapOf("closed_by" to "native_crash", "before_update" to "true"), MirzaExitReport.tags(e, 60))
        assertEquals("false", MirzaExitReport.tags(e, 40)["before_update"])
    }
}
