package app.getmirza.keyboard.full

import android.os.SystemClock
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.mirza.MirzaDiag
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.annotation.Config
import java.io.File

/** The keys' diagnostic recorder ([MirzaDiag]) and its report ([MirzaDiagLog]), event by event (owner, 14 Dec 2026). */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(sdk = [36], application = MirzaBackspaceTest.TestApp::class)
class MirzaDiagTest {
    private var on = true

    @Before
    fun setUp() {
        MirzaDiag.clear()
        MirzaDiag.sPaused = false
        on = true
        MirzaDiag.gate = MirzaDiag.Gate { on }
    }

    @After
    fun tearDown() {
        MirzaDiag.gate = null
        MirzaDiag.clear()
    }

    private fun key(code: Int, x: Int = 100, y: Int = 200, w: Int = 90, h: Int = 120): Keyboard.Key =
        Mockito.mock(Keyboard.Key::class.java).also {
            Mockito.`when`(it.primaryCode).thenReturn(code)
            it.x = x; it.y = y; it.width = w; it.height = h
        }

    private fun report(): JSONObject =
        MirzaDiagLog.build(MirzaDiag.snapshot(), "test", 36, "Test Phone", recording = true, now = SystemClock.uptimeMillis() + 1)

    private fun events() = report().getJSONArray("events").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun only(): JSONObject = events().single()

    @Test
    fun `a letter key keeps its class, the match, the offset, pressure, size and hold, but not which letter`() {
        val k = key('س'.code)
        MirzaDiag.touch(0, 0.6f, 0.3f)
        MirzaDiag.down(0, k, 145 + 18, 260 - 30, 1000)
        MirzaDiag.entered(0, k, 1085)
        val e = only()
        assertEquals("key", e.getString("e"))
        assertEquals("letter", e.getString("tc"))
        assertEquals("letter", e.getString("ec"))
        assertFalse(e.getBoolean("diff"))
        assertFalse("no code of a letter", e.has("tk") || e.has("ek"))
        assertEquals(18, e.getInt("dx"))
        assertEquals(-30, e.getInt("dy"))
        assertEquals(0.2, e.getDouble("fx"), 0.001)
        assertEquals(-0.25, e.getDouble("fy"), 0.001)
        assertEquals(0.6, e.getDouble("p"), 0.001)
        assertEquals(0.3, e.getDouble("s"), 0.001)
        assertEquals(85, e.getInt("hold"))
        assertTrue("time is before the report", e.getLong("t") <= 0)
        assertFalse("the letter's code is nowhere", report().toString().contains('س'.code.toString()))
    }

    @Test
    fun `a touch on one key that enters another is marked, with each key's class`() {
        MirzaDiag.down(1, key('ب'.code), 150, 210, 0)
        MirzaDiag.entered(1, key('1'.code, x = 190), 50)
        val e = only()
        assertTrue(e.getBoolean("diff"))
        assertEquals("letter", e.getString("tc"))
        assertEquals("digit", e.getString("ec"))
    }

    @Test
    fun `a function key keeps its code, a sign key and a text key do not, a touch on no key is none`() {
        val space = key(32)
        MirzaDiag.down(0, space, 145, 260, 0); MirzaDiag.entered(0, space, 10)
        val dot = key('.'.code)
        MirzaDiag.down(0, dot, 145, 260, 0); MirzaDiag.entered(0, dot, 10)
        val com = key(0).also { it.text = ".com" }
        MirzaDiag.down(0, com, 145, 260, 0); MirzaDiag.entered(0, com, 10)
        val delete = key(-5)
        MirzaDiag.down(0, null, 145, 400, 0); MirzaDiag.entered(0, delete, 10)
        val (a, b, c, d) = events()
        assertEquals("function", a.getString("tc")); assertEquals(32, a.getInt("tk")); assertEquals(32, a.getInt("ek"))
        assertEquals("sign", b.getString("tc")); assertFalse(b.has("tk"))
        assertEquals("sign", c.getString("tc")); assertFalse(c.has("tk"))
        assertEquals("none", d.getString("tc")); assertEquals(-5, d.getInt("ek")); assertTrue(d.getBoolean("diff"))
        assertEquals("offset from the entered key when none was touched", 400 - 260, d.getInt("dy"))
    }

    @Test
    fun `one key event per down, a held key's repeats add none`() {
        val k = key(-5)
        MirzaDiag.down(0, k, 145, 260, 0)
        repeat(5) { MirzaDiag.entered(0, k, -1) }
        assertEquals(1, events().size)
    }

    @Test
    fun `state events carry their fields`() {
        MirzaDiag.layout("فارسی", true)
        MirzaDiag.layout("Symbols", false)
        MirzaDiag.layout("English", true)
        MirzaDiag.shift(MirzaDiag.SHIFT_ON)
        MirzaDiag.popup(true, true)
        MirzaDiag.preview(true, 1)
        MirzaDiag.preview(false, 0)
        MirzaDiag.back(true, MirzaDiag.BACK_CLOSE_CALLBACK, false, true)
        MirzaDiag.popup(false, false)
        MirzaDiag.back(false, MirzaDiag.BACK_CLOSE_CALLBACK, false, false)
        MirzaDiag.hide(MirzaDiag.SRC_KEY, MirzaDiag.HIDE_REQUESTED)
        MirzaDiag.window(false)
        MirzaDiag.voice(true)
        MirzaDiag.voice(true) // no change, no event
        MirzaDiag.power(true)
        val r = report()
        val got = events().map { it.getString("e") }
        assertEquals(
            listOf("layer", "layer", "layer", "lang", "layer", "popup_open", "preview_show", "preview_hide", "back_on",
                "popup_close", "back_off", "hide", "window", "voice", "power"),
            got,
        )
        val e = events()
        assertEquals("letters", e[0].getString("layer")); assertEquals("symbols", e[1].getString("layer"))
        assertEquals(2, e[3].getInt("lay")); assertEquals("English", r.getJSONArray("layouts").getString(e[3].getInt("lay")))
        assertEquals("shift_on", e[4].getString("layer"))
        assertEquals(1, e[5].getInt("open")); assertTrue(e[5].getBoolean("showing"))
        assertEquals(1, e[6].getInt("shown"))
        assertEquals("close_callback", e[8].getString("which")); assertTrue(e[8].getBoolean("popup"))
        assertEquals(0, e[9].getInt("open"))
        assertEquals("key", e[11].getString("src")); assertEquals("hide_requested", e[11].getString("result"))
        assertFalse(e[12].getBoolean("shown"))
        assertTrue(e[13].getBoolean("on")); assertTrue(e[14].getBoolean("on"))
    }

    @Test
    fun `nothing is recorded with the switch off or in a sensitive field`() {
        on = false
        MirzaDiag.hide(MirzaDiag.SRC_KEY, MirzaDiag.HIDE_REQUESTED)
        on = true
        MirzaDiag.sPaused = true
        val k = key('a'.code)
        MirzaDiag.down(0, k, 145, 260, 0); MirzaDiag.entered(0, k, 10)
        MirzaDiag.popup(true, true)
        MirzaDiag.window(true)
        assertEquals(0, MirzaDiag.snapshot().count)
    }

    @Test
    fun `the ring keeps the last 2000 events`() {
        repeat(MirzaDiag.CAPACITY + 5) { MirzaDiag.preview(it % 2 == 0, it % 2) }
        val s = MirzaDiag.snapshot()
        assertEquals(MirzaDiag.CAPACITY, s.count)
        assertEquals(MirzaDiag.CAPACITY + 5L, s.total)
        assertEquals("the oldest went first", 1, s.i(0, 0)) // event 5 (odd => shown 1)
        assertEquals(MirzaDiag.CAPACITY.toLong() + 5, report().getLong("total"))
    }

    @Test
    fun `the report has only the listed fields`() {
        `state events carry their fields`()
        val k = key('a'.code)
        MirzaDiag.down(0, k, 145, 260, 0); MirzaDiag.entered(0, k, 10)
        val r = report()
        assertEquals(MirzaDiagLog.TOP_LEVEL, r.keys().asSequence().toSet())
        assertEquals("kb_diag", r.getString("kind"))
        for (e in events()) {
            val allowed = MirzaDiagLog.FIELDS.getValue(e.getString("e")) + setOf("t", "e")
            val extra = e.keys().asSequence().toSet() - allowed
            assertTrue("${e.getString("e")} has no other field: $extra", extra.isEmpty())
        }
    }

    @Test
    fun `the ring is written to its file and read back in a new run, and the switch off deletes it`() {
        val file = File(org.robolectric.RuntimeEnvironment.getApplication().filesDir, "diag-test/keys.bin")
        file.parentFile!!.mkdirs()
        MirzaDiag.install(file)
        MirzaDiag.awaitIo()
        MirzaDiag.layout("فارسی", true)
        MirzaDiag.hide(MirzaDiag.SRC_GESTURE, MirzaDiag.HIDE_REQUESTED)
        MirzaDiag.flushNow()
        assertTrue(file.isFile)
        val copy = file.readBytes()
        MirzaDiag.clear()
        MirzaDiag.awaitIo()
        file.writeBytes(copy)
        MirzaDiag.install(file) // a new run reads it
        MirzaDiag.awaitIo()
        val e = events()
        assertEquals(listOf("layer", "hide"), e.map { it.getString("e") })
        assertEquals("gesture", e[1].getString("src"))
        assertEquals("فارسی", report().getJSONArray("layouts").getString(0))

        on = false
        MirzaDiag.flushNow()
        MirzaDiag.awaitIo()
        assertFalse("switch off: the file goes", file.exists())
        assertEquals("and the ring is empty", 0, MirzaDiag.snapshot().count)
    }
}
