package app.getmirza.keyboard.full

import app.getmirza.qalam.tr
/**
 * The languages «ترجمه» offers (owner, 20 Dec 2026): the person's own text decides the first one, then the languages
 * of the keyboards they have on, then a few common ones. [code] is the server's `target_language`.
 */
object MirzaTranslateTargets {
    data class Target(val code: String, val fa: String, val en: String, val icon: String = "globe")

    private val BUILT_IN = listOf(
        Target("en", "انگلیسی", "English"),
        Target("fa", "فارسی", "Persian"),
        Target("ar", "عربی", "Arabic"),
        Target("tr", "ترکی", "Turkish"),
        Target("az", "آذری", "Azerbaijani"),
        Target("ckb", "کردی", "Kurdish (Sorani)"),
        Target("ps", "پشتو", "Pashto"),
        Target("ur", "اردو", "Urdu"),
        Target("de", "آلمانی", "German"),
        Target("fr", "فرانسوی", "French"),
        Target("es", "اسپانیایی", "Spanish"),
        Target("it", "ایتالیایی", "Italian"),
        Target("pt", "پرتغالی", "Portuguese"),
        Target("nl", "هلندی", "Dutch"),
        Target("ru", "روسی", "Russian"),
    ).associateBy { it.code }

    /** The row's settings may name other languages ([MirzaAiRow.languages]); else the built-in ones. */
    private val ALL: Map<String, Target> get() = MirzaAiRow.current.languages?.associateBy { it.code } ?: BUILT_IN

    const val MAX = 5

    /** Text written mostly in Arabic script counts as Persian here; anything else as Latin or other. */
    private fun mostlyArabicScript(text: String): Boolean {
        var arabic = 0
        var letters = 0
        for (ch in text) {
            if (!ch.isLetter()) continue
            letters++
            if (ch.code in 0x0600..0x06FF || ch.code in 0xFB50..0xFEFF) arabic++
        }
        return letters > 0 && arabic * 2 >= letters
    }

    /** At most [MAX] choices for [text], given the language codes of the enabled keyboards (any case, `fa_IR` form too). */
    fun choices(text: String, keyboardLocales: List<String>): List<Target> {
        val persianText = mostlyArabicScript(text)
        val own = keyboardLocales.map { it.substringBefore('_').substringBefore('-').lowercase() }
        val order = ArrayList<String>()
        if (persianText) order += "en" else order += listOf("fa", "en")
        order += own
        order += listOf("ar", "tr", "de", "fr", "ru", "es")
        val all = ALL
        order += all.keys
        return order.distinct()
            .filter { it in all && !(persianText && it == "fa") }
            .take(MAX)
            .map { all.getValue(it) }
    }

    fun label(t: Target): String = tr(t.fa, t.en)
}
