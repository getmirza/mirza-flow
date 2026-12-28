package app.getmirza.keyboard.full

import android.os.SystemClock
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewWithMiniKeyboard
import com.anysoftkeyboard.mirza.MirzaDiag
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The keys' diagnostic log end to end (owner, 14 Dec 2026; cards 120 and 105): real touches on the real key view, a
 * long-press popup opened and closed, the hide button, the report built as «ارسال گزارش مشکل» builds it, and the
 * server's summary tool (scripts/kb_diag_summary.py) reading it. The typed word is nowhere in the report.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaDiagKeysTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        MirzaDiag.gate = MirzaDiag.Gate { true } // the diagnostic-log switch, on
        MirzaDiag.clear()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.attachWindow()
    }

    @After
    fun tearDown() {
        MirzaDiag.gate = null
        MirzaDiag.clear()
        kb.stop()
    }

    private fun view() = kb.service.inputView as AnyKeyboardViewWithMiniKeyboard
    private fun now() = SystemClock.uptimeMillis()
    private fun keyOf(c: Char) = kb.service.keys().keys.first { it.primaryCode == c.code }

    private fun event(down: Long, action: Int, x: Float, y: Float) =
        MotionEvent.obtain(down, now(), action, x, y, 0.55f, 0.25f, 0, 1f, 1f, 0, 0)

    /** A tap [ox], [oy] (fractions of the key) from the centre of [key]. */
    private fun tap(key: Keyboard.Key, ox: Float = 0f, oy: Float = 0f) {
        val x = Keyboard.Key.getCenterX(key) + ox * key.width
        val y = Keyboard.Key.getCenterY(key) + oy * key.height
        val down = now()
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_DOWN, x, y))
        kb.idle(60)
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_UP, x, y))
        kb.idle(80)
    }

    private fun hold(key: Keyboard.Key): Long {
        val down = now()
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_DOWN, Keyboard.Key.getCenterX(key).toFloat(), Keyboard.Key.getCenterY(key).toFloat()))
        kb.idle(1500)
        assertTrue("the popup of ${key.label} opens", view().isPopupKeyboardShowing)
        return down
    }

    private fun release(down: Long, key: Keyboard.Key) {
        view().dispatchTouchEvent(event(down, MotionEvent.ACTION_UP, Keyboard.Key.getCenterX(key).toFloat(), Keyboard.Key.getCenterY(key).toFloat()))
        kb.idle()
    }

    private fun report(): JSONObject {
        val file = MirzaDiagLog.writeReport(context)!!
        assertEquals(MirzaDiagLog.REPORT_NAME, file.name)
        return JSONObject(file.readText())
    }

    private fun events(r: JSONObject) = r.getJSONArray("events").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private val word = "سلام"

    /** Types [word] with real touches, a little off each key's centre, then a space. */
    private fun typeWord() {
        kb.field.appReplace("")
        kb.idle()
        for ((i, c) in word.withIndex()) tap(keyOf(c), ox = if (i % 2 == 0) 0.1f else -0.35f, oy = 0.05f)
        tap(kb.service.keys().keys.first { it.primaryCode == KeyCodes.SPACE })
        assertEquals("$word ", kb.field.value)
    }

    @Test
    fun `typing, a popup, the hide button, every step is in the report, the typed word is not, the summary reads it`() {
        typeWord()
        // A long-press popup opened and closed by lifting the finger.
        val dot = keyOf('.')
        release(hold(dot), dot)
        assertFalse(view().isPopupKeyboardShowing)
        // The hide button: the system hides the window (here the test does what the system does).
        assertTrue(kb.back())
        kb.service.onWindowHidden()
        // A popup still open: the hide button closes it instead.
        hold(dot)
        assertTrue(kb.back())
        assertFalse(view().isPopupKeyboardShowing)
        // The hide button once more: this time the window stays (as on the owner's phone in card 105).
        assertTrue(kb.back())

        val r = report()
        val ev = events(r)
        val keys = ev.filter { it.getString("e") == "key" }
        val main = keys.filter { !it.getBoolean("pop") } // a key chosen in the popup is marked «pop»
        assertEquals("one key event per tap: the word, its space", word.length + 1, main.size)
        for (k in main.take(word.length)) {
            assertEquals("letter", k.getString("tc"))
            assertEquals("letter", k.getString("ec"))
            assertFalse("no letter has a code", k.has("tk") || k.has("ek"))
            assertEquals(0.55, k.getDouble("p"), 0.01)
            assertEquals(0.25, k.getDouble("s"), 0.01)
        }
        assertEquals("first letter 0.1 of the key to the right", 0.1, main[0].getDouble("fx"), 0.03)
        assertEquals("second letter 0.35 of the key to the left", -0.35, main[1].getDouble("fx"), 0.03)
        assertEquals(KeyCodes.SPACE, main.last().getInt("tk"))
        assertEquals("taps 0.35 of a key off centre", 2, main.count { kotlin.math.abs(it.getDouble("fx")) > 0.3 })
        val names = ev.map { it.getString("e") }
        for (n in listOf("popup_open", "popup_close", "back_on", "back_off", "hide", "window", "layer")) assertTrue("$n in $names", n in names)
        val hides = ev.filter { it.getString("e") == "hide" }.map { it.getString("result") }
        assertEquals(listOf("hide_requested", "closed_other", "hide_requested"), hides)

        // No typed text: neither the word nor any of its letters outside the layouts' names.
        val text = r.toString()
        assertFalse("the typed word is not in the report", text.contains(word))
        val withoutNames = JSONObject(text).apply { remove("layouts") }.toString()
        for (c in word) assertFalse("«$c» is not in the report", withoutNames.contains(c))
        for (c in word) assertFalse("the code of «$c» is not in the report", Regex("\\b${c.code}\\b").containsMatchIn(withoutNames))

        // The server's summary tool reads this report.
        val summary = summaryOf(MirzaDiagLog.writeReport(context)!!)
        val offsets = summary.getJSONObject("offsets")
        assertEquals(keys.size, offsets.getInt("touches"))
        val off = keys.count { maxOf(kotlin.math.abs(it.getDouble("fx")), kotlin.math.abs(it.getDouble("fy"))) > 0.3 }
        assertEquals("off-centre touches as the report has them", off, offsets.getInt("off_centre"))
        val failed = summary.getJSONArray("failed_hides")
        val reasons = (0 until failed.length()).map { failed.getJSONObject(it).getString("reason") }
        assertEquals("the popup's press and the last press, not the one the window followed: $reasons", 2, reasons.size)
        assertTrue(reasons[0].contains("popup"))
        assertTrue(reasons[1].contains("not hidden"))
        assertTrue("the events before it are listed", failed.getJSONObject(1).getJSONArray("before").length() > 1)
    }

    @Test
    fun `nothing is recorded in a password field`() {
        kb.open(EditorInfo().apply { packageName = "com.example.bank"; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        val before = MirzaDiag.snapshot().count
        for (c in "abc") tap(kb.service.keys().keys.first { it.primaryCode > 0 && Character.isLetter(it.primaryCode) })
        assertTrue(kb.back())
        assertEquals("no event in the password field", before, MirzaDiag.snapshot().count)
        kb.open(kb.textField())
        tap(kb.service.keys().keys.first { it.primaryCode == KeyCodes.SPACE })
        assertTrue("an ordinary field records again", MirzaDiag.snapshot().count > before)
    }

    /** Runs scripts/kb_diag_summary.py --json on [file]; skipped where there is no python3. */
    private fun summaryOf(file: File): JSONObject {
        val script = File("../scripts/kb_diag_summary.py").absoluteFile
        assertTrue("the summary tool is at $script", script.isFile)
        val proc = runCatching { ProcessBuilder("python3", script.path, file.path, "--json").redirectErrorStream(true).start() }.getOrNull()
        Assume.assumeTrue("python3 is on this machine", proc != null)
        val out = proc!!.inputStream.bufferedReader().readText()
        assertTrue("the tool ends", proc.waitFor(30, TimeUnit.SECONDS))
        assertEquals("the tool reads the report: $out", 0, proc.exitValue())
        return JSONObject(out)
    }
}
