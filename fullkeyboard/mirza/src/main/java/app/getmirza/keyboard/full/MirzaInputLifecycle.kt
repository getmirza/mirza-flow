package app.getmirza.keyboard.full

/**
 * Owner, 10 Dec 2026 (report A): the last calls Android made to start and finish the input, oldest first, for the
 * events that say suggestions or swipe were off. S: onStartInput, V: onStartInputView, f: onFinishInput,
 * F: onFinishInputView; the digit after S, V and F is the restarting (finishing input, for F) flag. No text. Plain Kotlin.
 */
class MirzaInputLifecycle {
    private val calls = ArrayDeque<String>()
    private var startInputAt = -1L
    private var startViewAt = -1L

    fun startInput(restarting: Boolean, now: Long) { add("S" + bit(restarting)); startInputAt = now }
    fun startInputView(restarting: Boolean, now: Long) { add("V" + bit(restarting)); startViewAt = now }
    fun finishInput(@Suppress("UNUSED_PARAMETER") now: Long) = add("f")
    fun finishInputView(finishingInput: Boolean, @Suppress("UNUSED_PARAMETER") now: Long) = add("F" + bit(finishingInput))

    /** The last [KEPT] calls, oldest first, joined by «>». */
    fun order(): String = calls.joinToString(">")

    /** Milliseconds since the last onStartInput; null before the first. */
    fun sinceStartInput(now: Long): Long? = if (startInputAt < 0) null else now - startInputAt

    /** Milliseconds since the last onStartInputView; null before the first. */
    fun sinceStartInputView(now: Long): Long? = if (startViewAt < 0) null else now - startViewAt

    /** The event properties: the order and the two times. */
    fun props(now: Long): Map<String, Any?> = buildMap {
        put("lifecycle", order())
        sinceStartInput(now)?.let { put("since_start_ms", it) }
        sinceStartInputView(now)?.let { put("since_start_view_ms", it) }
    }

    private fun add(call: String) {
        if (calls.size == KEPT) calls.removeFirst()
        calls.addLast(call)
    }

    private fun bit(b: Boolean) = if (b) "1" else "0"

    private companion object { const val KEPT = 8 }
}

/**
 * Owner, 10 Dec 2026 (report A): predictions found off in a plain text field when a key or a swipe starts, and turned on
 * again. One event per field, with the field's kind, its non-PII editor flags and the order of the last start and finish
 * calls; never any text.
 */
object MirzaPredictionHeal {
    const val EVENT = "full_predictions_restored"

    fun props(trigger: String, field: FieldKind, inputType: Int, lifecycle: Map<String, Any?>): Map<String, Any?> = buildMap {
        put("trigger", trigger)
        put("field", field.name.lowercase())
        put("input_class", inputType and android.view.inputmethod.EditorInfo.TYPE_MASK_CLASS)
        put("input_variation", inputType and android.view.inputmethod.EditorInfo.TYPE_MASK_VARIATION)
        put("no_suggestions_flag", (inputType and android.view.inputmethod.EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0)
        putAll(lifecycle)
    }
}
