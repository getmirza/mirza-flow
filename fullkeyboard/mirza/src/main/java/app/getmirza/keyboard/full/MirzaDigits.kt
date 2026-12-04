package app.getmirza.keyboard.full

/** The two digit shapes a field can want (spec ع): Persian «۰–۹» or Latin "0–9". Arabic-Indic «٠–٩» is read as Persian's kin. */
enum class DigitShape { PERSIAN, LATIN }

/**
 * Converts digits between Persian (۰–۹), Arabic-Indic (٠–٩) and Latin (0–9), with the decimal mark «٫» ↔ "." and the
 * thousands mark «٬» ↔ "," (spec ع۳–ع۵). Everything else is left exactly as it is. A mark changes only between two
 * digits of one number that reads as a single decimal or thousands pattern («12,500», "3.75", "1,234,567.5"); a
 * version, an address or a list ("1.2.3", "192.168.1.1", "1,2") keeps its marks (wave 2b review D-3). One character
 * always becomes one character, so a converted text has the same length and a selection keeps its range.
 * Plain Kotlin: MirzaDigitsTest.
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

    /**
     * [text] with every digit, and the marks of every single decimal or thousands pattern, in [shape]. [before] and
     * [after] are the characters bordering [text] in the field (a selection cut out of «1.2.3»): a number is judged
     * whole, and its marks change only when the whole number is inside [text]; a part of a version, an address or a
     * cut number keeps its marks (review R8). Only [text] is returned.
     */
    fun to(text: CharSequence, shape: DigitShape, before: CharSequence = "", after: CharSequence = ""): String {
        val whole = "$before$text$after"
        val marks = numberMarks(whole, before.length, before.length + text.length)
        return buildString(text.length) {
            for (i in text.indices) {
                val c = text[i]
                val v = valueOf(c)
                append(
                    when {
                        v >= 0 -> digit(v, shape)
                        !marks[before.length + i] -> c
                        isDecimalMark(c) -> if (shape == DigitShape.LATIN) '.' else PERSIAN_DECIMAL
                        else -> if (shape == DigitShape.LATIN) ',' else PERSIAN_THOUSANDS
                    },
                )
            }
        }
    }

    private fun isDecimalMark(c: Char) = c == '.' || c == PERSIAN_DECIMAL
    private fun isThousandsMark(c: Char) = c == ',' || c == PERSIAN_THOUSANDS

    /**
     * The marks of [text] that belong to a number's single pattern: thousands marks with groups of three (the first
     * group one to three digits), at most one decimal mark, last. Any other mix leaves every mark of that number.
     */
    private fun numberMarks(text: CharSequence, from: Int = 0, to: Int = text.length): BooleanArray {
        val out = BooleanArray(text.length)
        var i = 0
        while (i < text.length) {
            if (!isDigit(text[i])) { i++; continue }
            val groups = ArrayList<Int>()
            val seps = ArrayList<Int>()
            var len = 0
            var j = i
            while (j < text.length) {
                val c = text[j]
                when {
                    isDigit(c) -> { len++; j++ }
                    (isDecimalMark(c) || isThousandsMark(c)) && len > 0 && j + 1 < text.length && isDigit(text[j + 1]) -> {
                        groups += len; seps += j; len = 0; j++
                    }
                    else -> break
                }
            }
            groups += len
            // Only a number wholly inside [from, to) has its marks changed.
            if (seps.isNotEmpty() && i >= from && j <= to && singlePattern(text, groups, seps)) seps.forEach { out[it] = true }
            i = j
        }
        return out
    }

    private fun singlePattern(text: CharSequence, groups: List<Int>, seps: List<Int>): Boolean {
        val decimals = seps.count { isDecimalMark(text[it]) }
        if (decimals > 1) return false
        if (decimals == 1 && !isDecimalMark(text[seps.last()])) return false
        val thousands = seps.size - decimals
        if (thousands == 0) return true
        if (groups[0] !in 1..3) return false
        return (1..thousands).all { groups[it] == 3 }
    }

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
     * copied, each labelled with its own digits. Empty when nothing needs converting, the field wants no shape, or
     * [text] has words in it ([isNumberOnly]).
     */
    fun pasteChoices(text: String, target: DigitShape?): List<MirzaClipVariants.Variant> {
        if (target == null || !isNumberOnly(text) || !needsConversion(text, target)) return emptyList()
        val converted = to(text, target)
        if (converted == text) return emptyList()
        return listOf(MirzaClipVariants.Variant(preview(converted), converted, digitsName(converted)), MirzaClipVariants.Variant(preview(text), text, digitsName(text)))
    }

    /** Marks a copied number may carry: spaces (also no-break), signs, separators, a phone's «+» and brackets, a date's «/» and «:», and the invisible direction marks messengers wrap numbers in. */
    private const val NUMBER_MARKS = " \t\n+-–−()./,:#*%٪$PERSIAN_DECIMAL$PERSIAN_THOUSANDS\r\u00a0\u202f\u200c\u200e\u200f\u061c\u202a\u202b\u202c\u202d\u202e\u2066\u2067\u2068\u2069"

    /**
     * True when [text] is a number and nothing else: digits with only [NUMBER_MARKS] between them. Owner, 4 Dec: a
     * copied text with words in it is pasted as it is; the digit choice is only for a copied number.
     */
    fun isNumberOnly(text: CharSequence): Boolean = hasDigits(text) && text.all { isDigit(it) || it in NUMBER_MARKS }

    /** A short name for the digits [text] is written in, for a small button: «123», «١٢٣» (Arabic) or «۱۲۳». */
    private fun digitsName(text: String): String = when {
        text.any { it in '٠'..'٩' } -> "١٢٣"
        text.any { it in '۰'..'۹' } -> "۱۲۳"
        else -> "123"
    }
}
