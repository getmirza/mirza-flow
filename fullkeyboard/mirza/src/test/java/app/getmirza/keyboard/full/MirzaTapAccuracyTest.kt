package app.getmirza.keyboard.full

import android.os.SystemClock
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.random.Random

/**
 * Card 120 (Mr. Zare, 14 Dec 2026: «بعضی کلیدها حرفی را که نشان می‌دهند تایپ نمی‌کنند»; he went back to Samsung).
 * Real touches on the real key view, in both Persian layouts:
 * 1. every letter key, tapped at its centre and near its four edges, types the letter it shows;
 * 2. a long Persian text typed with a thumb's scatter: how many taps land on another key than the one aimed at, here and
 *    under plain key bounds (what a keyboard with no touch correction does), and how many words the engine changes
 *    after the space.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaTapAccuracyTest {
    private val kb = KeyboardHarness()

    private fun start(full: Boolean) {
        Keyboard.sMirzaNumberRowShown = true
        MirzaPersianLayout.set(ApplicationProvider.getApplicationContext(), full)
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard"))
        kb.attachWindow()
    }

    @After
    fun tearDown() {
        ShadowTestWordList.override = null
        MirzaPersianLayout.set(ApplicationProvider.getApplicationContext(), false)
        kb.stop()
    }

    private fun view() = kb.service.inputView as AnyKeyboardViewBase
    private fun now() = SystemClock.uptimeMillis()

    private fun tapAt(x: Float, y: Float, holdMs: Long = 60) {
        val down = now()
        view().dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        kb.idle(holdMs)
        view().dispatchTouchEvent(MotionEvent.obtain(down, now(), MotionEvent.ACTION_UP, x, y, 0))
        kb.idle(80)
    }

    private fun isPersianLetter(c: Int) = c in 0x0621..0x06D3 && Character.isLetter(c)

    private fun letterKeys() = kb.service.keys().keys.filter { isPersianLetter(it.primaryCode) }

    private fun everyKeyTypesItsLabel(full: Boolean): List<String> {
        start(full)
        val bad = ArrayList<String>()
        for (key in letterKeys()) {
            val shown = key.label?.toString().orEmpty()
            // The view reads a touch as its x and y minus its own padding (3 px at the left here), and a key's place is
            // counted without it. Without the padding, «left» landed on the key's first pixel and «right» 8 px inside,
            // not 38% of the key's size from its centre on each side (seen 21 Dec 2026 on the 11-column Google rows).
            val cx = Keyboard.Key.getCenterX(key).toFloat() + view().paddingLeft
            val cy = Keyboard.Key.getCenterY(key).toFloat() + view().paddingTop
            val dx = key.width * 0.38f
            val dy = key.height * 0.38f
            for ((name, p) in listOf("centre" to (cx to cy), "right" to (cx + dx to cy), "left" to (cx - dx to cy), "top" to (cx to cy - dy), "bottom" to (cx to cy + dy))) {
                kb.field.appReplace("")
                kb.idle()
                tapAt(p.first, p.second)
                val typed = kb.field.value
                if (typed != shown) bad += "«$shown» $name → «$typed»"
            }
        }
        return bad
    }

    @Test
    fun `split layout every letter key types the letter it shows, at its centre and near its edges`() {
        val bad = everyKeyTypesItsLabel(full = false)
        assertEquals("keys that typed another letter: $bad", emptyList<String>(), bad)
    }

    @Test
    fun `full layout every letter key types the letter it shows, at its centre and near its edges`() {
        val bad = everyKeyTypesItsLabel(full = true)
        assertEquals("keys that typed another letter: $bad", emptyList<String>(), bad)
    }

    /** About 600 letters of everyday Persian. */
    private val TEXT = (
        "سلام امروز صبح زود از خانه بیرون رفتم تا به جلسه برسم ولی ترافیک خیلی سنگین بود " +
            "دوستم گفت بهتر است با مترو برویم چون زودتر می رسیم و هزینه کمتری دارد " +
            "بعد از جلسه با هم ناهار خوردیم و درباره برنامه هفته بعد صحبت کردیم " +
            "قرار شد گزارش کار را تا پنجشنبه آماده کنم و برای همه بفرستم " +
            "شب هم کتاب تازه ای را که خریده بودم شروع کردم و خیلی از آن خوشم آمد"
        ).split(' ')

    /** Taps [TEXT] with a thumb's scatter (normal, sigma = [sigma] of the key size) and counts misses. */
    private fun scatterTyping(full: Boolean, sigma: Float): String {
        val keys = kb.service.keys().keys
        val byChar = letterKeys().associateBy { it.primaryCode }
        val space = keys.first { it.primaryCode == KeyCodes.SPACE }
        val rnd = Random(120)
        fun gauss(): Float {
            val u = 1.0 - rnd.nextDouble(); val v = rnd.nextDouble()
            return (kotlin.math.sqrt(-2 * kotlin.math.ln(u)) * kotlin.math.cos(2 * Math.PI * v)).toFloat()
        }
        // The key a keyboard with no correction would give: the one whose bounds hold the point.
        fun plainKey(x: Float, y: Float) = keys.firstOrNull { x >= it.x && x < it.x + it.width && y >= it.y && y < it.y + it.height }
        var taps = 0; var missHere = 0; var missPlain = 0
        var wordsTyped = 0; var wordsChanged = 0; var rawWrong = 0
        val changed = ArrayList<String>()
        kb.field.appReplace("")
        kb.idle()
        for (word in TEXT) {
            val before = kb.field.value
            var typedWord = ""
            for (c in word) {
                val key = byChar[c.code] ?: continue
                val x = Keyboard.Key.getCenterX(key) + gauss() * sigma * key.width
                val y = Keyboard.Key.getCenterY(key) + gauss() * sigma * key.height
                val pre = kb.field.value
                tapAt(x, y)
                val got = kb.field.value.removePrefix(pre)
                taps++
                if (got != c.toString()) missHere++
                if (plainKey(x, y)?.primaryCode != key.primaryCode) missPlain++
                typedWord += got
            }
            if (typedWord != word) rawWrong++
            tapAt(Keyboard.Key.getCenterX(space).toFloat(), Keyboard.Key.getCenterY(space).toFloat())
            val written = kb.field.value.removePrefix(before).trim()
            wordsTyped++
            if (written != typedWord) { wordsChanged++; if (changed.size < 12) changed += "$typedWord→$written" }
        }
        return "full=$full sigma=$sigma taps=$taps miss(mirza)=$missHere (${"%.1f".format(100.0 * missHere / taps)}%) " +
            "miss(plain bounds)=$missPlain (${"%.1f".format(100.0 * missPlain / taps)}%) words=$wordsTyped " +
            "words with a wrong letter=$rawWrong words changed after space=$wordsChanged $changed"
    }

    /**
     * The real Persian word list with its frequencies (the swipe export, about 82k words), so the engine's corrections
     * after the space are the ones a phone makes; the 12-word test list would change every unknown word.
     */
    private fun realWords(): List<androidx.core.util.Pair<String, Int>>? {
        val file = java.io.File("build/swipe-parity/words.tsv").takeIf { it.isFile } ?: return null
        return file.readLines().mapNotNull { l -> l.split('\t').takeIf { it.size == 2 }?.let { androidx.core.util.Pair.create(it[0], it[1].toInt()) } }
            // The dictionary keeps only its first few thousand words: the most frequent go first.
            .sortedByDescending { it.second }
    }

    private fun report(full: Boolean) {
        val words = realWords()
        org.junit.Assume.assumeTrue("needs build/swipe-parity/words.tsv (SwipeParityExportTest)", words != null)
        ShadowTestWordList.override = words
        start(full)
        println("TAP-ACCURACY " + listOf(0.15f, 0.25f).joinToString("\nTAP-ACCURACY ") { scatterTyping(full, it) })
    }

    @Test
    fun `report scatter typing on the split layout`() = report(full = false)

    @Test
    fun `report scatter typing on the full layout`() = report(full = true)
}
