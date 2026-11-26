package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.dictionaries.sqlite.AutoDictionary
import com.anysoftkeyboard.nextword.NextWordDictionary

/**
 * Settings → personal dictionary, delete one word: forgets it in every store of the keyboard that Mirza keeps itself
 * (D1-R3): its pending learning, the restored-word list and its next-word pairs (D1b: on disk and in the running
 * keyboard's copy, NextWordDictionary.forgetEverywhere). The personal dictionary entry itself is deleted by the
 * settings screen.
 * The restored list is one store for the whole process (MirzaRestoredWordsStore.shared), so the running keyboard sees
 * the forget at once and its next save does not bring the word back.
 */
object MirzaForget {
    /** Opens the locale's auto-dictionary, forgets [word] there, and closes it. */
    fun forgetFromSettings(context: Context, locale: String, word: String) {
        val auto = AutoDictionary(context, locale)
        try {
            auto.loadDictionary()
            forget(context, locale, word, auto)
        } finally {
            auto.close()
        }
    }

    fun forget(context: Context, locale: String, word: String, auto: AutoDictionary) {
        auto.forgetWord(word)
        MirzaRestoredWordsStore.shared(context).forget(word)
        NextWordDictionary.forgetEverywhere(context, locale, word)
    }
}
