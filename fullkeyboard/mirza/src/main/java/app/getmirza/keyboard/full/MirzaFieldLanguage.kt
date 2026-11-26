package app.getmirza.keyboard.full

/**
 * Spec پ۹: web-address and e-mail fields open the English letters, as Gboard does; the next ordinary field gets the
 * person's own language back. Plain Kotlin: the keyboard service asks it at each new field (not on a restart of the
 * same field) and switches the letters to the id it returns. Memory only.
 *
 * - An internet field (URL, e-mail) gives English, when English is on ([english] null: the person turned it off, the
 *   letters stay as they are).
 * - The language in use before the first internet field is the person's; a following ordinary field gets it back.
 *   A language picked inside the internet field does not change that (Gboard keeps the person's language too).
 */
class MirzaFieldLanguage {
    private var person: String? = null
    private var inInternet = false

    /**
     * A new field opened. [before]: the letters' language before the engine chose this field's keys; [now]: the
     * language it chose. Returns the language to switch to, or null to keep [now].
     */
    fun onField(kind: FieldKind, before: String?, now: String?, english: String?): String? {
        if (kind == FieldKind.URL || kind == FieldKind.EMAIL) {
            if (!inInternet) person = before ?: now
            inInternet = true
            return english?.takeIf { it != now }
        }
        val back = person.takeIf { inInternet }
        inInternet = false
        person = null
        return back?.takeIf { it != now }
    }
}
