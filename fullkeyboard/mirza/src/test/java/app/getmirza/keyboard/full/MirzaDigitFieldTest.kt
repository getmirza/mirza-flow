package app.getmirza.keyboard.full

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.TextView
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
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

/**
 * Spec پ۹, ع۱–ع۵ (work packages B1, B2) on the real keyboard: the real service on a fake field, its number row pressed
 * and long-pressed, the real clipboard chip and page tapped, the real «بیشتر» row, the real settings page and the
 * real store on disk. The field's text is checked after each step.
 */
@RunWith(AnySoftKeyboardRobolectricTestRunner::class)
@Config(
    sdk = [36],
    application = MirzaBackspaceTest.TestApp::class,
    qualifiers = "w411dp-h891dp-mdpi",
    shadows = [ShadowTestWordList::class],
)
class MirzaDigitFieldTest {
    private val kb = KeyboardHarness()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val telegram = "org.telegram.messenger"

    private fun field(type: Int, pkg: String = telegram, hint: String? = null) = EditorInfo().apply {
        packageName = pkg
        inputType = type
        hintText = hint
    }
    private val chat get() = field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_FLAG_CAP_SENTENCES or EditorInfo.TYPE_TEXT_FLAG_MULTI_LINE, hint = "پیام")
    private val phone get() = field(EditorInfo.TYPE_CLASS_PHONE)
    private val url get() = field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_URI, pkg = "com.android.chrome")
    private val password get() = field(EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_PASSWORD)

    private fun locale() = kb.service.keys().defaultDictionaryLocale.orEmpty()
    private fun persianKeys() {
        repeat(3) { if (!locale().startsWith("fa")) kb.press(com.anysoftkeyboard.api.KeyCodes.MODE_ALPHABET) }
        assertTrue("Persian keys: ${locale()}", locale().startsWith("fa"))
    }
    private fun copy(text: String) {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("", text))
        kb.idle()
    }
    private fun clear() = text("")
    /** The app puts [t] in the field, the cursor at its end (words the test word list does not know are not typed). */
    private fun text(t: String) { kb.field.appReplace(t); kb.idle() }

    /** The chip's paste choices, right to left as a Persian reader reads them (the bar laid out on a 411 dp screen). */
    private fun chipChoices(): List<View> {
        val bar = kb.topBar.view
        bar.measure(View.MeasureSpec.makeMeasureSpec(411, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(46, View.MeasureSpec.EXACTLY))
        bar.layout(0, 0, 411, 46)
        return kb.views(bar).filter { it.isClickable && kb.name(it).startsWith(tr("چسباندن", "Paste")) && kb.shown(it, bar) }.sortedByDescending { it.left }
    }

    @Before
    fun setUp() {
        Keyboard.sMirzaNumberRowShown = true
        kb.start()
        kb.tap(kb.voiceView, tr("صفحه‌کلید", "Keyboard")) // the first open is voice
        kb.open(chat)
    }

    @After
    fun tearDown() {
        MirzaLetterDigits.set(kb.service, MirzaLetterDigits.Choice.PERSIAN)
        kb.stop()
    }

    /** ع۱, ع۲ are the «خودکار» choice of «عدد روی حروف» since 29 Nov (ع۶); the default is Persian. */
    private fun automatic() = MirzaLetterDigits.set(kb.service, MirzaLetterDigits.Choice.AUTO)

    /** ع۱ (owner, 3 Azar): Persian text gets Persian digits; the long press gives the Latin one; a number goes on in its shape. */
    @Test
    fun `in a persian chat the number row types persian digits and its long press latin ones`() {
        assertEquals("۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        text("ساعت ")
        kb.press('۵'.code)
        assertEquals("ساعت ۵", kb.field.value)
        kb.space()
        kb.longPress('۰'.code, '0')
        assertEquals("ساعت ۵ 0", kb.field.value)
        assertEquals("the number goes on in Latin", "1234567890", kb.numberRow())
        kb.press('۹'.code)
        kb.press('۱'.code)
        assertEquals("ساعت ۵ 091", kb.field.value)
        kb.space()
        kb.type("من")
        kb.idle()
        assertEquals("Persian again after a Persian letter", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
    }

    /** ع۱: Latin text before the cursor gets Latin digits on the Persian keys too. */
    @Test
    fun `after english text the persian number row types latin digits`() {
        automatic()
        kb.field.appReplace("see you at ")
        kb.idle()
        assertEquals("1234567890", kb.numberRow())
        kb.press('۸'.code)
        assertEquals("see you at 8", kb.field.value)
        kb.longPress('۹'.code, '۹')
        assertEquals("see you at 8۹", kb.field.value)
    }

    /** ع۱, پ۹: URL, card and one-time-code fields get Latin digits even on the Persian keys; the long press gives Persian. */
    @Test
    fun `url, card and code fields get latin digits on the persian keys and the long press gives persian`() {
        for (info in listOf(url, field(EditorInfo.TYPE_CLASS_TEXT, pkg = "ir.bank.mobile", hint = "شماره کارت مقصد"), field(EditorInfo.TYPE_CLASS_TEXT, pkg = "ir.bank.mobile", hint = "رمز پویا"))) {
            kb.open(info)
            persianKeys()
            text("ب")
            assertEquals("${info.hintText ?: "url"}: labels", "1234567890", kb.numberRow())
            kb.press('۱'.code)
            kb.longPress('۲'.code, '۲')
            kb.press('۳'.code)
            assertEquals("${info.hintText ?: "url"}: typed", "ب1۲3", kb.field.value)
        }
    }

    /** پ۹, ع۱: phone and number fields open the Latin number pad; the next ordinary field has the Persian letters again. */
    @Test
    fun `phone and number fields open the latin number pad and the next text field has persian letters again`() {
        for (info in listOf(phone, field(EditorInfo.TYPE_CLASS_NUMBER, pkg = "ir.bank.mobile", hint = "مبلغ"))) {
            kb.open(info)
            // Mirza's top bar stays (the engine hides its strip where it predicts nothing): clipboard and microphone.
            assertTrue("top bar shown", kb.shown(kb.topBar.view, kb.keysView))
            assertTrue(kb.buttons(kb.topBar.view).map(kb::name).containsAll(listOf(tr("کلیپ‌بورد", "Clipboard"), tr("حالت صوتی", "Voice mode"))))
            val codes = kb.service.keys().keys.map { it.primaryCode }.toSet()
            assertTrue("Latin digits: $codes", ('0'..'9').all { it.code in codes })
            assertTrue("no Persian digits", ('۰'..'۹').none { it.code in codes })
            clear()
            kb.press('5'.code)
            kb.press('0'.code)
            assertEquals("50", kb.field.value)
            kb.open(chat)
            assertTrue("letters again: ${locale()}", locale().startsWith("fa"))
            text("سلام ") // the fake field keeps its text: a new chat starts empty
            assertEquals("۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        }
    }

    /** ع۲: two numbers started with the long press in one app teach it; other apps keep theirs; the setting forgets. */
    @Test
    fun `two numbers started with the long press teach the app its digits, kept on the phone, and the setting forgets them`() {
        automatic()
        text("کد ")
        kb.longPress('۱'.code, '1')
        kb.press('۲'.code)
        text("کد 12 و ")
        assertEquals("once is not enough", "۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        kb.longPress('۳'.code, '3')
        assertEquals("کد 12 و 3", kb.field.value)
        // The same app's next field: Latin digits in Persian text.
        kb.open(chat)
        text("سلام ")
        assertEquals("1234567890", kb.numberRow())
        kb.press('۷'.code)
        assertEquals("سلام 7", kb.field.value)
        // Another app: Persian as before.
        kb.open(field(EditorInfo.TYPE_CLASS_TEXT, pkg = "com.whatsapp"))
        text("سلام ")
        assertEquals("۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        // Kept on the phone: a new keyboard process reads it.
        MirzaDigitMemoryStore.awaitIdle()
        val file = java.io.File(context.noBackupFilesDir, "mirza_digit_shapes.txt")
        assertEquals("$telegram\tL", file.readText())
        MirzaDigitMemoryStore.resetForTests()
        assertNull(MirzaDigitMemoryStore.peek())
        MirzaDigitMemoryStore.get(context)
        MirzaDigitMemoryStore.awaitIdle()
        assertEquals(DigitShape.LATIN, MirzaDigitMemoryStore.peek()?.shapeFor(telegram))
        // The settings entry forgets it.
        val page = MirzaKeysSettings.sections(Robolectric.buildActivity(Activity::class.java).setup().get())[2].view!!
        kb.views(page).first { it.contentDescription == tr("فراموش کردن عدد برنامه‌ها", "Forget digits per app") }.performClick()
        MirzaDigitMemoryStore.awaitIdle()
        assertEquals("", file.readText())
        kb.open(chat)
        text("سلام ")
        assertEquals("۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
    }

    /** ع۲, ا۱: nothing is learned in private mode or outside ordinary text fields. */
    @Test
    fun `private mode and a url field teach no digit shape`() {
        kb.service.privateMode(true)
        repeat(2) { text("و "); kb.longPress('۱'.code, '1') }
        kb.service.privateMode(false)
        kb.open(url)
        persianKeys()
        repeat(2) { text("a "); kb.longPress('۱'.code, '۱') }
        assertNull(MirzaDigitMemoryStore.peek()?.shapeFor(telegram))
        assertNull(MirzaDigitMemoryStore.peek()?.shapeFor("com.android.chrome"))
    }

    /** پ۹: a password field opens with the keys (not voice), learns nothing, and its digits are the layout's own. */
    @Test
    fun `a password field opens with the keys, learns nothing and keeps the layout's digits`() {
        kb.tap(kb.topBar.view, tr("حالت صوتی", "Voice mode"))
        assertEquals("voice was the last mode", View.VISIBLE, kb.voiceView.visibility)
        kb.open(password)
        assertEquals("keys in a password field", View.VISIBLE, kb.keysView.visibility)
        assertEquals(View.GONE, kb.voiceView.visibility)
        assertTrue("private in a password field", kb.service.isPrivateNow())
        persianKeys()
        assertEquals("۱۲۳۴۵۶۷۸۹۰", kb.numberRow())
        clear()
        repeat(2) { kb.longPress('۴'.code, '4'); kb.press('۵'.code) }
        assertEquals("long press gives Latin, the key its own Persian", "4۵4۵", kb.field.value)
        assertNull("nothing learned", MirzaDigitMemoryStore.peek()?.shapeFor(telegram))
        // The next ordinary field opens in the mode the person left: voice.
        kb.open(chat)
        assertEquals(View.VISIBLE, kb.voiceView.visibility)
    }

    /** Owner, 23 Dec 2026: a phone or e-mail field opens with the keys too; the saved mode stays. */
    @Test
    fun `a phone and an e-mail field open with the keys, and the next field is in voice again`() {
        kb.tap(kb.topBar.view, tr("حالت صوتی", "Voice mode"))
        val email = EditorInfo().apply { packageName = "com.example.mail"; inputType = EditorInfo.TYPE_CLASS_TEXT or EditorInfo.TYPE_TEXT_VARIATION_EMAIL_ADDRESS }
        for (field in listOf(phone, email)) {
            kb.open(field)
            assertEquals("keys", View.VISIBLE, kb.keysView.visibility)
            assertEquals(View.GONE, kb.voiceView.visibility)
            kb.open(chat)
            assertEquals("voice again", View.VISIBLE, kb.voiceView.visibility)
        }
    }

    /** ع۳, ک۴ (owner, 3 Azar): a Persian number pasted into a phone field: Latin first, the original beside it. */
    @Test
    fun `a persian number pasted into a phone field offers latin first and the original too, on the chip and the page`() {
        copy("۰۹۱۲۳۴۵۶۷۸۹")
        kb.open(phone)
        val chip = chipChoices()
        assertEquals("both shapes, the field's first", listOf("چسباندن 0912…", "چسباندن ۰۹۱۲…"), chip.map(kb::name))
        chip.first { kb.name(it) == "چسباندن 0912…" }.performClick()
        kb.idle()
        assertEquals("09123456789", kb.field.value)
        // The page: the same two shapes first, then the phone's other shapes.
        clear()
        kb.tap(kb.topBar.view, tr("کلیپ‌بورد", "Clipboard"))
        val page = (MirzaFullKeyboardService::class.java.getDeclaredField("clipPanel").apply { isAccessible = true }.get(kb.service) as MirzaClipboardPanel).view
        // Owner, 27 Nov («مقایسه کنید», beside Samsung's page): the shapes show for the one selected tile (a long press).
        kb.views(page).first { it.tag is Long }.performLongClick()
        kb.idle()
        val variants = kb.views(page).filter { it.tag == "variant" }.map { (it as TextView).text.toString() }
        assertEquals(listOf("0912…", "۰۹۱۲…"), variants.take(2))
        kb.views(page).first { it.tag == "variant" && (it as TextView).text == "۰۹۱۲…" }.performClick()
        kb.idle()
        assertEquals("the original as copied", "۰۹۱۲۳۴۵۶۷۸۹", kb.field.value)
    }

    /** ع۳: the reverse: a Latin number pasted into Persian text offers Persian first. */
    @Test
    fun `a latin number pasted into persian text offers persian first`() {
        text("شماره ")
        copy("09123456789")
        val chip = chipChoices()
        assertEquals(listOf("چسباندن ۰۹۱۲…", "چسباندن 0912…"), chip.map(kb::name))
        chip.first { kb.name(it) == "چسباندن ۰۹۱۲…" }.performClick()
        kb.idle()
        assertEquals("شماره ۰۹۱۲۳۴۵۶۷۸۹", kb.field.value)
    }

    /** ع۵: Arabic digits pasted into Persian text are offered as Persian; nothing is converted unless chosen. */
    @Test
    fun `arabic digits pasted into persian text are offered as persian, and the original pastes unchanged`() {
        text("کد ")
        copy("٤٥٦")
        val chip = chipChoices()
        assertEquals(listOf("چسباندن ۴۵۶", "چسباندن ٤٥٦"), chip.map(kb::name))
        chip.first { kb.name(it) == "چسباندن ٤٥٦" }.performClick()
        kb.idle()
        assertEquals("never silent: the original as copied", "کد ٤٥٦", kb.field.value)
    }

    /** ع۵: in a password field no digit shapes are offered and nothing is converted (and, as before, no chip: ک۸). */
    @Test
    fun `in a password field paste offers no digit shapes`() {
        copy("۰۹۱۲۳۴۵۶۷۸۹")
        kb.open(password)
        assertTrue("no chip in a password field (private)", chipChoices().isEmpty())
        kb.tap(kb.topBar.view, tr("کلیپ‌بورد", "Clipboard"))
        val page = (MirzaFullKeyboardService::class.java.getDeclaredField("clipPanel").apply { isAccessible = true }.get(kb.service) as MirzaClipboardPanel).view
        // Owner, 27 Nov («مقایسه کنید»): the shapes would show for the selected tile; in a password field none do.
        kb.views(page).first { it.tag is Long }.performLongClick()
        kb.idle()
        val variants = kb.views(page).filter { it.tag == "variant" }.map { (it as TextView).text.toString() }
        assertFalse("no digit shapes: $variants", variants.any { it == "0912…" || it == "۰۹۱۲…" })
        kb.views(page).first { it.tag == "select-close" }.performClick()
        kb.tap(page, tr("صفحه‌کلید", "Keyboard"))
        kb.field.appReplace("۱۲۳۴")
        kb.field.setSelection(0, 4)
        kb.idle()
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        assertFalse("no conversion in «بیشتر»", kb.buttons(kb.topBar.view).any { kb.name(it) == tr("عدد لاتین", "Latin digits") })
    }

    /** ع۴: one tap in «بیشتر» converts the digits of the selected text, only them, and a second tap brings them back. */
    @Test
    fun `the «بیشتر» row converts the digits of the selected text and back`() {
        kb.field.appReplace("قیمت ۱۲٬۵۰۰ تومان و ۳ عدد ")
        kb.idle()
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        assertFalse("no selection, no conversion", kb.buttons(kb.topBar.view).any { kb.name(it) == tr("عدد لاتین", "Latin digits") })
        kb.tap(kb.topBar.view, tr("بستن", "Close"))
        kb.field.setSelection(0, 17)
        kb.idle()
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        kb.tap(kb.topBar.view, tr("عدد لاتین", "Latin digits"))
        assertEquals("قیمت 12,500 تومان و ۳ عدد ", kb.field.value)
        assertEquals("still selected", "قیمت 12,500 تومان", kb.field.getSelectedText(0).toString())
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        kb.tap(kb.topBar.view, tr("عدد فارسی", "Persian digits"))
        assertEquals("قیمت ۱۲٬۵۰۰ تومان و ۳ عدد ", kb.field.value)
        // A selection without digits: no conversion offered.
        kb.field.setSelection(0, 4)
        kb.idle()
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        assertFalse(kb.buttons(kb.topBar.view).any { kb.name(it).startsWith("عدد") })
    }

    /** ع۴, safety as in the backspace work: when the selection changed after «بیشتر» opened, the tap does nothing. */
    @Test
    fun `the conversion does nothing when the selection changed after the row opened`() {
        kb.field.appReplace("کد ۴۸۲۹ و ۱۲ ")
        kb.field.setSelection(3, 7)
        kb.idle()
        kb.tap(kb.topBar.view, tr("بیشتر", "More"))
        val convert = kb.buttons(kb.topBar.view).first { kb.name(it) == tr("عدد لاتین", "Latin digits") }
        kb.field.setSelection(10, 12)
        kb.idle()
        convert.performClick()
        kb.idle()
        assertEquals("کد ۴۸۲۹ و ۱۲ ", kb.field.value)
    }
}
