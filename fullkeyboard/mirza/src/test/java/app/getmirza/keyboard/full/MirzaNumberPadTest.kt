package app.getmirza.keyboard.full

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The number pad in a bank amount field (owner, 27 Nov: our pad beside Samsung's, «کیبورد عددی ها جایی کار داره»).
 * On his phone the space key read «phone» in English, and the enter key of a «Done» field was a plain white disc: the
 * check mark inside the icon was filled over, so nothing said what the key does.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaNumberPadTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        kb.start()
        kb.attachWindow()
    }

    @After
    fun tearDown() = kb.stop()

    private fun view() = kb.service.inputView as AnyKeyboardViewBase

    private fun field(type: Int) = EditorInfo().apply {
        packageName = "com.example.bank"
        inputType = type
        imeOptions = EditorInfo.IME_ACTION_DONE
    }

    @Test
    fun `the space key of the phone pad shows no English name`() {
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
        assertEquals("the phone pad is open", "phone_symbols_keyboard", kb.service.keys().keyboardId)
        assertEquals("no «phone» on the space key", "", view().getSpaceKeyNameForTests().toString())
    }

    /**
     * The phone pad's digits were small old pictures, blurred and grey when scaled up (emulator, 27 Nov). They are text
     * now, sharp in every theme, like the number pad's.
     */
    @Test
    fun `the phone pad digits are sharp text, not pictures`() {
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
        val digits = kb.service.keys().keys.filter { it.primaryCode in '0'.code..'9'.code }
        assertEquals("ten digit keys", 10, digits.size)
        for (key in digits) {
            assertEquals("${key.primaryCode.toChar()} has no picture", null, key.icon)
            assertEquals("${key.primaryCode.toChar()} is written", key.primaryCode.toChar().toString(), key.label?.toString())
        }
    }

    @Test
    fun `a text field still shows the language on the space key`() {
        kb.open(field(EditorInfo.TYPE_CLASS_PHONE))
        kb.open(kb.textField())
        assertTrue("the language name is back: ${view().getSpaceKeyNameForTests()}", view().getSpaceKeyNameForTests().isNotEmpty())
    }

    /** Pixels of the icon, drawn 96 px, that are see-through within 6 px of the centre (where the check mark is). */
    private fun holesNearCentre(icon: Int): Int {
        val drawable = ContextCompat.getDrawable(context, icon)!!
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        drawable.setBounds(0, 0, 96, 96)
        drawable.draw(Canvas(bitmap))
        var holes = 0
        for (x in 36 until 60) for (y in 36 until 60) if (Color.alpha(bitmap.getPixel(x, y)) < 128) holes++
        return holes
    }

    @Test
    fun `the Done icon shows its check mark, light and dark`() {
        for ((name, icon) in listOf(
            "dark" to com.anysoftkeyboard.addons.keyboardthemes.R.drawable.mirza_dark_ic_done,
            "light" to com.anysoftkeyboard.addons.keyboardthemes.R.drawable.mirza_light_ic_done,
        )) {
            assertTrue("$name: the check mark is cut out of the disc", holesNearCentre(icon) > 20)
        }
    }
}
