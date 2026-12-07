package app.getmirza.keyboard.full

import android.content.Context
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Owner, 7 Dec 2026: "sometimes the keyboard does not recognise my space press while typing fast". Fast taps on space
 * after a letter, as real thumbs make them (rollover, a little movement, a very short touch), on the real view with
 * touches on a fake field: every space tap must type exactly one space.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaFastSpaceTapTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        kb.start()
        runCatching { kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) }
        kb.attachWindow()
        val deadline = System.currentTimeMillis() + 30_000
        while (MirzaTouchBias.shared.table == null && System.currentTimeMillis() < deadline) Thread.sleep(20)
        biasOn = MirzaTouchBias.shared.table != null
    }

    private var biasOn = false

    @After
    fun tearDown() {
        kb.stop()
        MirzaSpaceLanguage.set(context, true)
    }

    private fun view() = kb.service.inputView as View
    private fun key(code: Int) = kb.service.keys().keys.first { it.primaryCode == code }

    private class Finger(val id: Int, var x: Float, var y: Float)

    private fun ev(down: Long, at: Long, action: Int, fingers: List<Finger>, actionId: Int = -1) {
        val props = Array(fingers.size) { MotionEvent.PointerProperties().apply { id = fingers[it].id; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(fingers.size) { MotionEvent.PointerCoords().apply { x = fingers[it].x; y = fingers[it].y; pressure = 1f; size = 1f } }
        val a = if (actionId >= 0) action or (fingers.indexOfFirst { it.id == actionId } shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) else action
        view().dispatchTouchEvent(MotionEvent.obtain(down, at, a, fingers.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0))
    }

    private fun letterChar(): Char = kb.service.keys().keys.filter { Character.isLetter(it.primaryCode) }.let { it[it.size / 2] }.primaryCode.toChar()

    private fun centre(code: Int) = Keyboard.Key.getCenterX(key(code)).toFloat() to Keyboard.Key.getCenterY(key(code)).toFloat()

    /** Letter touch [letterMs] long; the space touch starts [spaceAt] ms after the letter went down and lasts [spaceMs]. */
    private fun letterThenSpace(
        letterMs: Long, spaceAt: Long, spaceMs: Long,
        spaceDx: Float = 0f, spaceDy: Float = 0f, moves: Int = 0, startDx: Float = 0f, startDy: Float = 0f, letter: Char = letterChar(),
    ) {
        val (lx, ly) = centre(letter.code)
        val (cx, cy) = centre(KeyCodes.SPACE)
        val sx = cx + startDx
        val sy = cy + startDy
        val t0 = SystemClock.uptimeMillis()
        val l = Finger(0, lx, ly)
        val s = Finger(1, sx, sy)
        val sequential = spaceAt >= letterMs
        // Events in time order: letter down, [space down], letter up, space moves, space up.
        val steps = ArrayList<Pair<Long, () -> Unit>>()
        steps += 0L to { ev(t0, t0, MotionEvent.ACTION_DOWN, listOf(l)) }
        val sDown = t0 + spaceAt
        steps += letterMs to {
            if (sequential) ev(t0, t0 + letterMs, MotionEvent.ACTION_UP, listOf(l))
            else ev(t0, t0 + letterMs, MotionEvent.ACTION_POINTER_UP, listOf(l, s), actionId = 0)
        }
        steps += spaceAt to {
            if (sequential) ev(sDown, sDown, MotionEvent.ACTION_DOWN, listOf(Finger(0, s.x, s.y)))
            else ev(t0, sDown, MotionEvent.ACTION_POINTER_DOWN, listOf(l, s), actionId = 1)
        }
        for (m in 1..moves) steps += (spaceAt + spaceMs * m / (moves + 1)) to {
            s.x = sx + spaceDx * m / moves; s.y = sy + spaceDy * m / moves
            if (sequential) ev(sDown, t0 + spaceAt + spaceMs * m / (moves + 1), MotionEvent.ACTION_MOVE, listOf(Finger(0, s.x, s.y)))
            else ev(t0, t0 + spaceAt + spaceMs * m / (moves + 1), MotionEvent.ACTION_MOVE, if (letterMs > spaceAt + spaceMs * m / (moves + 1)) listOf(l, s) else listOf(s))
        }
        steps += (spaceAt + spaceMs) to {
            s.x = sx + spaceDx; s.y = sy + spaceDy
            if (sequential) ev(sDown, sDown + spaceMs, MotionEvent.ACTION_UP, listOf(Finger(0, s.x, s.y)))
            else ev(t0, sDown + spaceMs, MotionEvent.ACTION_UP, listOf(s))
        }
        // The rollover case (space down before the letter lifts) has the letter up as a pointer up; order by time.
        steps.sortedBy { it.first }.forEach { it.second() }
        kb.idle()
    }

    private fun check(what: String, spaceLanguage: Boolean, act: () -> Unit): String? {
        MirzaSpaceLanguage.set(context, spaceLanguage)
        kb.field.commitText("", 1)
        val before = kb.field.value
        act()
        val got = kb.field.value.removePrefix(before)
        return if (got == "${letterChar()} ") null else "$what [spaceLanguage=$spaceLanguage]: «$got»"
    }

    @Test
    fun `a fast space tap after a letter always types one space`() {
        val failures = ArrayList<String>()
        for (lang in listOf(true, false)) {
            fun run(name: String, act: () -> Unit) {
                kb.field.commitText("", 1)
                val ok = check(name, lang, act)
                if (ok != null) failures += ok
                kb.backspace(); kb.backspace(); kb.idle(300)
            }
            for (dy in listOf(-20f, -16f, -12f, 12f, 16f)) {
                run("space tap 50ms starting ${dy}px from the centre vertically, moving 8px further out") { letterThenSpace(40, 50, 50, spaceDy = if (dy < 0) -8f else 8f, moves = 2, startDy = dy) }
                run("rollover space starting ${dy}px from centre") { letterThenSpace(50, 30, 50, startDy = dy) }
            }
            for (dx in listOf(-70f, 70f)) run("space tap at ${dx}px from the centre") { letterThenSpace(40, 50, 40, startDx = dx) }
            run("sequential 40ms taps, 10 ms apart") { letterThenSpace(40, 50, 40) }
            run("sequential 20ms taps, 5 ms apart") { letterThenSpace(20, 25, 20) }
            run("rollover: space down 30ms after letter, letter up 50, space up 80") { letterThenSpace(50, 30, 50) }
            run("rollover: space down 10ms after letter, letter up 60") { letterThenSpace(60, 10, 40) }
            run("rollover: space up before letter up") { letterThenSpace(120, 30, 40) }
            // 16 dp sideways is a flick on purpose (the language changes), so the drift stops at 15 px.
            for (d in listOf(3f, 6f, 10f, 15f)) {
                run("space tap 60ms drifting $d px right") { letterThenSpace(40, 50, 60, spaceDx = d, moves = 3) }
                run("space tap 60ms drifting $d px left") { letterThenSpace(40, 50, 60, spaceDx = -d, moves = 3) }
                run("space tap 60ms drifting $d px up") { letterThenSpace(40, 50, 60, spaceDy = -d, moves = 3) }
                run("space tap 60ms drifting $d px down") { letterThenSpace(40, 50, 60, spaceDy = d, moves = 3) }
                run("rollover + space drifting $d px right") { letterThenSpace(50, 30, 60, spaceDx = d, moves = 3) }
            }
        }
        assertTrue("bias on=$biasOn lost or changed space taps:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    /**
     * The mechanism of the lost space (7 Dec 2026): AnyKeyboardView cancels a touch for a swipe-down-to-hide as soon as a
     * MOVE passes the keyboard's bottom line plus 5 dp, whatever the finger travelled. A thumb that lands on the lower
     * edge of space and rolls 5 dp down (the usual roll of a fast tap) lost its space.
     */
    @Test
    fun `a space tap that lands on the lower edge and rolls a few pixels down still types the space`() {
        val failures = ArrayList<String>()
        for (lang in listOf(true, false)) {
            for (roll in listOf(6f, 9f, 12f)) {
                kb.field.commitText("", 1)
                val bad = check("space tap from the lower edge, rolling $roll px down", lang) {
                    letterThenSpace(40, 50, 50, spaceDy = roll, moves = 2, startDy = 20f)
                }
                if (bad != null) failures += bad
                kb.backspace(); kb.backspace(); kb.idle(300)
            }
        }
        assertTrue("lost space taps:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `a 20px sideways slip on space still types space in both modes`() {
        val failures = mutableListOf<String>()
        for (lang in listOf(false, true)) {
            val bad = check("20px sideways slip (lang=$lang)", lang) {
                letterThenSpace(40, 50, 50, spaceDx = 20f, moves = 4)
            }
            if (bad != null) failures += bad
            kb.backspace(); kb.backspace(); kb.idle(300)
        }
        assertTrue("lost space taps:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `a diagonal flick on space stays space rather than switching language or moving cursor`() {
        val failures = mutableListOf<String>()
        for (lang in listOf(false, true)) {
            val bad = check("diagonal flick dx=28 dy=22 (lang=$lang)", lang) {
                letterThenSpace(40, 50, 50, spaceDx = 28f, spaceDy = 22f, moves = 4)
            }
            if (bad != null) failures += bad
            kb.backspace(); kb.backspace(); kb.idle(300)
        }
        assertTrue("lost space taps:\n" + failures.joinToString("\n"), failures.isEmpty())
    }

    @Test
    fun `a quick 40px flick with only one language enabled still types space`() {
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val factory = com.menny.android.anysoftkeyboard.AnyApplication.getKeyboardFactory(ctx)
        val activeId = kb.service.keys().keyboardId.toString()
        val others = listOf(
            MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID,
            MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID,
            MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID,
        ).filter { it != activeId && factory.isAddOnEnabled(it) }
        others.forEach { factory.setAddOnEnabled(it, false) }
        kb.settle()
        try {
            val bad = check("single-language 40px flick", spaceLanguage = true) {
                letterThenSpace(40, 50, 50, spaceDx = 40f, moves = 4)
            }
            assertTrue("lost space tap: $bad", bad == null)
        } finally {
            others.forEach { factory.setAddOnEnabled(it, true) }
            kb.settle()
            kb.backspace(); kb.backspace(); kb.idle(300)
        }
    }

    @Test
    fun `an edge tap on space drifting 20px past its edge still types space`() {
        val space = kb.service.keys().keys.first { it.primaryCode == com.anysoftkeyboard.api.KeyCodes.SPACE }
        val startNearRightEdge = space.width / 2f - 4f
        val failures = mutableListOf<String>()
        for (lang in listOf(false, true)) {
            val bad = check("edge tap drifting 20px past spacebar edge (lang=$lang)", lang) {
                letterThenSpace(40, 50, 50, startDx = startNearRightEdge, spaceDx = 24f, moves = 4)
            }
            if (bad != null) failures += bad
            kb.backspace(); kb.backspace(); kb.idle(300)
        }
        assertTrue("lost space taps:\n" + failures.joinToString("\n"), failures.isEmpty())
    }
}
