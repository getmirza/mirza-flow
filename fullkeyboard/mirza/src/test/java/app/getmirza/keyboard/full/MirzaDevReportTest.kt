package app.getmirza.keyboard.full

import app.getmirza.qalam.AppIdentity
import app.getmirza.qalam.DevReport
import app.getmirza.qalam.DevReportData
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
    fun `a comparison reads as one sentence and a table with the servers side by side`() {
        val main = DevReportData.Samples("direct", listOf(300, 340, null), List(10) { 200L })
        val iran = DevReportData.Samples("relay", listOf(90, 100, 110), List(9) { 60L } + listOf<Long?>(null))
        assertEquals(
            "سرور داخل ایران در رفت‌وبرگشت ۱۴۰ میلی‌ثانیه از سرور اصلی تندتر است.",
            MirzaDevReportText.verdict(listOf(main, iran), vpn = false),
        )
        assertTrue("فیلترشکن روشن بود" in MirzaDevReportText.verdict(listOf(main, iran), vpn = true))
        assertTrue("تفاوت دو سرور کم است" in MirzaDevReportText.verdict(listOf(main, iran.copy(rttMs = List(10) { 190L })), false))
        assertTrue("کم بود" in MirzaDevReportText.verdict(listOf(main, iran.copy(rttMs = listOf(60, 60))), false))
        assertEquals(
            "فقط سرور اصلی جواب داد.",
            MirzaDevReportText.verdict(listOf(main, iran.copy(connectMs = listOf(null), rttMs = emptyList())), false),
        )
        assertEquals(
            listOf(
                listOf("", "اصلی", "داخل ایران"),
                listOf("اتصال تازه، میانه", "۳۲۰", "۱۰۰"),
                listOf("اتصال تازه، بدترین", "۳۴۰", "۱۱۰"),
                listOf("اتصال تازه، ناموفق", "۱ از ۳", "۰ از ۳"),
                listOf("رفت‌وبرگشت، میانه", "۲۰۰", "۶۰"),
                listOf("رفت‌وبرگشت، بدترین", "۲۰۰", "۶۰"),
                listOf("رفت‌وبرگشت، ناموفق", "۰ از ۱۰", "۱ از ۱۰"),
            ),
            MirzaDevReportText.table(listOf(main, iran)),
        )
        assertEquals(
            "اینترنت همراه · با فیلترشکن · ۴ بار آزمایش",
            MirzaDevReportText.conditions(DevReportData.Conditions("cellular", vpn = true, version = "1.2.12-alpha10"), 4),
        )
    }

    @Test
    fun `the past dictations are summed up, and a test build's record names its server`() {
        val lines = listOf(
            "12-25 14:42:07 path=live status=ok finalize_ms=1000 link_stalls=0",
            "12-25 14:43:07 path=phone status=ok finalize_ms=3000 link_stalls=2",
            "12-25 14:46:07 path=file status=failed",
        )
        assertEquals(
            "۳ دیکته: ۱ بار به مدل گوشی افتاد، ۱ بار با فایل رفت، ۱ بار ناموفق بود.\n" +
                "ارتباط در ۱ دیکته از ۲ دیکته‌ای که شمرده شد گیر کرد.\n" +
                "انتظار بعد از رها کردن: میانه ۲٫۰ ثانیه، بدترین ۳٫۰ ثانیه.",
            MirzaDevReportText.summary(DevReportData.dictations(lines)),
        )
        assertEquals("", MirzaDevReportText.summary(DevReportData.dictations(emptyList())))
        assertEquals(
            "۱۲/۲۵ ۱۴:۴۲ — زنده، موفق\nسرور داخل ایران · ارتباط ۲ بار گیر کرد · ضبط ۱۲ ثانیه",
            MirzaDevReportText.dictation("12-25 14:42:07 path=live status=ok audio_s=12 route=relay link_stalls=2 network_type=wifi vpn_active=false version=1.2.12-alpha10"),
        )
    }

    @Test
    fun `a test build's record carries the conditions, another build's does not`() {
        prefs.developer = true
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val data = mapOf("path" to "live", "status" to "ok")
        assertEquals(emptyMap<String, Any?>(), DevReport.more(context, prefs, data, stalls = 1))
        val was = AppIdentity.versionName
        AppIdentity.versionName = "1.2.12-alpha10"
        try {
            val more = DevReport.more(context, prefs, data, stalls = 1)
            assertEquals(1, more["link_stalls"])
            assertEquals("1.2.12-alpha10", more["version"])
            assertTrue(more["network_type"] in listOf("wifi", "cellular", "other"))
            repeat(105) { DevReport.record(prefs, data + more) }
            assertEquals(100, prefs.devLinks.lines().size)
        } finally {
            AppIdentity.versionName = was
            prefs.dictationViaIran = false
        }
    }

    @Test
    fun `a release build tries every way for every account of the keyboard, and only the straight one elsewhere`() {
        prefs.developer = false
        assertTrue("-alpha" !in AppIdentity.versionName)
        val was = AppIdentity.findsWay
        try {
            assertTrue("the keyboard switches it on at its start", was)
            assertEquals(4, app.getmirza.qalam.MirzaApi(prefs).wayCount)
            AppIdentity.findsWay = false
            assertEquals(1, app.getmirza.qalam.MirzaApi(prefs).wayCount)
        } finally {
            AppIdentity.findsWay = was
        }
    }

    @Test
    fun `a test build's screen measures nothing by itself and has the switch of the server in Iran`() {
        prefs.developer = true
        val was = AppIdentity.versionName
        AppIdentity.versionName = "1.2.12-alpha10"
        try {
            val activity = Robolectric.buildActivity(MirzaDevReportActivity::class.java).setup().get()
            fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
            val all = views(activity.findViewById<ViewGroup>(android.R.id.content)).filterIsInstance<TextView>()
            assertTrue(all.any { it.text.toString() == "مقایسه‌ی سرورها" })
            assertTrue(all.none { "در حال" in it.text })
            assertTrue(all.any { it.text.toString() == "هنوز مقایسه‌ای ثبت نشده است." })
            val switch = all.single { it.text.toString() == "دیکته از سرور داخل ایران" } as android.widget.Switch
            assertTrue(all.any { it.text.toString() == "خاموش: کیبورد خودش مسیر را انتخاب می‌کند. روشن: اول این سرور را امتحان می‌کند." })
            switch.performClick()
            assertTrue(prefs.dictationViaIran)
        } finally {
            AppIdentity.versionName = was
            prefs.dictationViaIran = false
        }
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
