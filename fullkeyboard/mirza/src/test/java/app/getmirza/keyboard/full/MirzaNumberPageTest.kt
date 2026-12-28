package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.ToggleRow
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.api.KeyCodes
import com.anysoftkeyboard.keyboards.Keyboard
import com.anysoftkeyboard.keyboards.KeyboardSwitcher
import com.anysoftkeyboard.keyboards.views.AnyKeyboardViewBase
import java.io.File
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * «صفحه‌ی عددی» (owner, 28 Dec 2026; a person types PINs all day in fields that open on the letters): with the setting on,
 * holding «۱۲۳» opens big digits on any field; with it off nothing changes. Driven by real touches on the real view.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MirzaNumberPageTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val page = KeyboardSwitcher.MIRZA_NUMBER_PAGE_ID

    @Before
    fun setUp() {
        MirzaNumberPage.set(context, true)
        kb.start()
        kb.attachWindow()
        kb.open(password())
        kb.idle(300)
    }

    @After
    fun tearDown() {
        kb.stop()
        MirzaNumberPage.set(context, false)
    }

    private fun password() = EditorInfo().apply {
        packageName = "com.example.bank"
        inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD
        imeOptions = EditorInfo.IME_ACTION_DONE
    }

    private fun view() = kb.service.inputView as View
    private fun id() = kb.service.keys().keyboardId
    private fun key(code: Int) = kb.service.keys().keys.first { it.primaryCode == code }

    private fun touch(key: Keyboard.Key, holdMs: Long) {
        val x = Keyboard.Key.getCenterX(key).toFloat()
        val y = Keyboard.Key.getCenterY(key).toFloat()
        val down = SystemClock.uptimeMillis()
        view().dispatchTouchEvent(MotionEvent.obtain(down, down, MotionEvent.ACTION_DOWN, x, y, 0))
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(holdMs))
        view().dispatchTouchEvent(MotionEvent.obtain(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y, 0))
        kb.idle(300)
    }

    private fun symbolsKey() = kb.service.keys().keys.first { it.primaryCode == KeyCodes.MODE_SYMBOLS || it.primaryCode == KeyCodes.KEYBOARD_MODE_CHANGE }
    private fun hold() = touch(symbolsKey(), 900)

    @Test
    fun `holding 123 in a password field opens the big digits, and they type a PIN in English digits`() {
        hold()
        assertEquals(page, id())
        assertTrue(KeyboardSwitcher.isMirzaPad(kb.service.keys()))
        assertEquals("the hold types nothing", "", kb.field.value)
        for (d in "0912583746") touch(key(d.code), 30)
        assertEquals("0912583746", kb.field.value)
        assertEquals("the page stays", page, id())
        touch(key(KeyCodes.DELETE), 30)
        assertEquals("091258374", kb.field.value)
    }

    @Test
    fun `its keys go back to the letters and to the symbols`() {
        val letters = id()
        hold()
        assertEquals("اب", key(KeyCodes.KEYBOARD_MODE_CHANGE).label.toString())
        touch(key(KeyCodes.KEYBOARD_MODE_CHANGE), 30)
        assertEquals(letters, id())
        hold()
        touch(key(KeyCodes.MODE_SYMBOLS), 30)
        assertEquals("the first symbols page", "mirza_symbols_fa", id())
        hold()
        assertEquals("a hold on a symbols page opens it too", page, id())
        touch(key(KeyCodes.KEYBOARD_MODE_CHANGE), 30)
        touch(symbolsKey(), 30)
        assertEquals("a tap still opens the symbols", "mirza_symbols_fa", id())
    }

    @Test
    fun `space and a sign keep the page, a new field starts on the letters`() {
        val letters = id()
        kb.open(kb.textField())
        hold()
        for (c in listOf('1'.code, KeyCodes.SPACE, '2'.code, '-'.code, '3'.code, '.'.code, '4'.code)) kb.press(c)
        assertEquals("1 2-3.4", kb.field.value)
        assertEquals(page, id())
        kb.open(password())
        assertEquals(letters, id())
    }

    @Test
    fun `a restart of the same field keeps the page`() {
        hold()
        kb.press('1'.code)
        kb.service.onStartInputView(password(), true)
        kb.idle()
        assertEquals(page, id())
    }

    @Test
    fun `off, the hold does not open it`() {
        MirzaNumberPage.set(context, false)
        hold()
        assertNotEquals(page, id())
        assertFalse("the letters are as they were", KeyboardSwitcher.isMirzaPad(kb.service.keys()))
    }

    @Test
    fun `a number field keeps its own pad`() {
        kb.open(EditorInfo().apply { packageName = "com.example.bank"; inputType = EditorInfo.TYPE_CLASS_NUMBER })
        kb.press(KeyCodes.MIRZA_NUMBER_PAGE)
        assertEquals("numbers_symbols_keyboard", id())
    }

    @Test
    fun `it fills the letters' height and width, four rows of four, every key named`() {
        val height = kb.service.keys().height
        hold()
        val pad = kb.service.keys()
        assertEquals(height, pad.height)
        val rows = pad.keys.groupBy { it.y }.toSortedMap().values.map { r -> r.sortedBy { it.x } }
        assertEquals(listOf(4, 4, 4, 4), rows.map { it.size })
        val width = (view() as AnyKeyboardViewBase).themedKeyboardDimens.keyboardMaxWidth
        for (r in rows) assertEquals(width, r.last().x + r.last().width)
        // For a look by eye: build/number_page.png
        val bitmap = Bitmap.createBitmap(view().width, view().height, Bitmap.Config.ARGB_8888)
        view().draw(Canvas(bitmap))
        File("build/number_page.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `the setting is off for a new install and its row in the layout settings turns it on`() {
        com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences.create(context).edit().remove("mirza_number_page").apply()
        MirzaNumberPage.load(context)
        assertFalse(KeyboardSwitcher.sMirzaNumberPageOnHold)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
        val row = all(MirzaKeysSettings.sections(activity)[2].view!!).filterIsInstance<ToggleRow>()
            .first { r -> all(r).any { (it as? android.widget.TextView)?.text?.toString() == tr("صفحه‌ی عددی", "Number page") } }
        assertFalse(row.isChecked)
        row.performClick()
        assertTrue(MirzaNumberPage.isOn(context))
        assertTrue(KeyboardSwitcher.sMirzaNumberPageOnHold)
    }
}
