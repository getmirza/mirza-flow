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
import com.anysoftkeyboard.keyboards.KeyboardAddOnAndBuilder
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
        MirzaTouchAreas.sOutsideKeysOnly = false
    }

    /** A bias on the shared table after [typed] (null: what is before the cursor is not known). */
    private fun bias(language: String, typed: CharSequence?) = MirzaTouchBias().also {
        it.table = table
        it.language = language
        if (typed == null) it.setContext("", 0, wordStart = false) else it.setContext(typed, typed.length, wordStart = true)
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
            val shared = bias(language, "")
            MirzaTouchAreas.sBias = shared
            val keys = letterKeys(layout)
            for (ctx in table.language(language)!!.contexts) {
                shared.setContext(ctx, ctx.length, wordStart = true)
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
        override fun prepare() = MirzaTouchAreas.ON
        override fun bias(code: Int) = when (code) { likely -> 1f; unlikely -> -1f; else -> 0f }
    }

    @Test
    fun `پ۴ج a touch inside a drawn key always selects it and a likely neighbour takes only the gap in the gap-only mode`() {
        MirzaTouchAreas.sOutsideKeysOnly = true // the mode before 6 Dec 2026; the default now also acts up to maxShift inside a key
        for ((id, language) in layouts) {
            val layout = TouchReplay.layout(context, id, language)
            val keys = letterKeys(layout)
            var pairs = 0
            for (a in keys) {
                // b: the next letter key to the right in the same row.
                val b = keys.filter { it.y == a.y && it.x > a.x }.minByOrNull { it.x } ?: continue
                val y = Keyboard.Key.getCenterY(a)
                val limit = shiftOf(a)
                MirzaTouchAreas.sBias = Fixed(likely = b.getPrimaryCode(), unlikely = a.getPrimaryCode())
                // With the strongest preference b takes the gap up to a's edge, never a touch inside a as drawn.
                assertEquals("$language «${a.getPrimaryCode().toChar()}» keeps a touch inside it", a.getPrimaryCode(), layout.tap(a.x + a.width - 1, y, false))
                if (b.x > a.x + a.width && 2 * limit > b.x - a.x - a.width) {
                    assertEquals("$language «${b.getPrimaryCode().toChar()}» takes the gap next to «${a.getPrimaryCode().toChar()}»", b.getPrimaryCode(), layout.tap(a.x + a.width, y, false))
                }
                // And the other way round.
                MirzaTouchAreas.sBias = Fixed(likely = a.getPrimaryCode(), unlikely = b.getPrimaryCode())
                assertEquals("$language «${b.getPrimaryCode().toChar()}» keeps a touch inside it", b.getPrimaryCode(), layout.tap(b.x, y, false))
                pairs++
            }
            assertTrue("$language neighbour pairs: $pairs", pairs >= 15)
        }
    }

    /** No preference between letters: every touch on the keyboard selects what the drawn keys give. */
    private object Even : MirzaTouchAreas.Bias {
        override fun prepare() = MirzaTouchAreas.ON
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
        kb.tap(kb.voiceView, app.getmirza.qalam.tr("صفحه‌کلید", "Keyboard")) // the first open is voice: show the keys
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

    /** A tap at (x, y) in key coordinates (the view adds its padding). */
    private fun tap(x: Int, y: Int) {
        kb.attachWindow()
        val view = kb.service.inputView as View
        val vx = (x + view.paddingLeft).toFloat()
        val vy = (y + view.paddingTop).toFloat()
        val t = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, vx, vy, 0))
        view.dispatchTouchEvent(MotionEvent.obtain(t, t + 40, MotionEvent.ACTION_UP, vx, vy, 0))
        kb.idle()
    }

    private class Case(val context: String, val unlikely: Keyboard.Key, val likely: Keyboard.Key, val x: Int, val y: Int, val move: Double)

    /**
     * On the keys shown now, after [ctx]: two neighbours in a row where the letter on the right is far likelier, and a
     * point in the gap at the left one's edge, that the likely letter takes (from the shared table).
     */
    private fun case(ctx: String, strength: Float = MirzaTouchBias.shared.strength): Case {
        val keys = kb.service.keys()
        val language = keys.defaultDictionaryLocale.orEmpty().substringBefore('_').substringBefore('-')
        val probe = bias(language, ctx).also { it.strength = strength }
        assertEquals("table row for «$ctx» in $language", MirzaTouchAreas.ON, probe.prepare())
        val letters = keys.keys.filter { it.getCodesCount() > 0 && !probe.bias(it.getPrimaryCode()).isNaN() }
        val pairs = letters.mapNotNull { a -> letters.filter { it.y == a.y && it.x > a.x }.minByOrNull { it.x }?.let { a to it } }
        val (a, b) = pairs.maxByOrNull { (a, b) -> probe.bias(b.getPrimaryCode()) - probe.bias(a.getPrimaryCode()) }!!
        // At a's outer edge (the first gap pixel): b takes it when shift * (biasB - biasA) exceeds the gap.
        val move = shiftOf(a).toDouble() * (probe.bias(b.getPrimaryCode()) - probe.bias(a.getPrimaryCode())) - (b.x - a.x - a.width).toDouble()
        return Case(ctx, a, b, a.x + a.width, Keyboard.Key.getCenterY(a), move)
    }

    /** After the one Persian letter (on a key) whose next letters move a border the most, with the shipped strength. */
    private fun strongest(): Case {
        val letters = kb.service.keys().keys.filter { it.getCodesCount() > 0 && table.language("fa")!!.indexOf(it.getPrimaryCode()) >= 0 && Character.isLetter(it.getPrimaryCode()) }
        val best = letters.map { case(it.getPrimaryCode().toChar().toString()) }.maxByOrNull { it.move }!!
        assertTrue("strongest border move ${best.move} px after «${best.context}»", best.move > 1)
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
        val view = kb.service.inputView as View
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
            assertTrue("border moves ${c.move} px", c.move > 1)
            tap(c.x, c.y)
            assertEquals("field type 0x${Integer.toHexString(type)}: the drawn key", c.unlikely.getPrimaryCode().toChar().toString(), kb.field.value)
        }
        kb.field.appReplace("")
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT))
        val c = case("")
        assertTrue("border moves ${c.move} px", c.move > 1)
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

    // ---- A6 review 1: shifted page, fields, the context, two thumbs ----

    @Test
    fun `پ۴ج the touch areas are on only in plain text fields with suggestions on`() {
        for (kind in FieldKind.values()) {
            assertEquals("$kind with suggestions", kind == FieldKind.TEXT, MirzaTouchBias.allows(kind, predictionOn = true))
            assertTrue("$kind without suggestions", !MirzaTouchBias.allows(kind, predictionOn = false))
        }
    }

    @Test
    fun `پ۴ج on the shifted page a key takes part with the letter it types`() {
        // The split Persian layout: the full one, which another test may have left on, has no second letters on shift.
        val chosen = KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId
        KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId = 0
        val layout = try { TouchReplay.layout(context, MirzaFullKeyboardApp.PERSIAN_KEYBOARD_ID, "fa") } finally { KeyboardAddOnAndBuilder.sMirzaPersianFullLayoutResId = chosen }
        val letters = layout.keyboard.keys.filter { it.getCodesCount() > 0 && Character.isLetter(it.getPrimaryCode()) }
        // b: a key whose shifted letter is another letter (ص → ض); a: the letter key on its left.
        val (a, b) = letters.filter { it.getCodeAtIndex(0, true) != it.getPrimaryCode() && Character.isLetter(it.getCodeAtIndex(0, true)) }
            .mapNotNull { b -> letters.filter { it.y == b.y && it.x < b.x }.maxByOrNull { it.x }?.let { it to b } }.first()
        val shiftBefore = MirzaTouchAreas.sMaxShift
        MirzaTouchAreas.sMaxShift = 0.3f // a wide band, so one grown key alone moves the border by several pixels
        try {
            // Only b's shifted letter has a preference.
            MirzaTouchAreas.sBias = Fixed(likely = b.getCodeAtIndex(0, true), unlikely = -1)
            assertEquals("shifted: the likely shifted letter", b.getCodeAtIndex(0, true), layout.tap(a.x + a.width, Keyboard.Key.getCenterY(a), true))
            assertEquals("not shifted: no preference, the drawn key", a.getPrimaryCode(), layout.tap(a.x + a.width, Keyboard.Key.getCenterY(a), false))
        } finally {
            MirzaTouchAreas.sMaxShift = shiftBefore
        }
    }

    /** What the real touch-to-key step gives at (x, y) on the keys shown now, after [ctx] (null: unknown context). */
    private fun predict(ctx: String?, x: Int, y: Int): Int? {
        val keys = kb.service.keys()
        val language = keys.defaultDictionaryLocale.orEmpty().substringBefore('_').substringBefore('-')
        val saved = MirzaTouchAreas.sBias
        MirzaTouchAreas.sBias = bias(language, ctx).also { it.strength = MirzaTouchBias.shared.strength }
        try {
            return com.anysoftkeyboard.keyboards.views.BenchKeyDetector(keys).tap(x, y, false)?.code
        } finally {
            MirzaTouchAreas.sBias = saved
        }
    }

    /** Points in the gaps between letter keys of a row, on the keys shown now. */
    private fun borderPoints(): List<Pair<Int, Int>> {
        val letters = kb.service.keys().keys.filter { it.getCodesCount() > 0 && table.language("fa")!!.indexOf(it.getPrimaryCode()) >= 0 }
        return letters.flatMap { a ->
            val y = Keyboard.Key.getCenterY(a)
            val b = letters.filter { it.y == a.y && it.x > a.x }.minByOrNull { it.x } ?: return@flatMap emptyList()
            (a.x + a.width until b.x).map { it to y }
        }
    }

    /** Persian letters on keys (one tap, not shifted). */
    private fun keyLetters(): List<Char> =
        kb.service.keys().keys.filter { it.getCodesCount() > 0 && table.language("fa")!!.indexOf(it.getPrimaryCode()) >= 0 && Character.isLetter(it.getPrimaryCode()) }.map { it.getPrimaryCode().toChar() }

    @Test
    fun `پ۴ج a field with suggestions off gets the drawn keys`() {
        MirzaTouchBias.shared.strength = 0.01f
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI or EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        val (x, y) = borderPoints().first { (x, y) -> predict("", x, y) != predict(null, x, y) }
        tap(x, y)
        assertEquals(predict(null, x, y)!!.toChar().toString(), kb.field.value)
    }

    @Test
    fun `پ۴ج with the cursor inside a word the context is the letters before the cursor`() {
        MirzaTouchBias.shared.strength = 0.01f
        kb.putOnScreen()
        val letters = keyLetters()
        // Two letters c d and a point where "after c" differs from "after c d" and from the drawn keys.
        val found = letters.asSequence().flatMap { c -> letters.asSequence().map { d -> "$c$d" } }.mapNotNull { cd ->
            borderPoints().firstOrNull { (x, y) -> predict(cd.take(1), x, y).let { it != predict(cd, x, y) && it != predict(null, x, y) } }?.let { cd to it }
        }.first()
        val (cd, point) = found
        kb.type(cd)
        kb.field.setSelection(1, 1)
        kb.idle(500)
        assertEquals("the engine restarted on the word", cd, kb.service.typedNow())
        tap(point.first, point.second)
        assertEquals("${cd[0]}${predict(cd.take(1), point.first, point.second)!!.toChar()}${cd[1]}", kb.field.value)
    }

    @Test
    fun `پ۴ج after a backspace into an earlier word the first-letter areas are not used`() {
        MirzaTouchBias.shared.strength = 0.01f
        val letters = keyLetters()
        val (c, point) = letters.asSequence().mapNotNull { c ->
            borderPoints().firstOrNull { (x, y) -> predict("", x, y).let { it != predict("$c", x, y) && it != predict(null, x, y) } }?.let { c to it }
        }.first()
        kb.type("$c")
        kb.space()
        kb.backspace()
        tap(point.first, point.second)
        val got = kb.field.value.last().code
        assertTrue("after «$c» and a backspace: «${got.toChar()}» is the start-of-word letter", got != predict("", point.first, point.second))
    }

    private fun pointerEvent(down: Long, at: Long, action: Int, points: List<Pair<Int, Int>>, ids: List<Int> = points.indices.toList()): MotionEvent {
        val props = Array(points.size) { i -> MotionEvent.PointerProperties().apply { id = ids[i]; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val coords = Array(points.size) { i -> MotionEvent.PointerCoords().apply { x = points[i].first.toFloat(); y = points[i].second.toFloat(); pressure = 1f; size = 1f } }
        return MotionEvent.obtain(down, at, action, points.size, props, coords, 0, 0, 1f, 1f, 0, 0, 0, 0)
    }

    @Test
    fun `پ۴ج a second thumb that lands before the first letter is written gets the drawn keys`() {
        MirzaTouchBias.shared.strength = 0.01f
        val first = kb.service.keys().keys.first { it.getPrimaryCode() == 'ن'.code }
        val fKey = Keyboard.Key.getCenterX(first) to Keyboard.Key.getCenterY(first)
        // A point the start-of-word areas give to another letter than the drawn keys (the stale context).
        val pKey = borderPoints().first { (x, y) -> predict("", x, y) != predict(null, x, y) && kotlin.math.abs(x - fKey.first) > first.width }
        kb.attachWindow()
        val view = kb.service.inputView as View
        fun v(point: Pair<Int, Int>) = point.first + view.paddingLeft to point.second + view.paddingTop
        val f = v(fKey)
        val p = v(pKey)
        val t = SystemClock.uptimeMillis()
        view.dispatchTouchEvent(pointerEvent(t, t, MotionEvent.ACTION_DOWN, listOf(f)))
        view.dispatchTouchEvent(pointerEvent(t, t + 30, MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(f, p)))
        view.dispatchTouchEvent(pointerEvent(t, t + 60, MotionEvent.ACTION_POINTER_UP or (0 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), listOf(f, p)))
        view.dispatchTouchEvent(pointerEvent(t, t + 90, MotionEvent.ACTION_UP, listOf(p), ids = listOf(1)))
        kb.idle()
        assertEquals("ن" + predict(null, pKey.first, pKey.second)!!.toChar(), kb.field.value)
    }
}
