package app.getmirza.keyboard.full

import android.content.Context
import com.anysoftkeyboard.dictionaries.sqlite.AutoDictionary
import java.io.File

/**
 * Settings → personal dictionary, delete one word: forgets it in every store of the keyboard that Mirza keeps itself
 * (D1-R3): its pending learning and the restored-word list. The personal dictionary entry itself is deleted by the
 * settings screen. Next-word pairs are NOT forgotten yet: the next-word store (native) has no per-word delete.
 * The running keyboard service holds its restored list in memory and writes it back after its next restore, so the
 * forget is complete after the keyboard restarts (the test restarts it).
 */
object MirzaForget {
    /** The file of the restored-word list (MirzaFullKeyboardService keeps it in the same folder). */
    const val RESTORED_WORDS_FILE = "mirza_restored_words.txt"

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
        removeRestored(File(context.noBackupFilesDir, RESTORED_WORDS_FILE), word)
    }

    /** Drops the lines of the restored list ("word<TAB>count") that name [word]; the rest is kept as it is. */
    internal fun removeRestored(file: File, word: String) {
        if (!file.isFile) return
        val kept = file.readLines().filter { line -> line.substringBefore('\t') != word }
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(kept.joinToString("") { it + "\n" })
        if (!temp.renameTo(file)) {
            file.writeText(kept.joinToString("") { it + "\n" })
            temp.delete()
        }
    }
}
