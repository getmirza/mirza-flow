package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.prefs.DirectBootAwareSharedPreferences

/** Which surface the unified Mirza keyboard is currently showing. */
enum class KeyboardMode {
    VOICE,
    KEYS,
}

/**
 * Mode of the unified Mirza full keyboard (owner, 24 Nov, replacing 22 Nov "every field opens in voice"):
 * - The first open ever is voice.
 * - After that the keyboard opens in the mode the person last left it in: in the next field, after hiding, and after
 *   the keyboard process restarts. [Store] keeps the mode.
 */
class KeyboardModeController(private val store: Store) {
    /** Where the last mode is kept. */
    interface Store {
        fun load(): KeyboardMode?
        fun save(mode: KeyboardMode)
    }

    /** The mode the person left the keyboard in (kept). */
    var savedMode: KeyboardMode = store.load() ?: KeyboardMode.VOICE
        private set

    /**
     * A password, phone or e-mail field opens with the keys (spec پ۹; owner, 23 Dec 2026): the microphone only when the person asks for it. The saved mode
     * is not changed, so the next ordinary field opens as before.
     */
    private var keysForField = false

    /** The mode shown now. */
    val mode: KeyboardMode get() = if (keysForField) KeyboardMode.KEYS else savedMode

    fun onStartInputView(@Suppress("UNUSED_PARAMETER") restarting: Boolean, keysField: Boolean = false): KeyboardMode {
        keysForField = keysField
        return mode
    }

    fun onFinishInputView() { keysForField = false }

    /** The keys for a short visit from voice (its clipboard page): the saved mode is not changed. */
    fun peekKeys() { keysForField = true }

    /** Ends that visit: the saved mode shows again. */
    fun endPeek() { keysForField = false }

    fun showKeys(): KeyboardMode = set(KeyboardMode.KEYS)

    fun showVoice(): KeyboardMode = set(KeyboardMode.VOICE)

    private fun set(newMode: KeyboardMode): KeyboardMode {
        keysForField = false
        savedMode = newMode
        store.save(newMode)
        return mode
    }

    /** Keeps the mode in the keyboard's own settings file. */
    class PrefsStore(context: Context) : Store {
        private val prefs = DirectBootAwareSharedPreferences.create(context)

        override fun load() = prefs.getString(KEY, null)?.let { saved -> KeyboardMode.entries.firstOrNull { it.name == saved } }

        override fun save(mode: KeyboardMode) {
            prefs.edit().putString(KEY, mode.name).apply()
        }

        private companion object {
            const val KEY = "mirza_keyboard_mode"
        }
    }
}
