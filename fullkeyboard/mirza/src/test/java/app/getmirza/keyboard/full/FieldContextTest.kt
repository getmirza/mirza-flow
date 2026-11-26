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

    // V5 review 3, finding 5: the fields whose text must not shape what is sent to a server (voice hints).
    @Test
    fun `password, code, card, IBAN, phone and e-mail fields are sensitive, ordinary fields are not`() {
        val sensitive = listOf(
            FieldContext.of(0x1 or 0x80), // text password
            FieldContext.of(0x2 or 0x10), // number password
            FieldContext.of(0x1, hint = "Verification code"),
            FieldContext.of(0x1, hint = "شماره کارت"),
            FieldContext.of(0x2, hint = "card"),
            FieldContext.of(0x1, hint = "شماره شبا"),
            FieldContext.of(0x1, hint = "شبا"),
            FieldContext.of(0x2, hint = "IBAN"),
            FieldContext.of(0x3), // phone
            FieldContext.of(0x1, hint = "شماره موبایل"),
            FieldContext.of(0x1 or 0x20), // e-mail
            FieldContext.of(0x1 or 0xd0), // web e-mail
        )
        for (field in sensitive) assertTrue("$field", field.sensitive)
        val ordinary = listOf(
            FieldContext.of(0x1),
            FieldContext.of(0x1 or multiLine or capSentences, hint = "پیام"),
            FieldContext.of(0x1, hint = "شبانه"), // a word that only starts like «شبا»
            FieldContext.of(0x1 or 0x10), // URL
            FieldContext.of(0x2, hint = "مبلغ"),
        )
        for (field in ordinary) assertFalse("$field", field.sensitive)
        assertEquals("an IBAN field keeps its kind: digits behave as before", FieldKind.TEXT, FieldContext.of(0x1, hint = "شماره شبا").kind)
    }

    // V5 review 4: more ways an app names an IBAN field.
    @Test
    fun `an IBAN field is known by its Persian forms and by an IR placeholder`() {
        for (hint in listOf("شماره شبای مقصد", "شبا\u200cی مقصد", "شبای", "IR000…", "IR00 0000 0000", "IR", "ir-0000", "IR ۰۰۰۰")) {
            assertTrue(hint, FieldContext.of(0x1, hint = hint).sensitive)
        }
        for (hint in listOf("شبانه", "ایران", "iran", "irregular", "IR code of the product")) {
            assertFalse(hint, FieldContext.of(0x1, hint = hint).sensitive)
        }
    }
    // ---- C2 review 2, finding 3: a plain text field is known by its label ----

    private fun text(hint: String) = FieldContext.of(0x1, hint = hint)

    @Test
    fun `a plain text field labelled as a password is a password field`() {
        for (hint in listOf("Password", "password", "Enter your password", "New password", "Confirm password", "Password (min 8 characters)",
            "رمز عبور", "رمز عبور خود را وارد کنید", "گذرواژه", "کلمه عبور", "کلمهٔ عبور", "تکرار رمز عبور", "رمز ورود", "Passphrase", "پسورد", "رمزعبور", "کلمه‌ی عبور", "کلمهٔ عبور", "پسورد خود را وارد کنید")) {
            assertEquals(hint, FieldKind.PASSWORD, text(hint).kind)
        }
    }

    @Test
    fun `a plain text field labelled as an e-mail address is an e-mail field`() {
        for (hint in listOf("Email address", "Email", "E-mail", "Your email", "Enter your email address", "ایمیل", "ايميل", "نشانی ایمیل", "ایمیل خود را وارد کنید", "پست الکترونیک", "رایانامه")) {
            assertEquals(hint, FieldKind.EMAIL, text(hint).kind)
        }
    }

    @Test
    fun `a plain text field labelled as a code or a PIN is a one-time-code field`() {
        for (hint in listOf("Verification PIN", "Verification code", "Enter verification code", "6-digit verification code", "PIN code", "Security code",
            "Confirmation code", "One-time password", "one time code", "رمز", "کد تأیید", "کد تایید", "کد تائید", "كد تأييد", "کد تأیید را وارد کنید",
            "لطفاً کد تأیید را وارد کنید", "کد یک‌بار مصرف", "کد یکبار مصرف", "رمز یک بار مصرف", "کد فعال‌سازی", "کد ورود", "کدتایید", "کدتأیید")) {
            assertEquals(hint, FieldKind.ONE_TIME_CODE, text(hint).kind)
        }
    }

    @Test
    fun `every such field is sensitive`() {
        for (hint in listOf("Email address", "Password", "Verification PIN", "رمز", "ایمیل", "کد تأیید")) assertTrue(hint, text(hint).sensitive)
    }

    @Test
    fun `ordinary text fields whose label only mentions such a word stay ordinary`() {
        for (hint in listOf("Discuss verification code", "Discuss password policy", "Compose email", "Email subject", "Email body", "Write an email to the team",
            "کد تخفیف", "Promo code", "Postal code", "کد پستی", "پیام", "Message", "Search", "جستجو", "موضوع ایمیل", "متن ایمیل", "Forgot password? Tell us more",
            "Reply about the security code", "دربارهٔ رمز عبور بنویسید", "Pin this note", "Spin code", "emailer", "passwords list")) {
            assertEquals(hint, FieldKind.TEXT, text(hint).kind)
        }
    }

    @Test
    fun `a numeric field named as a discount or postal code is a number field, a code field stays a code field`() {
        for (hint in listOf("کد تخفیف", "کد پستی", "Promo code", "Discount code", "ZIP code", "Postal code", "Coupon code", "کد معرف")) {
            assertEquals(hint, FieldKind.NUMBER, FieldContext.of(0x2, hint = hint).kind)
        }
        for (hint in listOf("کد", "کد تأیید", "Code", "PIN", "کد ۵ رقمی", "رمز")) {
            assertEquals(hint, FieldKind.ONE_TIME_CODE, FieldContext.of(0x2, hint = hint).kind)
        }
        assertEquals(FieldKind.ONE_TIME_CODE, FieldContext.of(0x3, hint = "Code").kind)
        assertEquals(FieldKind.PHONE, FieldContext.of(0x3, hint = "Country code").kind)
    }
}
