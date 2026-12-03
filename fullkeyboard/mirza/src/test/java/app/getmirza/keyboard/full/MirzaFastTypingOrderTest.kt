package app.getmirza.keyboard.full

import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Spec س۲: no letter is dropped or moved when typing 10 taps a second. The real full keyboard service on a fake field
 * whose cursor reports come back late, after the next 1 to 3 keys, as a busy app sends them (emulator, 26 Nov 2026:
 * «سلام» became «سلم» and its «ا» landed after the last word).
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaFastTypingOrderTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field

    private fun start(corrections: Map<String, String>? = null) {
        kb.start(corrections)
        // The first open is voice; a second start in one test opens in keys.
        runCatching { kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) }
        kb.putOnScreen()
    }

    @After
    fun tearDown() = kb.stop()

    /** How many keys later the report of each key arrives, key after key. */
    private val lags = intArrayOf(1, 2, 3, 2, 1, 3, 3, 1, 2)

    /**
     * Types [text] at 10 keys a second. The reports of each key's edits arrive after [lag] more keys (0: before the
     * next key). The app sends them in order.
     */
    private fun typeFast(text: String, lag: (Int) -> Int = { lags[it % lags.size] }) {
        field.pasteText = "خوبی "

        field.holdReports = true
        val due = ArrayList<Pair<Int, Int>>() // the key after which to send, how many reports
        text.forEachIndexed { i, c ->
            val heldBefore = field.heldReports
            if (c == '⎘') kb.service.appPaste() else kb.press(when (c) { ' ' -> KeyCodes.SPACE; '⌫' -> KeyCodes.DELETE; else -> c.code }, waitForApp = false)
            due += (i + lag(i)) to (field.heldReports - heldBefore)
            // In order: a report waits for every report before it.
            var send = 0
            while (due.isNotEmpty() && due.first().first <= i) send += due.removeAt(0).second
            field.releaseOldest(send)
            kb.idle(100)
        }
        field.releaseReports()
        kb.idle(2000)
    }

    @Test
    fun `200 letters at 10 taps a second with late reports - the field has exactly what was typed`() {
        start()
        val typed = "سلام ".repeat(40)
        typeFast(typed)
        assertEquals(typed, field.value)
        assertEquals(typed.length, field.cursor)
    }

    private fun sentence(lag: Int) {
        start()
        val typed = "من سلام خوبی سال سیم مسلم من خوبی سلام "
        typeFast(typed) { lag }
        assertEquals(typed, field.value)
    }

    @Test fun `a Persian sentence - reports before the next key`() = sentence(0)
    @Test fun `a Persian sentence - reports 1 key late`() = sentence(1)
    @Test fun `a Persian sentence - reports 2 keys late`() = sentence(2)
    @Test fun `a Persian sentence - reports 3 keys late`() = sentence(3)

    @Test
    fun `fast typing with own-word records - corrected words stay corrected and in place`() {
        start(mapOf("سلم" to "سلام", "تهارن" to "تهران"))
        typeFast("سلم تهارن من سلم خوبی تهارن ")
        assertEquals("سلام تهران من سلام خوبی تهران ", field.value)
    }

    @Test
    fun `fast typing in mixed script - Persian and English words keep their order`() {
        start()
        val typed = "من hello سلام the خوبی they سال "
        typeFast(typed)
        assertEquals(typed, field.value)
    }

    @Test
    fun `a swipe between fast typed words - the swiped word lands where it was made`() {
        start()
        kb.swipeReady()
        typeFast("من سلام ")
        field.holdReports = true
        kb.swipe("خوبی")
        typeFast(" سال سیم ")
        assertTrue("field «${field.value}»", field.value.startsWith("من سلام خوبی"))
        assertEquals("من سلام خوبی سال سیم ", field.value.replace("  ", " "))
    }

    @Test
    fun `a tap in the text after fast typing - the next word is written at the tap`() {
        start()
        typeFast("من سلام خوبی ")
        field.setSelection(3, 3) // the person taps before «سلام»
        kb.idle(500)
        typeFast("سال ")
        assertEquals("من سال سلام خوبی ", field.value)
    }

    @Test
    fun `a tap while reports are late - the letters before it stay, the next word is written at the tap`() {
        start()
        typeFast("خوبی ")
        field.holdReports = true
        "سلا".forEach { kb.press(it.code, waitForApp = false); kb.idle(100) }
        field.setSelection(0, 0) // the person taps the start; the app reports it after the letters' reports
        field.releaseReports()
        kb.idle(500)
        typeFast("من ")
        assertEquals("من خوبی سلا", field.value)
    }

    // ---- Review of PR 101 ----

    /** What [keys] (⌫: backspace) write when the app reports before the next key: the text late reports must give too. */
    private fun inTime(keys: String): String {
        start()
        typeFast(keys) { 0 }
        return field.value.also { kb.stop() }
    }

    private fun backspaces(keys: String, expected: String? = null) {
        val want = inTime(keys)
        if (expected != null) assertEquals("with reports in time", expected, want)
        for (late in 1..3) {
            start()
            typeFast(keys) { late }
            assertEquals("reports $late keys late", want, field.value)
            kb.stop()
        }
        start()
        typeFast(keys)
        assertEquals("reports 1 to 3 keys late", want, field.value)
    }

    @Test
    fun `a fast backspace inside a word - the next letters stay in place`() =
        backspaces("سلاا⌫م خوبیی⌫ من سالل⌫ ", "سلام خوبی من سال ")

    @Test
    fun `fast backspaces inside words and right after a space - the same text as with reports in time`() =
        backspaces("سلما⌫م خوبی⌫⌫ی من ⌫ سلام ⌫⌫م سال ")

    @Test
    fun `200 keys with random backspaces - the same text as with reports in time`() {
        for (seed in 1..3) {
            val random = java.util.Random(seed.toLong())
            val words = listOf("سلام", "من", "خوبی", "سال", "سیم", "مسلم")
            val keys = StringBuilder()
            while (keys.length < 200) {
                val word = words[random.nextInt(words.size)]
                for (c in word) {
                    keys.append(c)
                    if (random.nextInt(8) == 0) keys.append(word[random.nextInt(word.length)]).append('⌫')
                }
                keys.append(' ')
                if (random.nextInt(6) == 0) keys.append("⌫ ")
                if (random.nextInt(9) == 0) keys.append("⌫⌫").append(word.last()).append(' ')
            }
            val want = inTime(keys.toString())
            start()
            typeFast(keys.toString())
            assertEquals("seed $seed, keys «$keys»", want, field.value)
            kb.stop()
        }
    }

    @Test
    fun `an edit of the keyboard's own that is not a key, reported at once - suggestions restart on the word at the cursor`() {
        start()
        kb.type("من"); kb.space()
        kb.idle(2000)
        val before = kb.service.restarts
        kb.service.ownEdit("سلام") // as a paste, a saved text or a restore writes: one edit, no key
        kb.idle(500)
        assertEquals("من سلام", field.value)
        assertTrue("the engine restarted on the written word", kb.service.restarts > before)
        assertEquals("the written word is the word at the cursor", "سلام", field.composingText)
    }

    @Test
    fun `an edit of the keyboard's own between fast typed words - every word stays in place`() {
        start()
        typeFast("من سلام ")
        kb.service.ownEdit("خوبی ") // as a paste or a saved text writes: one edit, no key
        typeFast("سال ")
        assertEquals("من سلام خوبی سال ", field.value)
    }

    @Test
    fun `a space-bar slide onto a place a late letter passed - the next letter is written at the slide's place`() {
        start()
        field.holdReports = true
        "سلام".forEach { kb.press(it.code, waitForApp = false); kb.idle(100) }
        val slide = MirzaFullKeyboardService::class.java.getDeclaredField("spaceSlide").apply { isAccessible = true }
            .get(kb.service) as MirzaSpaceSlideControl
        field.dropHeldReports() // the busy app skips the letters' reports and tells only where the cursor is now
        slide.onSpaceSlideStart(false)
        slide.onSpaceSlideStep(false)
        if (field.cursor == 4) slide.onSpaceSlideStep(true)
        slide.onSpaceSlideEnd()
        assertEquals("the slide went one place back, where the third letter had put the cursor", 3, field.cursor)
        kb.idle(500)
        kb.press('ی'.code)
        kb.idle(500)
        assertEquals("سلایم", field.value)
    }

    // ---- Review 2 of PR 101 ----

    @Test
    fun `A - one report for a corrected word, then a tap inside it - the next letter is written at the tap`() {
        start()
        kb.type("من"); kb.space()
        field.holdReports = true
        "سلا⌫ا".forEach { kb.press(if (it == '⌫') KeyCodes.DELETE else it.code, waitForApp = false); kb.idle(100) }
        field.releaseNewestOnly()
        kb.idle(1000) // a tap comes a second after the last letter, inside the 1.5 s an edit waits by itself
        assertEquals("من سلا", field.value)
        field.setSelection(5, 5) // between «ل» and «ا»
        kb.idle(500)
        kb.press('م'.code)
        kb.idle(500)
        assertEquals("من سلما", field.value)
    }

    @Test
    // Not the guard of review 2 B (it passes without that fix): `ExpectedSelectionTest` in the engine module is.
    fun `typing goes on in place after the app's own paste`() {
        for (late in 1..3) {
            start()
            typeFast("من ⎘سلاا⌫م خوبی ") { late }
            assertEquals("reports $late keys late", "من خوبی سلام خوبی ", field.value)
            kb.stop()
        }
    }

    /** [keys] with reports 1, 2 and 3 keys late and with every start of the mixed pattern: the text of reports in time. */
    private fun everyLateness(keys: String, expected: String, before: () -> Unit = {}) {
        fun run(what: String, lag: (Int) -> Int) {
            start()
            before()
            typeFast(keys, lag)
            assertEquals(what, expected, field.value)
            kb.stop()
        }
        run("reports in time") { 0 }
        for (late in 1..3) run("reports $late keys late") { late }
        for (from in lags.indices) run("mixed lateness from $from") { lags[(it + from) % lags.size] }
    }

    @Test
    fun `C - a backspace in the first word and the next word typed on - every lateness`() =
        everyLateness("سا⌫ال سیمی⌫ من ", "سال سیم من ")

    @Test
    fun `C - backspaces over a space into the word before, then typing on - every lateness`() =
        everyLateness("سیم ⌫⌫م سلام ", "سیم سلام ")

    @Test
    fun `C - a backspace into a word restarts its suggestions while the next word is typed - every lateness`() =
        everyLateness("خوبی ⌫ مسلمل⌫ من ", "خوبی مسلم من ")

    @Test
    fun `C - a field that opens with text and does not say its cursor - a fast backspace stays in place`() =
        everyLateness("سلاا⌫م منن⌫ ", "خوبی سال سلام من ") {
            field.commitText("خوبی سال ", 1)
            kb.idle(500)
            kb.reopen() // the field opens again and does not say where its cursor is
        }

    // ---- Review of PR 104 ----

    /** «من » and «سلا⌫ا» reported once, then a second passes: the field was read and nothing waits any more. */
    private fun readAndDropped() {
        start()
        kb.type("من"); kb.space()
        field.holdReports = true
        "سلا⌫ا".forEach { kb.press(if (it == '⌫') KeyCodes.DELETE else it.code, waitForApp = false); kb.idle(100) }
        field.releaseNewestOnly()
        kb.idle(1000)
        assertEquals("من سلا", field.value)
    }

    /**
     * The read told where the cursor is; that stays known (review of PR 104, 1). Two letters follow whose reports the
     * app never sends. The app tells its composing word once more, so the engine's wait for one report is over. A tap
     * is then a move, not the first letter's late report.
     *
     * With one waiting letter and no report in between, the tap is still lost: the engine takes the first report
     * within 1.5 s of an edit for that edit's (so it was before PR 101 too; see keyboard/progress/S2.md).
     */
    @Test
    fun `after the read, two letters whose reports never come and a tap elsewhere - the next letter is written at the tap`() {
        readAndDropped()
        field.holdReports = true
        kb.press('م'.code, waitForApp = false); kb.idle(100)
        kb.press('ی'.code, waitForApp = false); kb.idle(100)
        field.dropHeldReports()
        kb.service.onUpdateSelection(6, 6, 6, 6, 3, 5)
        field.setSelection(3, 3) // a tap before the word
        kb.idle(500)
        kb.press('خ'.code)
        kb.idle(500)
        assertEquals("من خسلامی", field.value)
    }
}
