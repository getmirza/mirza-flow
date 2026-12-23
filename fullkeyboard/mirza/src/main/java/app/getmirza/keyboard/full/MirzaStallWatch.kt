package app.getmirza.keyboard.full

import app.getmirza.qalam.Report
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Notices a keyboard that stopped answering while it is on screen and reports it by itself (owner, 23 Dec 2026: the
 * person must not have to report it). Android records only a crash or a system «not responding»; a freeze that ends
 * before that, or that the person escapes by switching apps, left no trace. A background thread asks the main thread
 * for an answer once a second; with none after [thresholdMs] the main thread's stack (code names only, no text) is
 * reported at once, so it survives a kill, and again when it answers.
 */
class MirzaStallWatch(
    private val postToMain: (Runnable) -> Unit,
    private val mainStack: () -> Array<StackTraceElement>,
    private val thresholdMs: Long = 2_000,
    private val intervalMs: Long = 1_000,
) {
    private var thread: Thread? = null
    @Volatile private var generation = 0

    @Synchronized
    fun start() {
        if (thread != null) return
        val mine = ++generation
        thread = Thread({ watch(mine) }, "mirza-stall").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        generation++
        thread?.interrupt()
        thread = null
    }

    private fun watch(mine: Int) {
        try {
            // With no one to tell (blank DSN, locked phone) or the budget used up, the thread does nothing more.
            while (mine == generation && reports.get() < MAX_PER_PROCESS) {
                val answered = CountDownLatch(1)
                val asked = System.nanoTime()
                postToMain { answered.countDown() }
                if (!answered.await(thresholdMs, TimeUnit.MILLISECONDS) && Report.sink != null) {
                    reports.incrementAndGet()
                    val where = Throwable("keyboard main thread stalled").apply { stackTrace = mainStack() }
                    Report.problem("keyboard_stalled", "no answer for $thresholdMs ms", where)
                    answered.await()
                    Report.problem("keyboard_stall_ended", "answered after ${TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - asked)} ms")
                }
                Thread.sleep(intervalMs)
            }
        } catch (_: InterruptedException) {
            // The keyboard left the screen.
        }
    }

    companion object {
        private const val MAX_PER_PROCESS = 5
        internal val reports = AtomicInteger()
    }
}
