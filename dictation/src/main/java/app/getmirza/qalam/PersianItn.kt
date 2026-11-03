package app.getmirza.qalam

/**
 * The offline model writes numbers as words ("صد و بیست و سه"). This turns runs of number words
 * into Persian digits. A lone small number ("سه کتاب") stays a word, since that is how people
 * usually write it; anything of ten or more, or built from several words, becomes digits.
 */
object PersianItn {
    private val units = mapOf(
        "صفر" to 0, "یک" to 1, "دو" to 2, "سه" to 3, "چهار" to 4, "پنج" to 5, "شش" to 6, "شیش" to 6,
        "هفت" to 7, "هشت" to 8, "نه" to 9,
    )
    private val teens = mapOf(
        "ده" to 10, "یازده" to 11, "دوازده" to 12, "سیزده" to 13, "چهارده" to 14, "پانزده" to 15, "پونزده" to 15,
        "شانزده" to 16, "شونزده" to 16, "هفده" to 17, "هجده" to 18, "نوزده" to 19,
    )
    private val tens = mapOf(
        "بیست" to 20, "سی" to 30, "چهل" to 40, "پنجاه" to 50, "شصت" to 60, "هفتاد" to 70, "هشتاد" to 80, "نود" to 90,
    )
    private val hundreds = mapOf(
        "صد" to 100, "دویست" to 200, "سیصد" to 300, "سی‌صد" to 300, "چهارصد" to 400, "پانصد" to 500,
        "ششصد" to 600, "شیشصد" to 600, "هفتصد" to 700, "هشتصد" to 800, "نهصد" to 900,
    )
    private val scales = mapOf("هزار" to 1_000L, "میلیون" to 1_000_000L, "میلیارد" to 1_000_000_000L)

    private fun small(word: String): Int? = units[word] ?: teens[word] ?: tens[word] ?: hundreds[word]
    private fun isNumberWord(word: String) = small(word) != null || word in scales

    fun convert(text: String): String {
        if (text.isBlank()) return text
        val parts = text.split(' ')
        val out = ArrayList<String>(parts.size)
        var i = 0
        while (i < parts.size) {
            if (!isNumberWord(parts[i])) {
                out.add(parts[i])
                i++
                continue
            }
            // A run: number words, optionally joined by "و" when another number word follows.
            var j = i
            val words = ArrayList<String>()
            while (j < parts.size) {
                if (isNumberWord(parts[j])) {
                    words.add(parts[j])
                    j++
                } else if (parts[j] == "و" && j + 1 < parts.size && isNumberWord(parts[j + 1]) && words.isNotEmpty()) {
                    j++
                } else break
            }
            out.add(render(words))
            i = j
        }
        return out.joinToString(" ")
    }

    private fun render(words: List<String>): String {
        var total = 0L
        var current = 0L
        for (w in words) {
            val scale = scales[w]
            if (scale != null) {
                total += maxOf(current, 1L) * scale
                current = 0
            } else {
                current += small(w)!!
            }
        }
        val value = total + current
        // "سه", "پنج": a single small number reads better as a word.
        if (words.size == 1 && value < 10 && scales[words[0]] == null) return words[0]
        return value.toString().map { if (it in '0'..'9') '۰' + (it - '0') else it }.joinToString("")
    }
}
