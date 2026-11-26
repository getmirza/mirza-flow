package app.getmirza.keyboard.full

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Spec پ۹, ع۱, ع۲ (B1): what a field is for and which digits it wants, from what real apps declare. The input types
 * are the values those apps send (read with `adb shell dumpsys input_method` on a phone; Android's documented
 * constants for the rest).
 */
class FieldContextTest {
    private data class Row(
        val what: String,
        val inputType: Int,
        val kind: FieldKind,
        val shape: DigitShape,
        val hint: String? = null,
        val imeOptions: Int = 0,
        val locales: List<String> = emptyList(),
        val pkg: String = "com.example",
    )

    // InputType flags used by the apps below.
    private val capSentences = 0x4000
    private val autoCorrect = 0x8000
    private val multiLine = 0x20000
    private val noSuggestions = 0x80000
    private val decimal = 0x2000

    private val table = listOf(
        Row("Telegram chat", 0x1 or capSentences or autoCorrect or multiLine, FieldKind.TEXT, DigitShape.PERSIAN, hint = "پیام", pkg = "org.telegram.messenger"),
        Row("Telegram phone login", 0x3, FieldKind.PHONE, DigitShape.LATIN, pkg = "org.telegram.messenger"),
        Row("Telegram login code", 0x3, FieldKind.ONE_TIME_CODE, DigitShape.LATIN, hint = "Code", pkg = "org.telegram.messenger"),
        Row("WhatsApp chat", 0x1 or 0x40 or capSentences or autoCorrect or multiLine, FieldKind.TEXT, DigitShape.PERSIAN, hint = "Message", pkg = "com.whatsapp"),
        Row("WhatsApp phone", 0x3, FieldKind.PHONE, DigitShape.LATIN, pkg = "com.whatsapp"),
        Row("Chrome address bar", 0x1 or 0x10 or noSuggestions, FieldKind.URL, DigitShape.LATIN, pkg = "com.android.chrome"),
        Row("web e-mail field", 0x1 or 0xd0, FieldKind.EMAIL, DigitShape.LATIN, pkg = "com.android.chrome"),
        Row("e-mail address", 0x1 or 0x20, FieldKind.EMAIL, DigitShape.LATIN),
        Row("web password", 0x1 or 0xe0, FieldKind.PASSWORD, DigitShape.PERSIAN, pkg = "com.android.chrome"),
        Row("app password", 0x1 or 0x80, FieldKind.PASSWORD, DigitShape.PERSIAN),
        Row("visible password", 0x1 or 0x90, FieldKind.PASSWORD, DigitShape.PERSIAN),
        Row("bank card PIN", 0x2 or 0x10, FieldKind.PASSWORD, DigitShape.PERSIAN, pkg = "ir.bank.mobile"),
        Row("bank amount", 0x2 or decimal, FieldKind.NUMBER, DigitShape.LATIN, hint = "مبلغ (ریال)", pkg = "ir.bank.mobile"),
        Row("bank number field", 0x2, FieldKind.NUMBER, DigitShape.LATIN, pkg = "ir.bank.mobile"),
        Row("bank card number as text", 0x1, FieldKind.CARD, DigitShape.LATIN, hint = "شماره کارت مقصد", pkg = "ir.bank.mobile"),
        Row("bank card number as number", 0x2, FieldKind.CARD, DigitShape.LATIN, hint = "شماره کارت", pkg = "ir.bank.mobile"),
        Row("bank one-time password as text", 0x1, FieldKind.ONE_TIME_CODE, DigitShape.LATIN, hint = "رمز پویا", pkg = "ir.bank.mobile"),
        Row("SMS code as number", 0x2, FieldKind.ONE_TIME_CODE, DigitShape.LATIN, hint = "کد تأیید ۵ رقمی"),
        Row("mobile number as text", 0x1, FieldKind.PHONE, DigitShape.LATIN, hint = "شماره موبایل"),
        Row("amount as text", 0x1, FieldKind.NUMBER, DigitShape.LATIN, hint = "مبلغ به تومان"),
        Row("date picker", 0x4, FieldKind.NUMBER, DigitShape.LATIN),
        Row("ASCII-only text", 0x1, FieldKind.TEXT, DigitShape.LATIN, imeOptions = FieldContext.IME_FLAG_FORCE_ASCII),
        Row("English hint locale", 0x1, FieldKind.TEXT, DigitShape.LATIN, locales = listOf("en-US")),
        Row("Persian hint locale", 0x1, FieldKind.TEXT, DigitShape.PERSIAN, locales = listOf("fa-IR")),
        Row("no input class (a terminal)", 0x0, FieldKind.TEXT, DigitShape.PERSIAN),
        // C2 review 1, finding 2: a plain text field labelled only as a code is a code field; a discount code is not (D-2).
        Row("plain text labelled Code", 0x1, FieldKind.ONE_TIME_CODE, DigitShape.LATIN, hint = "Code"),
        Row("plain text labelled کد", 0x1, FieldKind.ONE_TIME_CODE, DigitShape.LATIN, hint = "کد"),
        Row("plain text labelled PIN:", 0x1, FieldKind.ONE_TIME_CODE, DigitShape.LATIN, hint = "PIN:"),
        Row("discount code stays text", 0x1, FieldKind.TEXT, DigitShape.PERSIAN, hint = "کد تخفیف"),
        Row("promo code stays text", 0x1, FieldKind.TEXT, DigitShape.PERSIAN, hint = "Promo code"),
        Row("a long hint is a sentence, not a field name", 0x1, FieldKind.TEXT, DigitShape.PERSIAN, hint = "این‌جا بنویسید؛ مثلاً شماره کارت یا هر چیز دیگری که لازم است"),
    )

    @Test
    fun `real apps' fields get their kind and digit shape on the persian keys`() {
        for (r in table) {
            val field = FieldContext.of(r.inputType, r.imeOptions, r.locales, r.pkg, r.hint)
            assertEquals("${r.what}: kind", r.kind, field.kind)
            assertEquals("${r.what}: digits in an empty field", r.shape, field.wantedShape("", null, DigitShape.PERSIAN))
            assertEquals("${r.what}: package", r.pkg, field.packageName)
        }
    }

    @Test
    fun `in ordinary text the digits follow the number, the person's app choice, then the script before the cursor`() {
        val chat = FieldContext.of(0x1, packageName = "org.telegram.messenger")
        fun wanted(before: String, remembered: DigitShape? = null, layout: DigitShape? = DigitShape.PERSIAN) = chat.wantedShape(before, remembered, layout)
        assertEquals(DigitShape.PERSIAN, wanted("سلام، ساعت "))
        assertEquals("inside English text", DigitShape.LATIN, wanted("see you at "))
        assertEquals("English word then Persian", DigitShape.PERSIAN, wanted("ok پس "))
        // A number goes on in its shape: a Latin number started with a long press continues Latin in Persian text.
        assertEquals(DigitShape.LATIN, wanted("شماره 09"))
        assertEquals(DigitShape.PERSIAN, wanted("call ۰۹"))
        assertEquals("a digit and one mark", DigitShape.PERSIAN, wanted("hello ۱۲:"))
        assertEquals(DigitShape.LATIN, wanted("قیمت 12,"))
        // The app's remembered choice wins over the script, not over a number being written.
        assertEquals(DigitShape.LATIN, wanted("سلام ", remembered = DigitShape.LATIN))
        assertEquals(DigitShape.PERSIAN, wanted("سلام ۱", remembered = DigitShape.LATIN))
        // No letter and no number: the layout's own digits; on a layout without its own choice, none.
        assertEquals(DigitShape.PERSIAN, wanted("  "))
        assertEquals(null, wanted("", layout = null))
        // Arabic letters count as Persian script.
        assertEquals(DigitShape.PERSIAN, wanted("مرحبا "))
    }

    @Test
    fun `fields that require latin digits ignore the text and the app's choice, a password field keeps the layout's`() {
        for (type in listOf(0x3, 0x2, 0x1 or 0x10, 0x1 or 0x20)) {
            val field = FieldContext.of(type, packageName = "org.telegram.messenger")
            assertEquals(DigitShape.LATIN, field.requiredShape)
            assertEquals(DigitShape.LATIN, field.wantedShape("سلام ۱", DigitShape.PERSIAN, DigitShape.PERSIAN))
            assertFalse("no per-app learning in a ${field.kind} field", field.learnsDigitShape)
            assertTrue(field.allowsConversion)
        }
        val password = FieldContext.of(0x1 or 0x80)
        assertEquals(DigitShape.PERSIAN, password.wantedShape("abc 12", DigitShape.LATIN, DigitShape.PERSIAN))
        assertEquals(DigitShape.LATIN, password.wantedShape("", null, DigitShape.LATIN))
        assertFalse("no conversion in a password field", password.allowsConversion)
        assertFalse("a password field learns nothing", password.learnsDigitShape)
        assertTrue(FieldContext.of(0x1).learnsDigitShape)
    }

    /** C2 review 1, findings 1, 2, 7: one sensitive-field rule for every sink. */
    @Test
    fun `C2r1 sensitive fields are passwords, codes, cards and IBANs, phones and e-mails`() {
        val sensitive = FieldKind.values().filter { it.sensitive }.toSet()
        assertEquals(setOf(FieldKind.PASSWORD, FieldKind.ONE_TIME_CODE, FieldKind.CARD, FieldKind.PHONE, FieldKind.EMAIL), sensitive)
    }
}
