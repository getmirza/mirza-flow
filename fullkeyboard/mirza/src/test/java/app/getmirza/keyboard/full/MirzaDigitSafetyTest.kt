package app.getmirza.keyboard.full

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import app.getmirza.qalam.tr
import com.anysoftkeyboard.AnySoftKeyboardRobolectricTestRunner
import com.anysoftkeyboard.keyboards.Keyboard
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Wave 2b review of the digits (D-1 … D-5): the conversion writes exactly the selected range or nothing; the field's
 * declared kind and a whole-word hint decide the digit shape; a second tap gives the exact original back; the
 * per-app memory keeps what was learned while it was still reading; a password field offers no smart paste and no
 * «میرزا» row. The real service on a fake field, and the plain rules on their own.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaDigitSafetyTest {
    private val kb = KeyboardHarness()
    private val field get() = kb.field
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
    }

    @After
    fun tearDown() {
        MirzaLetterDigits.set(kb.service, MirzaLetterDigits.Choice.PERSIAN)
        kb.stop()
    }

    private fun select(start: Int, end: Int) {
        field.setSelection(start, end)
        kb.idle()
    }

    private fun convert(label: String) {
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        kb.tap(kb.topBar.view, label)
    }

    private val toLatin = tr("عدد لاتین", "Latin digits")
    private val toPersian = tr("عدد فارسی", "Persian digits")

    // ---- D-1: exactly the range, or nothing ----

    @Test
    fun `D-1 an editor that refuses the range replacement changes nothing and the batch is closed`() {
        field.appReplace("کد ۴۸۲۹ و ۱۲ ")
        select(3, 7)
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        field.failReplaceText = true
        kb.tap(kb.topBar.view, toLatin)
        assertEquals("کد ۴۸۲۹ و ۱۲ ", field.value)
        assertEquals(0, field.batchDepth)
    }

    @Test
    fun `D-1 an editor that moves the selection during the conversion never gets other text changed`() {
        field.appReplace("کد ۴۸۲۹ و ۱۲ ")
        select(3, 7)
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        field.onBeginBatch = { field.setSelection(10, 12) } // the app moves the selection to «۱۲» meanwhile
        kb.tap(kb.topBar.view, toLatin)
        assertEquals("the range moved: nothing is written", "کد ۴۸۲۹ و ۱۲ ", field.value)
        assertEquals(0, field.batchDepth)
    }

    /** Android 13 and older have no range replacement: the selection must take the range and the commit succeed. */
    @Test
    fun `D-1 without a range replacement a refused or moved selection or a refused commit writes nothing`() {
        field.appReplace("کد ۴۸۲۹ و ۱۲ ")
        kb.idle()
        val snap = SelectionSnapshot("۴۸۲۹", 3, 7)
        val read = { field.selection.let { (a, b) -> SelectionSnapshot(field.value.substring(a, b), a, b) } }
        fun result() = MirzaRangeEdit.replace(field, snap, "4829", rangeReplace = false, read = read)
        fun replace() = result() != MirzaRangeEdit.Result.NOT_WRITTEN

        field.setSelection(3, 7)
        field.failSelection = true
        field.selectionShift = 0
        // The selection is already right, but a refused setSelection is not trusted.
        assertFalse(replace())
        assertEquals("کد ۴۸۲۹ و ۱۲ ", field.value)
        field.failSelection = false

        field.setSelection(3, 7)
        field.selectionShift = 7 // the editor puts the selection elsewhere
        assertFalse(replace())
        assertEquals("کد ۴۸۲۹ و ۱۲ ", field.value)
        field.selectionShift = 0

        field.setSelection(3, 7)
        field.failCommit = true
        assertFalse(replace())
        assertEquals("کد ۴۸۲۹ و ۱۲ ", field.value)
        field.failCommit = false

        field.setSelection(3, 7)
        assertEquals(MirzaRangeEdit.Result.WRITTEN_SELECTED, result())
        assertEquals("کد 4829 و ۱۲ ", field.value)
        assertEquals(3 to 7, field.selection)
        assertEquals(0, field.batchDepth)
    }

    // ---- D-3: nothing lost on the way back ----

    @Test
    fun `D-3 converting mixed digits and back gives exactly the original`() {
        field.appReplace("قیمت 12 و ٤۵ تومان ")
        select(0, 14)
        convert(toLatin)
        assertEquals("قیمت 12 و 45 تومان ", field.value)
        convert(toPersian)
        assertEquals("the very same text", "قیمت 12 و ٤۵ تومان ", field.value)
    }

    @Test
    fun `D-3 after another edit the second tap converts as usual`() {
        field.appReplace("قیمت 12 و ٤۵ ")
        select(0, 12)
        convert(toLatin)
        assertEquals("قیمت 12 و 45 ", field.value)
        select(0, 4)
        select(0, 12) // the selection moved away and back: the memory is gone
        convert(toPersian)
        assertEquals("قیمت ۱۲ و ۴۵ ", field.value)
    }

    @Test
    fun `D-3 versions, addresses, dates, times and a cut number keep their marks`() {
        val table = listOf(
            // text, to Persian, to Latin
            Triple("1.2.3", "۱.۲.۳", "1.2.3"),
            Triple("192.168.1.1", "۱۹۲.۱۶۸.۱.۱", "192.168.1.1"),
            Triple("v2.10.4", "v۲.۱۰.۴", "v2.10.4"),
            Triple("1402/09/04 12:30", "۱۴۰۲/۰۹/۰۴ ۱۲:۳۰", "1402/09/04 12:30"),
            Triple("1,2 و 3", "۱,۲ و ۳", "1,2 و 3"),
            Triple("12,50", "۱۲,۵۰", "12,50"),
            Triple(",500", ",۵۰۰", ",500"),
            Triple("12,500", "۱۲٬۵۰۰", "12,500"),
            Triple("1,234.5", "۱٬۲۳۴٫۵", "1,234.5"),
            Triple("۱٫۲٫۳", "۱٫۲٫۳", "1٫2٫3"),
            Triple("۱٫۵", "۱٫۵", "1.5"),
            Triple("٫۵ و ۵٬", "٫۵ و ۵٬", "٫5 و 5٬"),
        )
        for ((text, persian, latin) in table) {
            assertEquals("to Persian: $text", persian, Digits.toPersian(text))
            assertEquals("to Latin: $text", latin, Digits.toLatin(text))
        }
    }

    @Test
    fun `D-3 a selection that cuts through a number converts its digits only and comes back exactly`() {
        field.appReplace("مبلغ ۱۲٬۵۰۰ ")
        select(7, 11) // «۵۰۰ » cut out of «۱۲٬۵۰۰»
        convert(toLatin)
        assertEquals("مبلغ ۱۲٬500 ", field.value)
        convert(toPersian)
        assertEquals("مبلغ ۱۲٬۵۰۰ ", field.value)
    }

    // ---- R8: written is not re-selected; the bordering characters count ----

    @Test
    fun `R8 an editor that refuses the re-selection - the second tap converts as usual, not as a restore`() {
        field.appReplace("قیمت 12 و ٤۵ ")
        select(0, 12)
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        field.failSelection = true // the text is written, the selection afterwards is refused
        kb.tap(kb.topBar.view, toLatin)
        field.failSelection = false
        assertEquals("قیمت 12 و 45 ", field.value)
        select(0, 12)
        convert(toPersian)
        assertEquals("no restore was armed", "قیمت ۱۲ و ۴۵ ", field.value)
    }

    @Test
    fun `R8 converting 1 2 cut out of a version keeps its dot`() {
        field.appReplace("نسخهٔ 1.2.3 ")
        select(6, 9)
        convert(toPersian)
        assertEquals("نسخهٔ ۱.۲.3 ", field.value)
        assertEquals("۱.۲", Digits.to("1.2", DigitShape.PERSIAN, before = "", after = ".3"))
        assertEquals("۱٫۲", Digits.to("1.2", DigitShape.PERSIAN, before = "x ", after = " y"))
    }

    // ---- D-2: declared kind first, whole-word hints, form-like fields ----

    @Test
    fun `D-2 broad words in a text field's hint do not force latin digits, field names still do`() {
        fun kind(hint: String, type: Int = FieldContext.TYPE_CLASS_TEXT) = FieldContext.of(type, hint = hint).kind
        assertEquals(FieldKind.TEXT, kind("کد معرف"))
        assertEquals(FieldKind.TEXT, kind("Referral code"))
        assertEquals(FieldKind.TEXT, kind("کارت هدیه را بنویس"))
        assertEquals(FieldKind.TEXT, kind("Postcard"))
        assertEquals(FieldKind.TEXT, kind("Telephoned?"))
        assertEquals(FieldKind.ONE_TIME_CODE, kind("کد تأیید"))
        assertEquals(FieldKind.ONE_TIME_CODE, kind("Verification code"))
        assertEquals(FieldKind.CARD, kind("شماره کارت"))
        assertEquals(FieldKind.PHONE, kind("شماره موبایل"))
        assertEquals(FieldKind.PHONE, kind("Phone number"))
        // A field the app declares numeric: the short words are names.
        assertEquals(FieldKind.ONE_TIME_CODE, kind("Code", FieldContext.TYPE_CLASS_NUMBER))
        assertEquals(FieldKind.CARD, kind("کارت", FieldContext.TYPE_CLASS_NUMBER))
    }

    @Test
    fun `D-2 a single-line form field gets latin digits before any letter, a chat keeps persian`() {
        val form = FieldContext.of(FieldContext.TYPE_CLASS_TEXT, imeOptions = 5 /* next */)
        assertEquals(DigitShape.LATIN, form.wantedShape("", null, DigitShape.PERSIAN))
        assertEquals("persian letters before: persian", DigitShape.PERSIAN, form.wantedShape("پلاک ", null, DigitShape.PERSIAN))
        val chat = FieldContext.of(FieldContext.TYPE_CLASS_TEXT or FieldContext.TYPE_TEXT_FLAG_MULTI_LINE, imeOptions = 4 /* send */)
        assertEquals(DigitShape.PERSIAN, chat.wantedShape("", null, DigitShape.PERSIAN))
        val search = FieldContext.of(FieldContext.TYPE_CLASS_TEXT, imeOptions = 3 /* search */)
        assertEquals(DigitShape.PERSIAN, search.wantedShape("", null, DigitShape.PERSIAN))
        val ascii = FieldContext.of(FieldContext.TYPE_CLASS_TEXT, imeOptions = FieldContext.IME_FLAG_FORCE_ASCII)
        assertEquals(DigitShape.LATIN, ascii.wantedShape("سلام ", null, DigitShape.PERSIAN))
    }

    @Test
    fun `D-2 the real number row in a form field shows latin digits and its long press persian`() {
        // The «خودکار» choice of «عدد روی حروف» (ع۶); the default Persian choice is MirzaDigitChoiceTest.
        MirzaLetterDigits.set(kb.service, MirzaLetterDigits.Choice.AUTO)
        kb.open(kb.textField().apply { imeOptions = EditorInfo.IME_ACTION_NEXT })
        assertEquals("1234567890", kb.numberRow())
        kb.open(kb.textField())
        assertEquals("۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
    }

    // ---- D-4: the memory keeps what changed while it was still reading ----

    @Test
    fun `D-4 an app learned before the phone's list was read stays, and a clear before it stays cleared`() {
        val m = MirzaDigitMemory()
        repeat(2) { m.onDigit("app.new", true, true, DigitShape.LATIN) }
        m.load("app.old\tP\napp.new\tP")
        assertEquals(DigitShape.LATIN, m.shapeFor("app.new"))
        assertEquals(DigitShape.PERSIAN, m.shapeFor("app.old"))
        val cleared = MirzaDigitMemory()
        cleared.clear()
        cleared.load("app.old\tP")
        assertNull(cleared.shapeFor("app.old"))
        assertEquals("", cleared.encode())
    }

    @Test
    fun `D-4 a number typed in a row reads the field once, at its first digit`() {
        kb.type("سلام ")
        field.beforeReads.clear()
        kb.type("۱۲۳۴")
        assertEquals("سلام ۱۲۳۴", field.value)
        assertEquals("one read for the run: ${field.beforeReads}", 1, field.beforeReads[2] ?: 0)
        kb.type(" ۵")
        assertEquals("a new number reads again", 2, field.beforeReads[2] ?: 0)
    }

    // ---- D-5: a password field ----

    @Test
    fun `D-5 a password field shows no «میرزا» button and the clipboard page pastes as copied, without shapes`() {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", "6037991123456786"))
        kb.idle()
        kb.open(kb.textField().apply { inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD })
        val names = kb.buttons(kb.topBar.view).map(kb::name)
        assertFalse(names.toString(), tr("هوش مصنوعی میرزا", "Mirza AI") in names)
        assertTrue("the microphone stays: $names", names.any { it == tr("حالت صوتی", "Voice mode") })
        kb.tap(kb.topBar.view, tr("کلیپ‌بورد", "Clipboard"))
        val all = kb.views(kb.service.window.window!!.decorView)
        val page = all.mapNotNull { (it as? android.widget.TextView)?.text?.toString() }
        assertTrue("the page lists the item: $page", page.any { "6037991123456786" in it || "۶۰۳۷۹۹۱۱۲۳۴۵۶۷۸۶" in it })
        assertFalse("no smart-paste shapes: $page", page.any { it == "با فاصله" || it == "بی‌فاصله" })
        // A deliberate tap on the item pastes it as copied.
        var item: android.view.View? = all.first { (it as? android.widget.TextView)?.text?.toString()?.let { t -> "6037991123456786" in t || "۶۰۳۷۹۹۱۱۲۳۴۵۶۷۸۶" in t } == true }
        while (item != null && !item.isClickable) item = item.parent as? android.view.View
        item!!.performClick()
        kb.idle()
        assertEquals("6037991123456786", field.value)
        kb.open(kb.textField())
        val ai = kb.views(kb.topBar.view).first { kb.name(it) == tr("هوش مصنوعی میرزا", "Mirza AI") }
        assertEquals("back in an ordinary field", android.view.View.VISIBLE, ai.visibility)
    }

    // ---- V2 review 2 A: a field that applies edits only when the batch closes (Compose) ----

    @Test
    fun `R2-A in a Compose-like field converting and back gives exactly the original`() {
        field.appReplace("قیمت 12 و ٤۵ تومان ")
        select(0, 14)
        field.deferEdits = true
        convert(toLatin)
        assertEquals("قیمت 12 و 45 تومان ", field.value)
        convert(toPersian)
        assertEquals("the very same text", "قیمت 12 و ٤۵ تومان ", field.value)
    }

    /** Android 13 and older in a Compose-like field: the selection step must land before the commit is sent. */
    @Test
    fun `R2-A without a range replacement a Compose-like field gets exactly the range`() {
        field.appReplace("کد ۴۸۲۹ و ۱۲ ")
        kb.idle()
        field.setSelection(0, 0)
        field.deferEdits = true
        val snap = SelectionSnapshot("۴۸۲۹", 3, 7)
        val read = { field.selection.let { (a, b) -> SelectionSnapshot(field.value.substring(a, b), a, b) } }
        field.setSelection(3, 7)
        val result = MirzaRangeEdit.replace(field, snap, "4829", rangeReplace = false, read = read)
        assertEquals("کد 4829 و ۱۲ ", field.value)
        assertEquals(MirzaRangeEdit.Result.WRITTEN_SELECTED, result)
        assertEquals(0, field.batchDepth)
    }
}
