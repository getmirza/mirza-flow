package app.getmirza.keyboard.full

/** The two digit shapes a field can want (spec ع): Persian «۰–۹» or Latin "0–9". Arabic-Indic «٠–٩» is read as Persian's kin. */
enum class DigitShape { PERSIAN, LATIN }

/**
 * Converts digits between Persian (۰–۹), Arabic-Indic (٠–٩) and Latin (0–9), with the decimal mark «٫» ↔ "." and the
 * thousands mark «٬» ↔ "," (spec ع۳–ع۵). Everything else is left exactly as it is; a "." or "," is a number's mark only
 * between two digits. One character always becomes one character, so a converted text has the same length and a
 * selection keeps its range. Plain Kotlin: MirzaDigitsTest.
 */
object Digits {
    private const val PERSIAN_ZERO = '۰'
    private const val ARABIC_ZERO = '٠'
    const val PERSIAN_DECIMAL = '٫'
    const val PERSIAN_THOUSANDS = '٬'

    fun isPersian(c: Char) = c in '۰'..'۹'
    fun isArabicIndic(c: Char) = c in '٠'..'٩'
    fun isLatin(c: Char) = c in '0'..'9'
    fun isDigit(c: Char) = isPersian(c) || isArabicIndic(c) || isLatin(c)

    /** The shape of one digit; Arabic-Indic counts as [DigitShape.PERSIAN]; null for a character that is not a digit. */
    fun shapeOf(c: Char): DigitShape? = when {
        isLatin(c) -> DigitShape.LATIN
        isPersian(c) || isArabicIndic(c) -> DigitShape.PERSIAN
        else -> null
    }

    fun hasDigits(text: CharSequence) = text.any(::isDigit)

    /** The digit [value] (0–9) in [shape]. */
    fun digit(value: Int, shape: DigitShape): Char = when (shape) {
        DigitShape.PERSIAN -> PERSIAN_ZERO + value
        DigitShape.LATIN -> '0' + value
    }

    /** The value 0–9 of a digit of any shape, or -1. */
    fun valueOf(c: Char): Int = when {
        isLatin(c) -> c - '0'
        isPersian(c) -> c - PERSIAN_ZERO
        isArabicIndic(c) -> c - ARABIC_ZERO
        else -> -1
    }

    fun toLatin(text: CharSequence): String = to(text, DigitShape.LATIN)
    fun toPersian(text: CharSequence): String = to(text, DigitShape.PERSIAN)

    /** [text] with every digit (and every mark between digits) in [shape]. */
    fun to(text: CharSequence, shape: DigitShape): String = buildString(text.length) {
        for (i in text.indices) {
            val c = text[i]
            val v = valueOf(c)
            append(
                when {
                    v >= 0 -> digit(v, shape)
                    shape == DigitShape.LATIN && c == PERSIAN_DECIMAL -> '.'
                    shape == DigitShape.LATIN && c == PERSIAN_THOUSANDS -> ','
                    shape == DigitShape.PERSIAN && c == '.' && betweenDigits(text, i) -> PERSIAN_DECIMAL
                    shape == DigitShape.PERSIAN && c == ',' && betweenDigits(text, i) -> PERSIAN_THOUSANDS
                    else -> c
                },
            )
        }
    }

    private fun betweenDigits(text: CharSequence, i: Int) = i > 0 && i < text.length - 1 && isDigit(text[i - 1]) && isDigit(text[i + 1])

    /** True when [text] has a digit that is not in [shape] (an Arabic-Indic digit is not Persian here: ع۵). */
    fun needsConversion(text: CharSequence, shape: DigitShape): Boolean = text.any { c ->
        when (shape) {
            DigitShape.LATIN -> isPersian(c) || isArabicIndic(c)
            DigitShape.PERSIAN -> isLatin(c) || isArabicIndic(c)
        }
    }

    /**
     * The shape a selection is converted to by one tap (ع۴): Latin when it has a Persian or Arabic-Indic digit, else
     * Persian; null when it has no digit.
     */
    fun toggleTarget(text: CharSequence): DigitShape? = when {
        text.any { isPersian(it) || isArabicIndic(it) } -> DigitShape.LATIN
        text.any(::isLatin) -> DigitShape.PERSIAN
        else -> null
    }

    /**
     * A short label for a paste choice: the whole text when it is short, else its first digits and «…»; so the two
     * choices read «۰۹۱۲…» and «0912…».
     */
    fun preview(text: CharSequence, maxWhole: Int = 10): String {
        val line = text.trim().replace(Regex("\\s+"), " ")
        if (line.length <= maxWhole) return line
        val start = line.indexOfFirst(::isDigit).coerceAtLeast(0)
        val head = StringBuilder()
        var i = start
        while (i < line.length && head.length < 4) {
            val c = line[i]
            if (isDigit(c)) head.append(c) else if (head.isNotEmpty() && !(c == ' ' || c == '-' || c == PERSIAN_THOUSANDS || c == ',')) break
            i++
        }
        if (head.isEmpty()) head.append(line.take(4))
        return "$head…"
    }

    /**
     * Paste choices for [text] in a field that wants [target] (spec ع۳, ع۵): the field's shape first, then the text as
     * copied, each labelled with its own digits. Empty when nothing needs converting or the field wants no shape.
     */
    fun pasteChoices(text: String, target: DigitShape?): List<MirzaClipVariants.Variant> {
        if (target == null || !needsConversion(text, target)) return emptyList()
        val converted = to(text, target)
        if (converted == text) return emptyList()
        return listOf(MirzaClipVariants.Variant(preview(converted), converted), MirzaClipVariants.Variant(preview(text), text))
    }
}
