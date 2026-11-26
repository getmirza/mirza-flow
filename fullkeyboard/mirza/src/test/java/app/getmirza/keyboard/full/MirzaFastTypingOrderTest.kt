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
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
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
        field.holdReports = true
        val due = ArrayList<Pair<Int, Int>>() // the key after which to send, how many reports
        text.forEachIndexed { i, c ->
            val heldBefore = field.heldReports
            kb.press(if (c == ' ') KeyCodes.SPACE else c.code, waitForApp = false)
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
}
