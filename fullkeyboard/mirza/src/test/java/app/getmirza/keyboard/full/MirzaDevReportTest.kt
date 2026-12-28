package app.getmirza.keyboard.full

import app.getmirza.qalam.DevReport
import app.getmirza.qalam.Prefs
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MirzaDevReportTest {
    private val prefs = Prefs(ApplicationProvider.getApplicationContext())

    @Test
    fun `only a developer account keeps link records, the last thirty of them`() {
        DevReport.record(prefs, mapOf("path" to "live"))
        assertEquals("", prefs.devLinks)
        prefs.developer = true
        DevReport.record(prefs, mapOf("ended_by" to "silence"))
        repeat(35) { DevReport.record(prefs, mapOf("path" to "file", "audio_s" to it, "failure_reason" to null)) }
        val lines = prefs.devLinks.lines()
        assertEquals(30, lines.size)
        assertEquals("path=file audio_s=34", lines.last().split(' ', limit = 3)[2])
    }

    @Test
    fun `a server is one line with its grade and total, and its steps under it`() {
        val probe = DevReport.Probe(code = 200, dnsMs = 120, tcpMs = 90, tlsMs = 150, answerMs = 60, totalMs = 420)
        assertEquals(
            "اصلی: خوب، ۴۲۰ میلی‌ثانیه\nپیدا کردن آدرس ۱۲۰ · وصل‌شدن ۹۰ · امن‌سازی ۱۵۰ · جواب ۶۰",
            MirzaDevReportText.server("اصلی", probe, vpn = false),
        )
        fun head(total: Long) = MirzaDevReportText.server("اصلی", probe.copy(totalMs = total), false).lines().first()
        assertTrue("متوسط" in head(500))
        assertTrue("متوسط" in head(1000))
        assertTrue("کند" in head(1001))
        assertTrue("وصل‌شدن ۹۰ (با فیلترشکن معنایی ندارد)" in MirzaDevReportText.server("اصلی", probe, vpn = true))
        val failed = DevReport.Probe(dnsMs = 120, error = "SocketTimeoutException", failedAt = "tcp", totalMs = 15000)
        assertTrue("ناموفق (وصل نشد)" in MirzaDevReportText.server("اصلی", failed, false))
    }

    @Test
    fun `a dictation reads as its time, way, result and three times`() {
        assertEquals(
            "۱۴:۴۲ — زنده، موفق\nضبط ۱۲ ثانیه · سرور ۱۱ ثانیه را شنیده بود · بعد از رها کردن ۱٫۳ ثانیه منتظر ماند",
            MirzaDevReportText.dictation("12-25 14:42:07 path=live status=ok connect_ms=300 audio_s=12 unsent_s=0 heard_s=11 finalize_ms=1300"),
        )
        // A line kept by alpha 7, without the server's count.
        assertEquals(
            "۰۹:۰۵ — با فایل، ناموفق\nضبط ۳ ثانیه",
            MirzaDevReportText.dictation("12-24 09:05:00 path=file recorded_s=3 outcome=network"),
        )
    }

    @Test
    fun `the developer screen shows plain words, keeps the technical lines folded and opens them`() {
        prefs.developer = true
        DevReport.record(prefs, mapOf("path" to "live", "status" to "ok", "audio_s" to 12))
        val activity = Robolectric.buildActivity(MirzaDevReportActivity::class.java).setup().get()
        fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
        val all = views(activity.findViewById<ViewGroup>(android.R.id.content)).filterIsInstance<TextView>()
        assertTrue(all.any { "ضبط ۱۲ ثانیه" in it.text })
        val details = all.single { "audio_s=12" in it.text }
        assertEquals(View.GONE, details.visibility)
        all.single { it.text.toString() == "جزئیات فنی" }.performClick()
        assertEquals(View.VISIBLE, details.visibility)
    }
}
