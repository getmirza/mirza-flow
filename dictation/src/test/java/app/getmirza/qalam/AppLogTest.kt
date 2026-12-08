package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppLogTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `a line has time, level, tag and message`() {
        assertEquals("2026-10-29 03:00:00.000 D/engine: ready in 120 ms", AppLog.format("2026-10-29 03:00:00.000", 'D', "engine", "ready in 120 ms", null))
    }

    @Test fun `secrets and personal data never reach the log`() {
        val line = AppLog.format("t", 'E', "x", "Bearer abc.def.ghi failed for user@example.com 09121234567", null)
        assertFalse(line.contains("abc.def.ghi"))
        assertFalse(line.contains("user@example.com"))
        assertFalse(line.contains("09121234567"))
    }

    @Test fun `an error adds its type, message and a short stack`() {
        val line = AppLog.format("t", 'E', "x", "boom", IllegalStateException("bad state", RuntimeException("root")))
        assertTrue(line.contains("java.lang.IllegalStateException: bad state"))
        assertTrue(line.contains("caused by java.lang.RuntimeException: root"))
        assertTrue(line.lines().count { it.trimStart().startsWith("at ") } in 1..12)
    }

    @Test fun `the file rotates instead of growing without limit and keeps the newest lines`() {
        val log = LogFile(tmp.newFile("a.log"), maxBytes = 200)
        repeat(40) { log.append("line number $it xxxxxxxxxx") }
        val all = log.readAll()
        assertTrue(all.contains("line number 39"))
        assertFalse(all.contains("line number 0 "))
        assertTrue(all.length < 600)
    }

    @Test fun `legacy voice scores are removed from both log files`() {
        val current = tmp.newFile("current.log")
        val rotated = tmp.newFile("current.log.1")
        val score = "2026-12-07 10:00:00.000 D/own-voice: phrase of 450 ms scored 0.9: kept"
        current.writeText("$score\ncurrent line\n")
        rotated.writeText("rotated line\n$score\n")
        LogFile(current).removeLegacyVoiceScores()
        assertEquals("current line\n", current.readText())
        assertEquals("rotated line\n", rotated.readText())
    }

    @Test fun `clearing removes both files`() {
        val log = LogFile(tmp.newFile("b.log"), maxBytes = 50)
        repeat(10) { log.append("some line $it") }
        log.clear()
        assertEquals("", log.readAll())
    }
}
