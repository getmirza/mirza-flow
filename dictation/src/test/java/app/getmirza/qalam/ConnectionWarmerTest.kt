package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.Executor

class ConnectionWarmerTest {
    private class Later : Executor {
        val jobs = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { jobs.addLast(command) }
        fun runAll() { while (jobs.isNotEmpty()) jobs.removeFirst().run() }
    }

    @Test
    fun aSecondCallWhileOneRunsIsDropped() {
        val later = Later()
        var opened = 0
        val warmer = ConnectionWarmer(later) { opened++ }
        warmer.warm()
        warmer.warm()
        later.runAll()
        assertEquals(1, opened)
    }

    @Test
    fun itWarmsAgainAfterTheFirstEnds() {
        val later = Later()
        var opened = 0
        val warmer = ConnectionWarmer(later) { opened++ }
        warmer.warm(); later.runAll()
        warmer.warm(); later.runAll()
        assertEquals(2, opened)
    }

    @Test
    fun aFailureIsIgnoredAndDoesNotBlockTheNextWarm() {
        val later = Later()
        var calls = 0
        val warmer = ConnectionWarmer(later) { calls++; throw java.io.IOException("offline") }
        warmer.warm(); later.runAll()
        warmer.warm(); later.runAll()
        assertEquals(2, calls)
    }

    @Test
    fun endingASessionAsksForAWarmConnection() {
        var asked = 0
        val session = RealtimeSession()
        session.onEnd = { asked++ }
        session.end()
        assertEquals(1, asked)
    }
}
