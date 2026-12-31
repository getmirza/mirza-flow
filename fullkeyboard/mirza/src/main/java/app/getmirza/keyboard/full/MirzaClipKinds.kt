package app.getmirza.keyboard.full

import app.getmirza.qalam.tr

/**
 * Kinds of clipboard items (spec ک۲). [IMAGE] is a screenshot (work package B4). [ADDRESS] is a postal address
 * (Persian or English, [MirzaAddress]); a history saved before it existed keeps such items as [TEXT].
 */
enum class ClipKind { CODE, PHONE, CARD, IBAN, URL, EMAIL, ADDRESS, TEXT, IMAGE, FILE }

/** Sorts a copied text into a [ClipKind]. Plain Kotlin, no Android: unit-tested in MirzaClipClassifierTest. */
object MirzaClipClassifier {
    /** Messages longer than this are text, even when they hold a code. */
    private const val MAX_CODE_MESSAGE = 240
    private val separators = Regex("[\\s\\-()\\u200c\\u200e\\u200f]")
    private val email = Regex("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$")
    private val url = Regex(
        "^(?:(?:https?://|www\\.)\\S+|[A-Za-z0-9\\-]+(?:\\.[A-Za-z0-9\\-]+)*\\.(?:ir|com|org|net|io|me|app|dev|co|info|xyz)(?:[/?#]\\S*)?)$",
        RegexOption.IGNORE_CASE,
    )
    private val codeWords = Regex("(?:کد|رمز|code|otp|pin|password|تأیید|تایید)", RegexOption.IGNORE_CASE)
    private val digitRun = Regex("(?<![0-9])[0-9]{4,8}(?![0-9])")

    fun classify(raw: String): ClipKind {
        val text = raw.trim()
        if (text.isEmpty()) return ClipKind.TEXT
        val latin = latinDigits(text)
        val compact = separators.replace(latin, "")
        if (compact.all { it.isDigit() }) {
            when {
                compact.length in 4..8 && separators.replace(latin, " ").trim().split(' ').size <= 2 -> return ClipKind.CODE
                compact.length == 16 && luhn(compact) -> return ClipKind.CARD
                phone(compact) != null -> return ClipKind.PHONE
            }
        }
        if (compact.startsWith("+") && phone(compact) != null) return ClipKind.PHONE
        if (iban(compact) != null) return ClipKind.IBAN
        if (!text.contains(Regex("\\s"))) {
            if (email.matches(text)) return ClipKind.EMAIL
            if (url.matches(text)) return ClipKind.URL
        }
        // A message with a code and an address is a code (the chip, the one-time-code offer, «فقط کد»).
        if (codeIn(text) != null) return ClipKind.CODE
        if (MirzaAddress.isAddress(text)) return ClipKind.ADDRESS
        return ClipKind.TEXT
    }

    /** The one code (4–8 digits) in a short message that names a code («کد»، «رمز»، "code"); null when not exactly one. */
    fun codeIn(text: String): String? {
        if (text.length > MAX_CODE_MESSAGE || !codeWords.containsMatchIn(text)) return null
        val runs = digitRun.findAll(latinDigits(text)).map { it.value }.toList()
        return runs.singleOrNull()
    }

    /** An Iranian phone number as its 10 national digits after the leading 0 (9121234567 or 2188776655); else null. */
    fun phone(compact: String): String? {
        val digits = compact.removePrefix("+")
        val national = when {
            digits.startsWith("0098") -> digits.substring(4)
            digits.startsWith("98") && digits.length == 12 -> digits.substring(2)
            digits.startsWith("0") && digits.length == 11 -> digits.substring(1)
            digits.length == 10 && digits.startsWith("9") && !compact.startsWith("+") -> digits
            else -> return null
        }
        if (compact.startsWith("+") && !digits.startsWith("98")) return null
        return national.takeIf { it.length == 10 && it.all(Char::isDigit) && it[0] != '0' }
    }

    /** A valid Iranian IBAN (شبا) in its compact upper-case form, or null. */
    fun iban(compact: String): String? {
        val upper = compact.uppercase()
        if (!Regex("^IR[0-9]{24}$").matches(upper)) return null
        val rearranged = upper.substring(4) + upper.substring(0, 4)
        var rest = 0
        for (c in rearranged) {
            val v = if (c.isDigit()) c.toString() else (c - 'A' + 10).toString()
            for (d in v) rest = (rest * 10 + (d - '0')) % 97
        }
        return upper.takeIf { rest == 1 }
    }

    fun luhn(digits: String): Boolean {
        var sum = 0
        for ((i, c) in digits.reversed().withIndex()) {
            var d = c - '0'
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }

    /** Persian (۰–۹) and Arabic-Indic (٠–٩) digits as Latin, for matching only. The full converter is B2's. */
    fun latinDigits(text: String): String = buildString(text.length) {
        for (c in text) append(
            when (c) {
                in '۰'..'۹' -> '0' + (c - '۰')
                in '٠'..'٩' -> '0' + (c - '٠')
                else -> c
            },
        )
    }
}

/** Recognizes short, structured postal addresses in Persian and English. */
private object MirzaAddress {
    private const val MAX_CHARS = 300
    private const val MAX_LINES = 5
    private const val NO_LETTER_BEFORE = "(?<![\\p{L}\u200c])"
    private const val NO_LETTER_AFTER = "(?![\\p{L}\u200c])"
    private fun words(vararg words: String) =
        Regex(NO_LETTER_BEFORE + "(?:" + words.joinToString("|") + ")" + NO_LETTER_AFTER)

    private const val STREET = "خیابان|خ\\.|کوچه|ک\\.|بلوار|بزرگراه|اتوبان|میدان|بن[\u200c ]?بست|کوی|شهرک|جاده|میدانگاه"
    private val street = words(STREET)
    private val streetAtStart = Regex("^(?:$STREET)$NO_LETTER_AFTER")
    private val addressBreak = Regex("[،,\n]")
    private val buildingNumber = Regex(NO_LETTER_BEFORE + "(?:پلاک|طبقه|واحد)\\s*[:،.]?\\s*[0-9]+(?=$|[،,\\s])")
    private val postcode = Regex(NO_LETTER_BEFORE + "کد[\u200c ]?پستی\\s*[:،.]?\\s*[0-9]{5}[ -]?[0-9]{5}(?![0-9])")
    private val prose = words("فردا", "دیروز", "امروز", "را", "دیدم", "بودم", "رفتم", "می[\u200c ]?رم", "بگیرم", "بریم", "منتظرم", "هست", "است")

    private const val EN_STREET = "Street|St\\.?|Avenue|Ave\\.?|Road|Rd\\.?|Boulevard|Blvd\\.?|Lane|Ln\\.?|Drive|Dr\\.?|Way|Court|Ct\\.?|Place|Pl\\.?|Square|Sq\\.?|Terrace|Close|Crescent|Parkway|Highway|Hwy\\.?"
    private const val EN_NAME = "[A-Z][A-Za-z'.-]*"
    private const val EN_POSTCODE = "(?:[0-9]{5}(?:-[0-9]{4})?|[A-Z]{1,2}[0-9][A-Z0-9]?\\s+[0-9][A-Z]{2})"
    private const val EN_PART = "(?:$EN_NAME(?:[ \t]+$EN_NAME){0,3}(?:[ \t]+$EN_POSTCODE)?|$EN_POSTCODE|(?:Apt\\.?|Suite|Unit)[ \t]+[A-Za-z0-9-]+)"
    private val english = Regex(
        "^[0-9]{1,6}[A-Za-z]?(?:-[0-9]{1,4})?[ \t]+(?:$EN_NAME[ \t]+){1,4}(?:$EN_STREET)" +
            "(?:[ \t]*[,\n][ \t]*$EN_PART){0,4}(?:[ \t]+$EN_POSTCODE)?$",
    )

    fun isAddress(raw: String): Boolean {
        val text = raw.trim()
        if (text.length > MAX_CHARS || text.lineSequence().take(MAX_LINES + 1).count() > MAX_LINES) return false
        if (english.matches(text)) return true
        val persian = MirzaClipClassifier.latinDigits(text).replace('ي', 'ی').replace('ك', 'ک')
        if (!street.containsMatchIn(persian) || prose.containsMatchIn(persian)) return false
        val structured = streetAtStart.containsMatchIn(persian) || addressBreak.containsMatchIn(persian)
        return postcode.containsMatchIn(persian) || (structured && buildingNumber.containsMatchIn(persian))
    }
}

/** Smart paste (spec ک۴): other shapes of an item, offered beside it. */
object MirzaClipVariants {
    /** [short]: the name on a clipboard tile, where a long [label] does not fit (null: [label] is short). */
    data class Variant(val label: String, val text: String, val short: String? = null)

    /**
     * Digit shapes on paste (spec ع۳, ع۵; B2): the keyboard service sets it while a field is open. It gives the text in
     * the field's digit shape and then the text as copied ([Digits.pasteChoices]), or nothing. These come first.
     */
    @Volatile var digitHook: ((text: String, kind: ClipKind) -> List<Variant>)? = null

    fun of(text: String, kind: ClipKind, formatted: Boolean): List<Variant> {
        val compact = MirzaClipClassifier.latinDigits(text).replace(Regex("[\\s\\-()\\u200c\\u200e\\u200f]"), "")
        val out = when (kind) {
            ClipKind.CARD -> listOf(
                Variant(tr("بی‌فاصله", "No spaces"), compact),
                Variant(tr("با فاصله", "With spaces"), compact.chunked(4).joinToString(" ")),
            )
            ClipKind.PHONE -> MirzaClipClassifier.phone(compact)?.let {
                listOf(Variant(if (it.startsWith("9")) tr("با ۰۹", "With 09") else tr("با ۰", "With 0"), "0$it"), Variant(tr("با ۹۸+", "With +98"), "+98$it"))
            }.orEmpty()
            ClipKind.IBAN -> MirzaClipClassifier.iban(compact)?.let {
                listOf(Variant(tr("بی‌فاصله", "No spaces"), it), Variant(tr("با فاصله", "With spaces"), it.chunked(4).joinToString(" ")))
            }.orEmpty()
            ClipKind.CODE -> MirzaClipClassifier.codeIn(text)?.let { listOf(Variant(tr("فقط کد", "Code only"), it)) }.orEmpty()
            else -> if (formatted) listOf(Variant(tr("متن ساده", "Plain text"), plain(text))) else emptyList()
        }
        // The field's digit shape first, then the text as copied, so the person always sees the original (ع۵).
        val digits = digitHook?.invoke(text, kind).orEmpty()
        return (digits + out.filter { it.text != text }).distinctBy { it.text }
    }

    /** The text without formatting: lines trimmed, runs of spaces as one. */
    fun plain(text: String): String =
        text.trim().lines().joinToString("\n") { it.trim().replace(Regex("[ \\t\\u00a0]+"), " ") }
}
