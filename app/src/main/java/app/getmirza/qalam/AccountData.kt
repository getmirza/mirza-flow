package app.getmirza.qalam

import android.content.Context
import app.getmirza.library.AskDb

/**
 * What on this phone belongs to one account: the library's sync record (which file is which entry in the account,
 * the read position in its change list) and the «بپرس» conversations. When another account signs in, those go, so
 * the old account's entries and questions are never shown to, or sent into, the new one. The files themselves stay.
 * Signing out and back in to the same account changes nothing.
 */
object AccountData {
    enum class Action { NONE, ADOPT, RESET }

    /** [userId] is the signed-in account now (empty when signed out), [owner] the one the kept data belongs to. */
    fun decide(userId: String, owner: String): Action = when {
        userId.isBlank() || owner == userId -> Action.NONE
        // Installs from before this check: the data on the phone is taken to be the signed-in account's.
        owner.isBlank() -> Action.ADOPT
        else -> Action.RESET
    }

    /** Blocking (a short database write when the account changed). Called at app start and after every sign-in. */
    fun claim(context: Context) {
        val prefs = Prefs(context)
        val user = prefs.userId
        when (decide(user, prefs.dataOwner)) {
            Action.NONE -> return
            Action.ADOPT -> prefs.dataOwner = user
            Action.RESET -> synchronized(LibrarySync.LOCK) {
                val ok = runCatching {
                    LibraryDb.get(context).forgetAccount()
                    AskDb.get(context).forgetAccount()
                    prefs.activeLibrary = "main"
                }
                ok.onFailure { Report.problem("account_data_reset_failed", it.message ?: it::class.java.simpleName, it) }
                // Only a finished reset moves the data to the new account; a failed one is tried again next time.
                if (ok.isSuccess) prefs.dataOwner = user
                Monitoring.event("account_data_reset", mapOf("ok" to ok.isSuccess))
            }
        }
    }
}
