package app.getmirza.keyboard.full

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.StyleSpan
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import com.anysoftkeyboard.mirza.MirzaLangKey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Owner, 29 Nov, choosing from six drawings: «آخری خیلی خوب شده». The language key shows a small globe and under it
 * «فا | EN», the language typed now bold (spec ن۲۰). Drawn by the real keyboard view.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-xxhdpi",
    shadows = [ShadowTestWordList::class],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaLangKeyTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        kb.start()
        kb.attachWindow()
        kb.open(kb.textField())
    }

    @After
    fun tearDown() = kb.stop()

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()

    private fun letters(language: String) {
        repeat(4) { if (!locale().startsWith(language)) kb.press(KeyCodes.MODE_ALPHABET) }
        kb.idle()
        assertTrue("on the $language letters: ${locale()}", locale().startsWith(language))
    }

    internal class Run(val text: String, val x: Float, val y: Float, val bold: Boolean)

    /** A canvas that notes every piece of text drawn on it and where. */
    internal class Recorder(bitmap: Bitmap) : Canvas(bitmap) {
        val runs = mutableListOf<Run>()
        private var dx = 0f
        private var dy = 0f
        private val saved = ArrayDeque<Pair<Float, Float>>()

        private fun note(text: CharSequence, x: Float, y: Float, paint: Paint) {
            val bold = paint.isFakeBoldText || paint.typeface?.isBold == true || (paint.typeface?.weight ?: 400) >= 600
            runs += Run(text.toString(), x + dx, y + dy, bold)
        }

        override fun translate(x: Float, y: Float) { dx += x; dy += y; super.translate(x, y) }
        override fun save(): Int { saved.addLast(dx to dy); return super.save() }
        override fun restore() { saved.removeLastOrNull()?.let { dx = it.first; dy = it.second }; super.restore() }
        override fun restoreToCount(saveCount: Int) {
            while (saved.size >= saveCount && saved.isNotEmpty()) saved.removeLast().let { dx = it.first; dy = it.second }
            super.restoreToCount(saveCount)
        }
        override fun drawText(text: String, x: Float, y: Float, paint: Paint) { note(text, x, y, paint); super.drawText(text, x, y, paint) }
        override fun drawText(text: CharArray, index: Int, count: Int, x: Float, y: Float, paint: Paint) {
            note(String(text, index, count), x, y, paint); super.drawText(text, index, count, x, y, paint)
        }
        override fun drawText(text: CharSequence, start: Int, end: Int, x: Float, y: Float, paint: Paint) {
            note(text.subSequence(start, end), x, y, paint); super.drawText(text, start, end, x, y, paint)
        }
        override fun drawTextRun(text: CharArray, index: Int, count: Int, ctxIndex: Int, ctxCount: Int, x: Float, y: Float, isRtl: Boolean, paint: Paint) {
            note(String(text, index, count), x, y, paint); super.drawTextRun(text, index, count, ctxIndex, ctxCount, x, y, isRtl, paint)
        }
        override fun drawTextRun(text: CharSequence, start: Int, end: Int, ctxStart: Int, ctxEnd: Int, x: Float, y: Float, isRtl: Boolean, paint: Paint) {
            note(text.subSequence(start, end), x, y, paint); super.drawTextRun(text, start, end, ctxStart, ctxEnd, x, y, isRtl, paint)
        }
    }

    /** The text written on the language key, left to right, with the bold part in [brackets]. */
    private fun langKeyText(): String {
        val view = kb.service.inputView as AnyKeyboardViewBase
        val canvas = Recorder(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888))
        view.invalidateAllKeys()
        view.draw(canvas)
        val key = kb.service.keys().keys.first { it.primaryCode == KeyCodes.MODE_ALPHABET }
        val left = key.x + view.paddingLeft
        val top = key.y + view.paddingTop
        return canvas.runs
            .filter { it.x >= left && it.x < left + key.width && it.y >= top && it.y < top + key.height }
            .sortedBy { it.x }
            .joinToString("") { if (it.bold) "[${it.text.trim()}]" else it.text }
            .replace(" ", "")
    }

    /** How far the ink of the key's lower part stays from its left and from its right edge, in pixels. */
    private fun lowerMargins(): Pair<Int, Int> {
        val view = kb.service.inputView as AnyKeyboardViewBase
        val all = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.invalidateAllKeys()
        view.draw(Canvas(all))
        val k = kb.service.keys().keys.first { it.primaryCode == KeyCodes.MODE_ALPHABET }
        val key = Bitmap.createBitmap(all, k.x + view.paddingLeft, k.y + view.paddingTop, k.width, k.height)
        val bg = key.getPixel(key.width / 2, key.height / 10)
        fun ink(p: Int) = Math.abs(android.graphics.Color.red(p) - android.graphics.Color.red(bg)) +
            Math.abs(android.graphics.Color.green(p) - android.graphics.Color.green(bg)) +
            Math.abs(android.graphics.Color.blue(p) - android.graphics.Color.blue(bg)) > 120
        var first = key.width
        var last = -1
        for (y in key.height * 6 / 10 until key.height * 9 / 10) for (x in key.width / 8 until key.width * 7 / 8) {
            if (ink(key.getPixel(x, y))) { first = minOf(first, x); last = maxOf(last, x) }
        }
        assertTrue("there is writing under the globe", last >= 0)
        return first to key.width - 1 - last
    }

    @Test
    fun `the language key writes both languages under the globe, the language now bold`() {
        letters("fa")
        assertEquals("[فا]|EN", langKeyText())
        letters("en")
        assertEquals("فا|[EN]", langKeyText())
    }

    /**
     * Owner, 5 Dec («علامت تغییر زبان تو حالت علائمی هم ایکنش تغییر می‌کنه»): the symbols pages write the same line under
     * the globe as the letters they came from: both languages, the one being typed bold.
     */
    @Test
    fun `the symbols pages write the same line as the letters, the language they came from bold`() {
        for ((language, line) in listOf("fa" to "[فا]|EN", "en" to "فا|[EN]")) {
            letters(language)
            assertEquals(line, langKeyText())
            kb.press(KeyCodes.MODE_SYMBOLS)
            assertTrue("on a symbols page", kb.service.keys() is com.anysoftkeyboard.keyboards.GenericKeyboard)
            assertEquals("$language, symbols page 1", line, langKeyText())
            kb.press(KeyCodes.MODE_SYMBOLS)
            assertEquals("$language, symbols page 2", line, langKeyText())
            kb.press(KeyCodes.KEYBOARD_MODE_CHANGE)
            kb.idle()
        }
    }

    @Test
    fun `the number pads have no language key`() {
        for (type in listOf(android.text.InputType.TYPE_CLASS_PHONE, android.text.InputType.TYPE_CLASS_NUMBER, android.text.InputType.TYPE_CLASS_DATETIME)) {
            kb.open(android.view.inputmethod.EditorInfo().apply { packageName = "ir.bank.mobile"; inputType = type })
            assertTrue("type $type", kb.service.keys().keys.none { it.primaryCode == KeyCodes.MODE_ALPHABET })
        }
    }

    /** The first build drew «فا | EN» from the key's left edge, its pieces run into each other (29 Nov). */
    @Test
    fun `the line under the globe sits in the middle of the key`() {
        for (language in listOf("fa", "en")) {
            letters(language)
            val (left, right) = lowerMargins()
            val width = kb.service.keys().keys.first { it.primaryCode == KeyCodes.MODE_ALPHABET }.width
            assertTrue("on $language: $left px from the left, $right px from the right", Math.abs(left - right) <= width / 10)
        }
    }

    @Test
    fun `persian stays first and the language typed now is bold`() {
        val on = arrayOf("fa", "en", "ar")
        for ((now, next) in listOf("fa" to "en", "en" to "ar")) {
            val line = MirzaLangKey.caption(now, on, next, 0x80000000.toInt())!!
            assertEquals("فا | EN", line.toString())
            val bold = (line as Spanned).getSpans(0, line.length, StyleSpan::class.java).single { it.style == Typeface.BOLD }
            assertEquals("on $now", if (now == "fa") "فا" else "EN", line.subSequence(line.getSpanStart(bold), line.getSpanEnd(bold)).toString())
        }
        assertEquals("on Arabic", "فا | عر", MirzaLangKey.caption("ar", on, "fa", 0).toString())
        assertEquals("Persian and Arabic only", "فا | عر", MirzaLangKey.caption("fa", arrayOf("fa", "ar"), "ar", 0).toString())
    }

    @Test
    fun `with one language the key keeps the plain globe`() {
        assertNull(MirzaLangKey.caption("fa", arrayOf("fa"), "fa", 0))
        assertNull(MirzaLangKey.caption("fa", null, null, 0))
    }
}
