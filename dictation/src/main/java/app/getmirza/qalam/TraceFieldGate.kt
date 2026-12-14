package app.getmirza.qalam

/**
 * Which fields the detailed trace may record in (docs/KEYBOARD_TRACE_V2_2026-12.md, section b). Stricter than
 * [QualityFieldGate]: only plain text, short or long message, and web text fields. Never a password, e-mail address,
 * URL, person name, postal address, number, phone, date, search or filter field, a field that asks for no suggestions
 * or no personalised learning, or an action that is a search or a go-to. Android's constants are repeated as numbers so
 * the gate is plain Kotlin and unit-tested without Android.
 */
object TraceFieldGate {
    private const val CLASS_MASK = 0x0000000f
    private const val VARIATION_MASK = 0x00000ff0
    private const val CLASS_TEXT = 1
    private const val FLAG_NO_SUGGESTIONS = 0x00080000
    private const val ACTION_MASK = 0x000000ff
    private const val ACTION_GO = 2
    private const val ACTION_SEARCH = 3
    private const val FLAG_NO_PERSONALIZED_LEARNING = 0x01000000

    private const val V_NORMAL = 0x00
    private const val V_SHORT_MESSAGE = 0x40
    private const val V_LONG_MESSAGE = 0x50
    private const val V_WEB_EDIT_TEXT = 0xa0

    /** The kind of field, as a label for the payload: "text", "message" or "web"; null when nothing may be recorded. */
    fun fieldClass(inputType: Int?, imeOptions: Int?): String? {
        if (inputType == null || imeOptions == null) return null
        if ((inputType and CLASS_MASK) != CLASS_TEXT) return null
        if (inputType and FLAG_NO_SUGGESTIONS != 0) return null
        if (imeOptions and FLAG_NO_PERSONALIZED_LEARNING != 0) return null
        val action = imeOptions and ACTION_MASK
        if (action == ACTION_SEARCH || action == ACTION_GO) return null
        return when (inputType and VARIATION_MASK) {
            V_NORMAL -> "text"
            V_SHORT_MESSAGE, V_LONG_MESSAGE -> "message"
            V_WEB_EDIT_TEXT -> "web"
            else -> null
        }
    }

    fun allowed(inputType: Int?, imeOptions: Int?): Boolean = fieldClass(inputType, imeOptions) != null
}
