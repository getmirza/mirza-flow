package app.getmirza.keyboard.full

/** What a text field is for (spec پ۹, ع۱, ع۲), as far as the app tells the keyboard. */
enum class FieldKind { PASSWORD, PHONE, NUMBER, ONE_TIME_CODE, CARD, URL, EMAIL, TEXT }

/**
 * The field the keyboard writes into, read from what the app declares (Android's EditorInfo: input type class and
 * variation, IME options, hint locales, hint text, package name). Plain Kotlin with the framework's numbers copied
 * here, so JVM tests cover it (FieldContextTest); `MirzaFieldDigits.contextOf` reads a real EditorInfo.
 *
 * [localeShape] is the digit shape of the field's first hint locale, when the app gives one.
 */
data class FieldContext(
    val kind: FieldKind,
    val packageName: String = "",
    val forceAscii: Boolean = false,
    val localeShape: DigitShape? = null,
    /**
     * A single-line plain text field that moves on to a next field or ends a form (IME action next, done, go or
     * previous): before any letter is typed it gets Latin digits, which a form accepts (wave 2b review D-2).
     */
    val formLike: Boolean = false,
    /** The field is named as an IBAN («شماره شبا») field; its [kind] and digits stay as they are. */
    val iban: Boolean = false,
) {
    /**
     * A field whose text must not shape what is sent to a server (V5 review 3: no voice hints there): a password, a
     * one-time code, a card, an IBAN, a phone or an e-mail field.
     */
    val sensitive: Boolean
        get() = iban || kind == FieldKind.PASSWORD || kind == FieldKind.ONE_TIME_CODE || kind == FieldKind.CARD ||
            kind == FieldKind.PHONE || kind == FieldKind.EMAIL

    /** The shape the field itself requires whatever the text says (ع۱); null: the text and the person decide. */
    val requiredShape: DigitShape?
        get() = when (kind) {
            FieldKind.PHONE, FieldKind.NUMBER, FieldKind.ONE_TIME_CODE, FieldKind.CARD, FieldKind.URL, FieldKind.EMAIL -> DigitShape.LATIN
            FieldKind.TEXT -> if (forceAscii) DigitShape.LATIN else null
            FieldKind.PASSWORD -> null
        }

    /** No digit conversion and no paste choices in a password field (ع۵). */
    val allowsConversion: Boolean get() = kind != FieldKind.PASSWORD

    /** Only ordinary text fields teach the per-app digit choice (ع۲); a password field learns nothing (پ۹). */
    val learnsDigitShape: Boolean get() = kind == FieldKind.TEXT && !forceAscii

    /**
     * The digit shape the number row types now (ع۱, ع۲), in this order:
     * 1. a password field keeps the layout's own digits (no conversion of any kind);
     * 2. the field's required shape (phone, number, code, card, URL, email, ASCII-only);
     * 3. a number being written goes on in its shape (the digit just before the cursor, or a digit and one mark);
     * 4. the person's choice in this app ([remembered]);
     * 5. the script of the last letter before the cursor: Latin letters → Latin digits, Persian or Arabic → Persian;
     * 6. the field's hint locale;
     * 7. a form-like field ([formLike]): Latin;
     * 8. the layout's own digits ([layoutShape]; null on a layout without its own choice).
     */
    fun wantedShape(before: CharSequence, remembered: DigitShape?, layoutShape: DigitShape?, chosen: DigitShape? = null): DigitShape? {
        if (kind == FieldKind.PASSWORD) return layoutShape
        requiredShape?.let { return it }
        numberRunShape(before)?.let { return it }
        // «عدد روی حروف» (spec ع۶): the person's choice for the Persian keys, unless it is «خودکار» (null).
        if (chosen != null && layoutShape == DigitShape.PERSIAN) return chosen
        if (learnsDigitShape) remembered?.let { return it }
        return letterScript(before) ?: localeShape ?: (if (formLike && layoutShape != null) DigitShape.LATIN else layoutShape)
    }

    companion object {
        // android.text.InputType and android.view.inputmethod.EditorInfo values (stable framework constants).
        const val TYPE_MASK_CLASS = 0x0000000f
        const val TYPE_MASK_VARIATION = 0x00000ff0
        const val TYPE_CLASS_TEXT = 1
        const val TYPE_CLASS_NUMBER = 2
        const val TYPE_CLASS_PHONE = 3
        const val TYPE_CLASS_DATETIME = 4
        const val TYPE_TEXT_VARIATION_URI = 0x10
        const val TYPE_TEXT_VARIATION_EMAIL_ADDRESS = 0x20
        const val TYPE_TEXT_VARIATION_PASSWORD = 0x80
        const val TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x90
        const val TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS = 0xd0
        const val TYPE_TEXT_VARIATION_WEB_PASSWORD = 0xe0
        const val TYPE_NUMBER_VARIATION_PASSWORD = 0x10
        const val IME_FLAG_FORCE_ASCII = 0x80000000.toInt()
        const val TYPE_TEXT_FLAG_MULTI_LINE = 0x20000
        const val TYPE_TEXT_FLAG_IME_MULTI_LINE = 0x40000
        const val IME_MASK_ACTION = 0xff
        private val formActions = setOf(2 /* go */, 5 /* next */, 6 /* done */, 7 /* previous */)

        /** Hints longer than this are sentences, not a field's name. */
        private const val MAX_HINT = 40

        /** A whole word or phrase of [words] (Persian or English): no letter joined on either side (D-2). */
        private fun words(vararg words: String) = Regex("(?<![\\p{L}\\p{Mn}\u200c])(?:" + words.joinToString("|") + ")(?![\\p{L}\\p{Mn}\u200c])")

        // Numeric fields: names of a one-time code. Plain text fields: only names of a card, phone or amount field
        // (D-2: no bare «code», «card»); a code, a password and an e-mail are known by the whole label ([names]).
        private val codeHint = words("کد تایید", "کد تأیید", "کد یکبار", "کد یک‌بار", "کد پیامکی", "کد پیامک", "رمز یکبار", "رمز یک‌بار", "رمز پویا", "رمز دوم",
            "otp", "verification code", "one[- ]time (?:code|password|pin)", "sms code", "login code")
        // IBAN («شبا») fields are card fields: Latin digits, and no word ever leaves them (spec ا۶, C2b).
        private val cardHint = words("شماره کارت", "card number")
        private val phoneHint = words("شماره موبایل", "شماره تلفن", "شماره همراه", "شماره تماس", "تلفن همراه", "موبایل", "تلفن", "phone", "phone number", "mobile", "mobile number")
        private val amountHint = words("مبلغ", "amount")
        // «شبا», «شبای مقصد», «شبا‌ی»; or only a placeholder of the number itself: "IR000…", "IR00 0000 0000".
        private val ibanHint = words("شبا(?:\u200c?ی)?", "iban", "sheba")
        private val ibanPlaceholder = Regex("^ir[\\d\\s.…_x*-]*$")
        // A field the app declares numeric: the short words are names too.
        private val codeWord = words("کد", "رمز", "code", "pin", "otp")
        // A plain text field whose whole label is a code's name («Code», «کد», «PIN»): a code field (C2 review 1,
        // finding 2). Only the whole label: «کد تخفیف» or "promo code" stay text (D-2).
        private val bareCodeLabel = Regex("(?:کد|رمز|code|pin|otp|passcode)")
        private val cardWord = words("کارت", "card")
        // A numeric field with «کد» in its name that is no secret: a discount, a postal or a country code (C2 review 2).
        private val notACode = words("تخفیف", "پستی", "معرف", "هدیه", "دعوت", "کشور", "promo", "promotion", "discount", "coupon", "voucher", "gift",
            "zip", "postal", "post", "country", "area", "referral", "invite", "invitation")

        // ---- A plain text field known by its label (C2 review 2, finding 3) ----
        // Labels are compared in one plain form ([plain]): Persian letters for the Arabic ones, no half-space, no marks.
        private val passwordNames = listOf("password", "passphrase", "رمز عبور", "رمزعبور", "پسورد", "گذرواژه", "کلمه عبور", "کلمهی عبور", "رمز ورود", "رمز جدید", "رمز فعلی", "رمز قبلی", "تکرار رمز")
        private val codeNames = listOf("کد تایید", "کدتایید", "کد یکبار مصرف", "کد یک بار مصرف", "کد یکبار", "کد پیامکی", "کد پیامک", "رمز یکبار مصرف", "رمز یک بار مصرف",
            "رمز یکبار", "رمز پویا", "رمز دوم", "کد فعالسازی", "کد ورود", "کد امنیتی", "otp", "verification code", "verification pin", "one time code",
            "one time password", "one time pin", "sms code", "login code", "pin code", "security code", "confirmation code", "authentication code", "auth code", "2fa code")
        private val emailNames = listOf("email address", "e mail address", "email", "e mail", "ایمیل", "پست الکترونیک", "پست الکترونیکی", "رایانامه")
        // Words that may stand before the name in a label ("Enter your new password", «لطفاً تکرار رمز عبور»).
        private val before = setOf("enter", "your", "the", "a", "an", "new", "current", "old", "confirm", "repeat", "re", "retype", "type", "please",
            "input", "account", "login", "sms", "digit", "digits", "لطفا", "وارد", "کنید", "تکرار", "تایید", "ورود")
        // Words that may stand around «e-mail» in a label ("Your email address", «ایمیل خود را وارد کنید»).
        private val aroundEmail = before + setOf("address", "here", "work", "personal", "required", "optional", "id", "نشانی", "ادرس", "خود", "را",
            "شما", "الزامی", "اختیاری")

        /** [hintText] in one plain form: letters and digits, single spaces; «ي ك أ ئ» as «ی ک ا ی»; no half-space or marks. */
        internal fun plain(hintText: String): String {
            val out = StringBuilder(hintText.length)
            for (c in hintText) when {
                c == 'ي' || c == 'ى' || c == 'ئ' -> out.append('ی')
                c == 'ك' -> out.append('ک')
                c == 'أ' || c == 'إ' || c == 'آ' -> out.append('ا')
                c == 'ؤ' -> out.append('و')
                c == 'ة' || c == 'ۀ' -> out.append('ه')
                c == '\u200c' || c == 'ـ' || Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> Unit
                Character.isLetterOrDigit(c) -> out.append(c)
                else -> out.append(' ')
            }
            return out.toString().trim().replace(Regex(" +"), " ")
        }

        /**
         * [label] (in [plain] form) is the name of a field of [names]: one of them as whole words, with only [lead]
         * words (or a number) before it. With [tail], what follows must be such words too. So "Enter your password" and
         * «کد تأیید را وارد کنید» are names, and "Discuss verification code" or "Email subject" are not.
         */
        private fun names(label: String, names: List<String>, lead: Set<String>, tail: Set<String>? = null): Boolean {
            val padded = " $label "
            fun fits(part: String, allowed: Set<String>) = part.split(' ').all { it.isEmpty() || it in allowed || it.all(Char::isDigit) }
            return names.any { name ->
                val at = padded.indexOf(" $name ")
                at >= 0 && fits(padded.substring(0, at), lead) && (tail == null || fits(padded.substring(at + name.length + 2), tail))
            }
        }
        private val persianLocales = setOf("fa", "ar", "ur", "ps", "ckb", "ku")

        fun of(
            inputType: Int,
            imeOptions: Int = 0,
            hintLocales: List<String> = emptyList(),
            packageName: String? = null,
            hint: CharSequence? = null,
        ): FieldContext {
            val variation = inputType and TYPE_MASK_VARIATION
            val hintText = hint?.toString()?.takeIf { it.length <= MAX_HINT }?.let { Digits.toLatin(it).lowercase() }.orEmpty()
            val codeWordHint = codeWord.containsMatchIn(hintText) && !notACode.containsMatchIn(hintText)
            val kind = when (inputType and TYPE_MASK_CLASS) {
                TYPE_CLASS_NUMBER -> when {
                    variation == TYPE_NUMBER_VARIATION_PASSWORD -> FieldKind.PASSWORD
                    codeHint.containsMatchIn(hintText) || codeWordHint -> FieldKind.ONE_TIME_CODE
                    cardHint.containsMatchIn(hintText) || cardWord.containsMatchIn(hintText) -> FieldKind.CARD
                    phoneHint.containsMatchIn(hintText) -> FieldKind.PHONE
                    else -> FieldKind.NUMBER
                }
                TYPE_CLASS_PHONE -> if (codeHint.containsMatchIn(hintText) || codeWordHint) FieldKind.ONE_TIME_CODE else FieldKind.PHONE
                TYPE_CLASS_DATETIME -> FieldKind.NUMBER
                TYPE_CLASS_TEXT -> when (variation) {
                    TYPE_TEXT_VARIATION_PASSWORD, TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, TYPE_TEXT_VARIATION_WEB_PASSWORD -> FieldKind.PASSWORD
                    TYPE_TEXT_VARIATION_URI -> FieldKind.URL
                    TYPE_TEXT_VARIATION_EMAIL_ADDRESS, TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> FieldKind.EMAIL
                    else -> plain(hintText).let { label ->
                      when {
                        names(label, passwordNames, before) -> FieldKind.PASSWORD
                        names(label, codeNames, before) || bareCodeLabel.matches(label) -> FieldKind.ONE_TIME_CODE
                        cardHint.containsMatchIn(hintText) -> FieldKind.CARD
                        phoneHint.containsMatchIn(hintText) -> FieldKind.PHONE
                        names(label, emailNames, aroundEmail, tail = aroundEmail) -> FieldKind.EMAIL
                        amountHint.containsMatchIn(hintText) -> FieldKind.NUMBER
                        else -> FieldKind.TEXT
                      }
                    }
                }
                else -> FieldKind.TEXT
            }
            val locale = hintLocales.firstOrNull()?.substringBefore('-')?.substringBefore('_')?.lowercase()
            val localeShape = when {
                locale.isNullOrEmpty() -> null
                locale in persianLocales -> DigitShape.PERSIAN
                else -> DigitShape.LATIN
            }
            val formLike = (inputType and TYPE_MASK_CLASS) == TYPE_CLASS_TEXT && variation == 0 &&
                (inputType and (TYPE_TEXT_FLAG_MULTI_LINE or TYPE_TEXT_FLAG_IME_MULTI_LINE)) == 0 && (imeOptions and IME_MASK_ACTION) in formActions
            return FieldContext(kind, packageName.orEmpty(), (imeOptions and IME_FLAG_FORCE_ASCII) != 0, localeShape, formLike, ibanHint.containsMatchIn(hintText) || ibanPlaceholder.matches(hintText.trim()))
        }

        /** The marks that may sit inside a number: «۱۲٬۰۰۰», "3.5", "12:30", "1402/09/04", "021-8877". */
        private const val NUMBER_MARKS = ".,٫٬/:-"

        /** The shape of the number just before the cursor: a digit, or a digit and one mark; else null. */
        fun numberRunShape(before: CharSequence): DigitShape? {
            if (before.isEmpty()) return null
            val last = before[before.length - 1]
            Digits.shapeOf(last)?.let { return it }
            if (last in NUMBER_MARKS && before.length >= 2) return Digits.shapeOf(before[before.length - 2])
            return null
        }

        /** The script of the last letter in [before]: Latin → LATIN, Arabic script (Persian) → PERSIAN; none → null. */
        fun letterScript(before: CharSequence, lookBack: Int = 48): DigitShape? {
            val from = maxOf(0, before.length - lookBack)
            for (i in before.length - 1 downTo from) {
                val c = before[i]
                if (!Character.isLetter(c)) continue
                return when (Character.UnicodeScript.of(c.code)) {
                    Character.UnicodeScript.LATIN -> DigitShape.LATIN
                    Character.UnicodeScript.ARABIC -> DigitShape.PERSIAN
                    else -> null
                }
            }
            return null
        }
    }
}
