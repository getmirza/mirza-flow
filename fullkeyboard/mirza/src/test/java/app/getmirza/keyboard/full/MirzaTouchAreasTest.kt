package app.getmirza.keyboard.full

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.keyboard.full.bench.TouchReplay
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.MirzaTouchAreas
import com.menny.android.anysoftkeyboard.AnyApplication
import java.io.File
import kotlin.math.ceil
import kotlin.math.min
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Probability-sized touch areas (plan WP A6, spec پ۴ج) on the real layouts and the real keyboard: the guards (a touch
 * near a key's centre always selects it; no area moves more than the limit; with no preference every touch selects
 * what the drawn keys give; off in password, URL and e-mail fields; the drawn keys never change), and a real tap on the
 * real view that types the likely letter. The replay numbers are in bench/TouchReplayBenchTest.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaTouchAreasTest {
    private val moduleDir = File(System.getProperty("user.dir")!!)
    private val context get() = ApplicationProvider.getApplicationContext<AnyApplication>()
    private val table by lazy { TouchReplay.table(moduleDir) }
    private val layouts = listOf(
        MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID to "fa",
        MirzaFullKeyboardApp.ENGLISH_KEYBOARD_ID to "en",
        MirzaFullKeyboardApp.ARABIC_KEYBOARD_ID to "ar",
    )

    @After
    fun tearDown() {
        MirzaTouchAreas.sBias = null
    }

    private fun bias(language: String, typed: StringBuilder) = MirzaTouchBias().also {
        it.table = table
        it.language = language
        it.typed = { typed }
    }

    /** Letter keys of the language with their shift limit in pixels. */
    private fun letterKeys(layout: TouchReplay.Layout): List<Keyboard.Key> {
        val l = table.language(layout.language)!!
        return layout.keyboard.keys.filter { it.getCodesCount() > 0 && l.indexOf(it.getPrimaryCode()) >= 0 }
    }

    private fun shiftOf(key: Keyboard.Key) = MirzaTouchAreas.sMaxShift * min(key.width, key.height)

    @Test
    fun `پ۴ج the table has persian, english and arabic and the letters of their keys`() {
        for ((id, language) in layouts) {
            val layout = TouchReplay.layout(context, id, language)
            val l = table.language(language)
            assertNotNull("table for $language", l)
            l!!
            val keyLetters = layout.keyboard.keys.filter { it.getCodesCount() > 0 && Character.isLetter(it.getPrimaryCode()) }.map { it.getPrimaryCode() }
            val missing = keyLetters.filter { l.indexOf(it) < 0 }.map { it.toChar() }
            assertTrue("$language letters on keys without a weight: $missing", missing.size <= 3)
            assertTrue("$language has contexts", l.contexts.size > 300)
        }
        // After «th» an «e» is far likelier than its neighbours «w» and «r» (the spec's example).
        val en = table.language("en")!!
        assertTrue(en.value("th", 'e')!! > en.value("th", 'w')!! + 15)
        assertTrue(en.value("th", 'e')!! > en.value("th", 'r')!! + 15)
    }

    @Test
    fun `پ۴ج a touch near a key's centre always selects that key, after every context of the table`() {
        for ((id, language) in layouts) {
            val layout = TouchReplay.layout(context, id, language)
            val typed = StringBuilder()
            MirzaTouchAreas.sBias = bias(language, typed)
            val keys = letterKeys(layout)
            for (ctx in table.language(language)!!.contexts) {
                typed.setLength(0)
                typed.append(ctx)
                for (key in keys) {
                    val cx = Keyboard.Key.getCenterX(key)
                    val cy = Keyboard.Key.getCenterY(key)
                    val inset = ceil(shiftOf(key)).toInt()
                    // The centre and the centre zone's four sides: the limit inside each side of the key.
                    for ((x, y) in listOf(cx to cy, key.x + inset to cy, key.x + key.width - inset to cy, cx to key.y + inset, cx to key.y + key.height - inset)) {
                        assertEquals("$language after «$ctx» at ($x, $y) of «${key.getPrimaryCode().toChar()}»", key.getPrimaryCode(), layout.tap(x, y, false))
                    }
                }
            }
        }
    }

    /** A fixed preference: [likely] grows fully, [unlikely] shrinks fully, other letters stay. */
    private class Fixed(val likely: Int, val unlikely: Int) : MirzaTouchAreas.Bias {
        override fun prepare() = true
        override fun bias(code: Int) = when (code) { likely -> 1f; unlikely -> -1f; else -> 0f }
    }

    @Test
    fun `پ۴ج no touch area grows or shrinks by more than the limit`() {
        for ((id, language) in layouts) {
            val layout = TouchReplay.layout(context, id, language)
            val keys = letterKeys(layout)
            var pairs = 0
            for (a in keys) {
                // b: the next letter key to the right in the same row.
                val b = keys.filter { it.y == a.y && it.x > a.x }.minByOrNull { it.x } ?: continue
                val border = (a.x + a.width + b.x) / 2.0
                val y = Keyboard.Key.getCenterY(a)
                val limit = shiftOf(a)
                MirzaTouchAreas.sBias = Fixed(likely = b.getPrimaryCode(), unlikely = a.getPrimaryCode())
                // With the strongest preference, the border moves into a, but never by more than the limit.
                val past = ceil(border - limit).toInt() - 1
                assertEquals("$language «${a.getPrimaryCode().toChar()}» keeps a touch more than the limit from the border", a.getPrimaryCode(), layout.tap(past, y, false))
                assertEquals("$language «${b.getPrimaryCode().toChar()}» takes a touch next to the border", b.getPrimaryCode(), layout.tap(a.x + a.width - 1, y, false))
                // And the other way round: a grows into b by the same limit at most.
                MirzaTouchAreas.sBias = Fixed(likely = a.getPrimaryCode(), unlikely = b.getPrimaryCode())
                assertEquals("$language «${b.getPrimaryCode().toChar()}» keeps a touch more than the limit from the border", b.getPrimaryCode(), layout.tap(ceil(border + shiftOf(b)).toInt() + 1, y, false))
                pairs++
            }
            assertTrue("$language neighbour pairs: $pairs", pairs >= 15)
        }
    }

    /** No preference between letters: every touch on the keyboard selects what the drawn keys give. */
    private object Even : MirzaTouchAreas.Bias {
        override fun prepare() = true
        override fun bias(code: Int) = if (Character.isLetter(code)) 0f else Float.NaN
    }

    @Test
    fun `پ۴ج with no preference every touch selects the key the drawn keys give`() {
        for ((id, language) in layouts) {
            val layout = TouchReplay.layout(context, id, language)
            val width = layout.keyboard.minWidth
            val height = layout.keyboard.height
            for (y in 0 until height step 2) for (x in 0 until width step 2) {
                MirzaTouchAreas.sBias = null
                val drawn = layout.tap(x, y, false)
                MirzaTouchAreas.sBias = Even
                assertEquals("$language at ($x, $y)", drawn, layout.tap(x, y, false))
            }
        }
    }

    // ---- The real keyboard: a real tap on the real view, in a real field ----

    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        kb.start()
        // On a screen first: the keys are laid out again for the window's width, and the tests read their places.
        kb.attachWindow()
        waitForTable()
    }

    @After
    fun stopKeyboard() {
        kb.stop()
        MirzaTouchBias.shared.strength = MirzaTouchBias.DEFAULT_STRENGTH
    }

    private fun waitForTable() {
        val deadline = System.currentTimeMillis() + 30_000
        while (MirzaTouchBias.shared.table == null && System.currentTimeMillis() < deadline) Thread.sleep(20)
        assertNotNull("touch table loaded", MirzaTouchBias.shared.table)
    }

    private fun tap(x: Int, y: Int) {
        kb.attachWindow()
        val view = kb.service.inputView as View
        val t = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat(), 0))
        view.dispatchTouchEvent(MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, x.toFloat(), y.toFloat(), 0))
        kb.idle()
    }

    private class Case(val context: String, val unlikely: Keyboard.Key, val likely: Keyboard.Key, val x: Int, val y: Int, val move: Double)

    /**
     * On the keys shown now, after [ctx]: two neighbours in a row where the letter on the right is far likelier, and a
     * point inside the left one, 1 px from its edge, that the likely letter takes (from the shared table).
     */
    private fun case(ctx: String, strength: Float = MirzaTouchBias.shared.strength): Case {
        val keys = kb.service.keys()
        val language = keys.defaultDictionaryLocale.orEmpty().substringBefore('_').substringBefore('-')
        val probe = bias(language, StringBuilder(ctx)).also { it.strength = strength }
        assertTrue("table row for «$ctx» in $language", probe.prepare())
        val letters = keys.keys.filter { it.getCodesCount() > 0 && !probe.bias(it.getPrimaryCode()).isNaN() }
        val pairs = letters.mapNotNull { a -> letters.filter { it.y == a.y && it.x > a.x }.minByOrNull { it.x }?.let { a to it } }
        val (a, b) = pairs.maxByOrNull { (a, b) -> probe.bias(b.getPrimaryCode()) - probe.bias(a.getPrimaryCode()) }!!
        val move = shiftOf(a) * (probe.bias(b.getPrimaryCode()) - probe.bias(a.getPrimaryCode())) / 2 - (b.x - a.x - a.width) / 2.0
        assertTrue("$language after «$ctx»: «${a.getPrimaryCode().toChar()}»|«${b.getPrimaryCode().toChar()}» border moves $move px", move > 0)
        return Case(ctx, a, b, a.x + a.width - 1, Keyboard.Key.getCenterY(a), move)
    }

    /** After the one Persian letter (on a key) whose next letters move a border the most, with the shipped strength. */
    private fun strongest(): Case {
        val letters = kb.service.keys().keys.filter { it.getCodesCount() > 0 && table.language("fa")!!.indexOf(it.getPrimaryCode()) >= 0 && Character.isLetter(it.getPrimaryCode()) }
        val best = letters.map { case(it.getPrimaryCode().toChar().toString()) }.maxByOrNull { it.move }!!
        assertTrue("strongest border move ${best.move} px after «${best.context}»", best.move > 2)
        return best
    }

    private fun field(type: Int) = EditorInfo().apply {
        packageName = "com.example.notes"
        inputType = type
    }

    @Test
    fun `پ۴ج after a typed letter a tap near the border of an unlikely letter types the likely neighbour in a text field`() {
        assertTrue(kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("fa"))
        val c = strongest()
        kb.type(c.context)
        tap(c.x, c.y)
        assertEquals(c.context + c.likely.getPrimaryCode().toChar(), kb.field.value)
        // The drawn keys alone give the unlikely letter at that point (the hook off), after the same letter.
        kb.backspace()
        MirzaTouchAreas.sBias = null
        tap(c.x, c.y)
        assertEquals(c.context + c.unlikely.getPrimaryCode().toChar(), kb.field.value)
    }

    @Test
    fun `پ۴ج password, url and e-mail fields get the drawn keys, and a text field the touch areas again`() {
        for (type in listOf(
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
        )) {
            // A strength that makes every preference full, so the start of a word (all a password field composes) has
            // a border that moves when the touch areas are on.
            MirzaTouchBias.shared.strength = 0.01f
            kb.field.appReplace("")
            kb.open(field(type))
            val c = case("")
            assertTrue("border moves ${c.move} px", c.move > 2)
            tap(c.x, c.y)
            assertEquals("field type 0x${Integer.toHexString(type)}: the drawn key", c.unlikely.getPrimaryCode().toChar().toString(), kb.field.value)
        }
        kb.field.appReplace("")
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT))
        val c = case("")
        assertTrue("border moves ${c.move} px", c.move > 2)
        tap(c.x, c.y)
        assertEquals("a text field again", c.likely.getPrimaryCode().toChar().toString(), kb.field.value)
    }

    @Test
    fun `پ۴ج the drawn keys never change while the touch areas move`() {
        fun shapes() = kb.service.keys().keys.map { listOf(it.x, it.y, it.width, it.height) }
        val before = shapes()
        val c = strongest()
        kb.type(c.context)
        repeat(3) { tap(c.x, c.y) }
        kb.type("کتا")
        tap(c.x, c.y)
        kb.press(KeyCodes.SPACE)
        assertEquals(before, shapes())
    }
}
