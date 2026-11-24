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

    var mode: KeyboardMode = store.load() ?: KeyboardMode.VOICE
        private set

    fun onStartInputView(@Suppress("UNUSED_PARAMETER") restarting: Boolean): KeyboardMode = mode

    fun onFinishInputView() = Unit

    fun showKeys(): KeyboardMode = set(KeyboardMode.KEYS)

    fun showVoice(): KeyboardMode = set(KeyboardMode.VOICE)

    private fun set(newMode: KeyboardMode): KeyboardMode {
        mode = newMode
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
