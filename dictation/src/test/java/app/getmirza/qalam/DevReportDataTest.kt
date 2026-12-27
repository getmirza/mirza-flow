package app.getmirza.qalam

import app.getmirza.qalam.DevReportData.Conditions
import app.getmirza.qalam.DevReportData.Result
import app.getmirza.qalam.DevReportData.Samples
import app.getmirza.qalam.DevReportData.Stat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DevReportDataTest {
    private fun samples(route: String, rtt: List<Long?>, connect: List<Long?> = listOf(300, 310, 320)) = Samples(route, connect, rtt)
    private val wifi = Conditions("wifi", vpn = false, version = "1.2.12-alpha10")

    @Test
    fun `the median, the worst and the failed tries of a server`() {
        assertEquals(Stat(tries = 5, failed = 2, medianMs = 40, worstMs = 900), DevReportData.stat(listOf(40, null, 900, 20, null)))
        assertEquals(Stat(tries = 4, failed = 0, medianMs = 25, worstMs = 40), DevReportData.stat(listOf(40, 10, 20, 30)))
        assertEquals(Stat(tries = 2, failed = 2, medianMs = null, worstMs = null), DevReportData.stat(listOf(null, null)))
    }

    @Test
    fun `a clear gap names the faster server, a small one does not`() {
        val main = samples("direct", List(10) { 200L })
        assertEquals(DevReportData.Verdict(Result.FASTER, "relay", 140), DevReportData.verdict(main, samples("relay", List(10) { 60L })))
        // 20 ms is under the smallest gap that counts; 35 ms of 200 is under a fifth.
        assertEquals(Result.CLOSE, DevReportData.verdict(samples("direct", List(10) { 60L }), samples("relay", List(10) { 40L })).result)
        assertEquals(Result.CLOSE, DevReportData.verdict(main, samples("relay", List(10) { 165L })).result)
    }

    @Test
    fun `too few answers give no verdict, and a silent server is said so`() {
        val main = samples("direct", List(10) { 200L })
        val few = samples("relay", List(4) { 60L } + List(6) { null })
        assertEquals(Result.FEW, DevReportData.verdict(main, few).result)
        val silent = Samples("relay", listOf(null, null, null), emptyList())
        assertEquals(DevReportData.Verdict(Result.ONLY, "direct"), DevReportData.verdict(silent, main))
        assertEquals(Result.NONE, DevReportData.verdict(silent, silent.copy(route = "direct")).result)
    }

    @Test
    fun `a comparison is kept as one line per server and read back as it was`() {
        val relay = Samples("relay", listOf(310, null, 295), listOf(41, 44, null))
        val line = DevReportData.line("2026-12-27T14:02:11", relay, wifi)
        assertEquals(
            "2026-12-27T14:02:11 operation=route_probe route=relay network_type=wifi vpn_active=false version=1.2.12-alpha10 " +
                "connect_ms=310,x,295 app_rtt_ms=41,44,x",
            line,
        )
        assertEquals(wifi to relay, DevReportData.parse(line))
        // A server no fresh connection reached has no round trips.
        val silent = Samples("direct", listOf(null, null, null), emptyList())
        assertEquals(wifi to silent, DevReportData.parse(DevReportData.line("t", silent, wifi)))
        assertNull(DevReportData.parse("12-25 14:42:07 path=live status=ok"))
    }

    @Test
    fun `only the newest lines are kept`() {
        assertEquals("b\nc\nd", DevReportData.keep("a\nb\n", listOf("c", "d"), max = 3))
        assertEquals("c", DevReportData.keep("", listOf("c"), max = 3))
    }

    @Test
    fun `the past is summed up by conditions, the ones measured last first`() {
        val cellular = wifi.copy(networkType = "cellular", vpn = true)
        val lines = listOf(
            DevReportData.line("t1", Samples("direct", listOf(300), listOf(200, 210)), wifi),
            DevReportData.line("t1", Samples("relay", listOf(100), listOf(50, null)), wifi),
            DevReportData.line("t2", Samples("direct", listOf(900), listOf(700)), cellular),
            DevReportData.line("t2", Samples("relay", listOf(800), listOf(600)), cellular),
            DevReportData.line("t3", Samples("direct", listOf(320), listOf(220)), wifi),
            DevReportData.line("t3", Samples("relay", listOf(null), emptyList()), wifi),
            "not a line",
        )
        val past = DevReportData.past(lines)
        assertEquals(listOf(wifi, cellular), past.map { it.on })
        assertEquals(2, past[0].times)
        assertEquals(
            listOf(Samples("direct", listOf(300, 320), listOf(200, 210, 220)), Samples("relay", listOf(100, null), listOf(50, null))),
            past[0].routes,
        )
        assertEquals(1, past[1].times)
    }

    @Test
    fun `the dictations in numbers`() {
        val all = DevReportData.dictations(
            listOf(
                "12-25 14:42:07 path=live status=ok finalize_ms=1000 link_stalls=0",
                "12-25 14:43:07 path=live status=ok finalize_ms=3000 link_stalls=2",
                "12-25 14:44:07 path=phone status=ok finalize_ms=2000",
                "12-25 14:45:07 path=file status=degraded finalize_ms=9000",
                "12-25 14:46:07 path=file status=failed failure_reason=network",
                "12-25 14:47:07 path=live status=abandoned finalize_ms=60000",
            ),
        )
        assertEquals(6, all.count)
        assertEquals(1, all.onPhone)
        assertEquals(2, all.asFile)
        assertEquals(1, all.failed)
        assertEquals(1, all.stalled)
        assertEquals(2, all.stallsKnown)
        // The cancelled one's wait is not a wait for text.
        assertEquals(2500L, all.wait.medianMs)
        assertEquals(9000L, all.wait.worstMs)
    }
}
