package app.getmirza.keyboard.full

import app.getmirza.qalam.tr

/**
 * Why a swipe cannot run here (owner, 2 Dec: "the person never meets a silent swipe failure"). A drag that starts on a
 * letter of the alphabet keys while swipe cannot run gets one short line on the bar for about 3 s, once per field, and
 * one event [EVENT] with the reason and the field's kind (no text). Plain Kotlin; the service feeds it.
 */
object MirzaSwipeNotice {
    const val EVENT = "full_swipe_unavailable"
    const val SHOW_MS = 3_000L

    enum class Reason(val wire: String) {
        /** The user turned on code mode for this app: swipe and suggestions stay off until turned off. */
        CODE_MODE("code_mode"),
        /** The field asked for no suggestions (a password, terminal, URL/email with NO_SUGGESTIONS): swipe writes no words there. */
        FIELD_NO_PREDICTIONS("field_no_predictions"),
        /** The swipe words of these keys are still loading. */
        DETECTOR_NOT_READY("detector_not_ready"),
        /** These alphabet keys have no swipe words. */
        LAYOUT("layout"),
    }

    /**
     * Null: swipe can run, or nothing is said ([swipeOn]: the person's own swipe setting; off, they chose it; not on
     * the numbers and symbols page).
     */
    fun reason(
        swipeOn: Boolean,
        alphabet: Boolean,
        predictionOn: Boolean,
        layoutSupports: Boolean,
        detectorReady: Boolean,
        codeMode: Boolean = false,
    ): Reason? = when {
        !swipeOn || !alphabet -> null
        codeMode -> Reason.CODE_MODE
        !predictionOn -> Reason.FIELD_NO_PREDICTIONS
        !layoutSupports -> Reason.LAYOUT
        !detectorReady -> Reason.DETECTOR_NOT_READY
        else -> null
    }

    fun text(reason: Reason): String = when (reason) {
        Reason.CODE_MODE -> tr("حالت کد روشن است؛ کشیدن و پیشنهاد خاموش است.", "Code mode is on; swipe and suggestions are off.")
        Reason.FIELD_NO_PREDICTIONS -> tr("در این کادر کشیدن کار نمی‌کند؛ حرف‌ها را تک‌تک بزنید.", "Swipe does not work in this field; tap the letters.")
        Reason.DETECTOR_NOT_READY -> tr("کشیدن هنوز آماده نیست؛ چند لحظه‌ی دیگر دوباره بکشید.", "Swipe is not ready yet; try again in a moment.")
        Reason.LAYOUT -> tr("این صفحه‌کلید کشیدن ندارد؛ حرف‌ها را تک‌تک بزنید.", "These keys have no swipe; tap the letters.")
    }

    /** The event's properties: the reason, the field's kind, and non-PII editor flags; never any text. */
    fun props(
        reason: Reason,
        field: FieldKind,
        inputType: Int? = null,
        showSuggestions: Boolean? = null,
    ): Map<String, Any?> = buildMap {
        put("reason", reason.wire)
        put("field", field.name.lowercase())
        if (inputType != null) {
            put("input_class", inputType and android.view.inputmethod.EditorInfo.TYPE_MASK_CLASS)
            put("input_variation", inputType and android.view.inputmethod.EditorInfo.TYPE_MASK_VARIATION)
            put("no_suggestions_flag", (inputType and android.view.inputmethod.EditorInfo.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0)
        }
        if (showSuggestions != null) put("show_suggestions", showSuggestions)
    }
}
