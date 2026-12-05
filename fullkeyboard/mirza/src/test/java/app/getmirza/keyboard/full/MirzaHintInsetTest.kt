package app.getmirza.keyboard.full

import android.graphics.Bitmap
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Owner, 5 Dec: the small corner letter of a key («ئ» on «ی») sat too near the key's edge; it keeps a clear inset. */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-xxhdpi",
    shadows = [ShadowTestWordList::class],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaHintInsetTest {
    private val kb = KeyboardHarness()

    @Before
    fun setUp() {
        kb.start()
        kb.attachWindow()
        kb.open(kb.textField())
        repeat(4) { if (!kb.service.keys().defaultDictionaryLocale.orEmpty().startsWith("fa")) kb.press(KeyCodes.MODE_ALPHABET) }
    }

    @After
    fun tearDown() = kb.stop()

    @Test
    fun `the corner letter of a key keeps at least 3dp from the key's side edge`() {
        val view = kb.service.inputView as AnyKeyboardViewBase
        val canvas = MirzaLangKeyTest.Recorder(Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888))
        view.invalidateAllKeys()
        view.draw(canvas)
        val density = view.resources.displayMetrics.density
        var checked = 0
        for ((code, hint) in listOf('ص'.code to "ض", 'ی'.code to "ئ", 'ع'.code to "غ")) {
            val key = kb.service.keys().keys.firstOrNull { it.primaryCode == code } ?: continue
            val run = canvas.runs.firstOrNull { it.text == hint && it.x >= key.x + view.paddingLeft && it.x < key.x + view.paddingLeft + key.width && it.y < key.y + view.paddingTop + key.height / 2 } ?: continue
            val fromLeft = run.x - (key.x + view.paddingLeft)
            val fromRight = (key.x + view.paddingLeft + key.width) - run.x
            assertTrue("«$hint» on key $code: ${fromLeft}px from the left edge, ${fromRight}px from the right, needs 3dp = ${3 * density}", minOf(fromLeft, fromRight) >= 3 * density)
            checked++
        }
        assertTrue("at least one corner letter was found and checked", checked >= 1)
    }
}
