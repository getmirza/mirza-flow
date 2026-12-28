package app.getmirza.qalam

import android.content.Context
import app.getmirza.library.AgentRunner
import app.getmirza.library.AskSyncRunner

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

    /**
     * Blocking; call off the main thread (a reset waits for a sync run in progress). Called at app start, first after
     * every sign-in, and at the start of every library sync run.
     */
    fun claim(context: Context) {
        val prefs = Prefs(context)
        if (decide(prefs.userId, prefs.dataOwner) == Action.NONE) return
        // Decided again under the lock: two callers at once must not reset twice, or after a sync of the new account.
        synchronized(LibrarySync.LOCK) {
            val user = prefs.userId
            when (decide(user, prefs.dataOwner)) {
                Action.NONE -> return
                Action.ADOPT -> { prefs.dataOwner = user; return }
                Action.RESET -> Unit
            }
            val ok = runCatching {
                // First, while the rows still say whose they are: files downloaded from the old account are never sent to the new one.
                Sources.get(context).keepOffAccount()
                LibraryDb.get(context).forgetAccount()
                AskSyncRunner.forgetAccount(context)
                AgentRunner.forgetAccount(context)
                TextIndex.get(context).clear()
                prefs.activeLibrary = "main"
            }
            ok.onFailure { Report.problem("account_data_reset_failed", it.message ?: it::class.java.simpleName, it) }
            // Only a finished reset moves the data to the new account; a failed one is tried again next time.
            if (ok.isSuccess) prefs.dataOwner = user
            Monitoring.event("account_data_reset", mapOf("ok" to ok.isSuccess))
        }
    }
}
