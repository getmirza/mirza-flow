package app.getmirza.keyboard.full

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.QualityHub
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Review of 1.2.6 (20 Dec 2026): the detailed trace needs the stats choice and an answered question. */
@RunWith(RobolectricTestRunner::class)
@Config(application = MirzaBackspaceTest.TestApp::class, sdk = [34])
class MirzaQualityGateTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `an update does not send the detailed trace before the question is answered`() {
        Prefs.detailDefault = true
        val p = Prefs(context)
        p.qualityStats = true
        p.qualityNoticeShown = false
        QualityHub.refresh(context)
        assertFalse(QualityHub.detailActive)
        p.qualityNoticeShown = true
        QualityHub.refresh(context)
        assertFalse(QualityHub.detailActive)
    }

    @Test
    fun `a person who turned the stats off never gets the detailed trace`() {
        Prefs.detailDefault = true
        val p = Prefs(context)
        p.qualityNoticeShown = true
        p.qualityStats = false
        QualityHub.refresh(context)
        assertFalse(QualityHub.detailActive)
    }

    @Test
    fun `legacy consent cannot turn on key collection`() {
        Prefs.detailDefault = true
        val p = Prefs(context)
        p.qualityNoticeShown = false
        QualityHub.setConsent(context, true)
        p.qualityDetail = true
        QualityHub.refresh(context)
        assertFalse(QualityHub.detailActive)
        QualityHub.setConsent(context, false)
        assertFalse(QualityHub.detailActive)
    }

    @Test
    fun `upgrade preserves a prior opt out until explicitly changed`() {
        val old = context.getSharedPreferences("mirza_flow", 0)
        old.edit().putBoolean("mirza_quality_stats", false).apply()
        val p = Prefs(context)
        assertFalse(p.qualityStats)
        p.qualityStats = true
        org.junit.Assert.assertTrue(p.qualityStats)
    }
}
