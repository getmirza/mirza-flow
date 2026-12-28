package app.getmirza.keyboard.full

import app.getmirza.qalam.Report
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class MirzaStallWatchTest {
    private val main = Executors.newSingleThreadExecutor()
    private val sent = CopyOnWriteArrayList<Pair<String, Throwable?>>()
    private val stack = arrayOf(StackTraceElement("a.B", "stuck", "B.kt", 7))
    private var before: Report.Sink? = null
    private val watch = MirzaStallWatch({ main.execute(it) }, { stack }, thresholdMs = 500, intervalMs = 10)

    @Before fun setUp() {
        before = Report.sink
        MirzaStallWatch.reports.set(0)
        Report.sink = Report.Sink { kind, _, error, _ -> sent.add(kind to error) }
    }

    @After fun tearDown() {
        watch.stop()
        main.shutdownNow()
        Report.sink = before
    }

    @Test fun `a main thread that answers is not reported`() {
        watch.start()
        Thread.sleep(700)
        assertTrue(sent.isEmpty())
    }

    @Test fun `a stall is reported once with the main stack, then its end`() {
        val free = CountDownLatch(1)
        main.execute { free.await(5, TimeUnit.SECONDS) }
        watch.start()
        Thread.sleep(1_500)
        assertEquals(listOf("keyboard_stalled"), sent.map { it.first })
        assertEquals("stuck", sent[0].second!!.stackTrace[0].methodName)
        free.countDown()
        Thread.sleep(600)
        assertEquals(listOf("keyboard_stalled", "keyboard_stall_ended"), sent.map { it.first })
    }
}
