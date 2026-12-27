package app.getmirza.qalam

import android.content.Context

/**
 * What the full app does once the account is signed in, wherever the sign-in was started: recordings made before the sign-in
 * get their text now, links and files added while signed out are read, and the library syncs. Runs in the background.
 */
object SignedInTasks {
    fun run(context: Context) {
        Thread({
            // First: another account's library record and conversations must not reach this one.
            runCatching { AccountData.claim(context) }
            runCatching { app.getmirza.library.AgentRunner.resume(context, MirzaApi(Prefs(context))) }
            runCatching { LibraryTranscriber.get(context).catchUp() }
            runCatching { Sources.get(context).resumeUnfinished() }
            LibrarySyncing.kick(context)
        }, "mirza-after-sign-in").start()
    }
}
