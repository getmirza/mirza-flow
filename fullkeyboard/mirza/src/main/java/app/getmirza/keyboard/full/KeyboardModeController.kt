package app.getmirza.keyboard.full

/** Which surface the unified Mirza keyboard is currently showing. */
enum class KeyboardMode {
    VOICE,
    KEYS,
}

/**
 * Mode state machine for the unified Mirza full keyboard (owner decisions, 2026-11-22):
 * - Voice is always the default mode.
 * - Every new text field (and every fresh keyboard open after hiding) opens in voice mode.
 *   The last mode is never remembered across fields or sessions.
 * - While a field stays open in keys mode, Android's internal `restarting = true` callback
 *   keeps the user in keys mode so typing is not interrupted mid-sentence.
 */
class KeyboardModeController {
    var mode: KeyboardMode = KeyboardMode.VOICE
        private set

    private var activeSession = false

    fun onStartInputView(restarting: Boolean): KeyboardMode {
        if (!restarting || !activeSession) {
            mode = KeyboardMode.VOICE
        }
        activeSession = true
        return mode
    }

    fun onFinishInputView() {
        activeSession = false
        mode = KeyboardMode.VOICE
    }

    fun showKeys(): KeyboardMode {
        mode = KeyboardMode.KEYS
        return mode
    }

    fun showVoice(): KeyboardMode {
        mode = KeyboardMode.VOICE
        return mode
    }
}
