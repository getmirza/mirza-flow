package app.getmirza.qalam

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.UserManager

/**
 * The phone right after a restart, before its first unlock (owner, 21 Nov: Android's «after a reboot, this app can't
 * start until you unlock your phone» note had to go). The keyboard is marked to start then too, so Android no longer
 * shows the note; until the unlock, the app's own storage is closed, so nothing that reads it may run.
 */
object DirectBoot {
    fun locked(context: Context): Boolean =
        context.getSystemService(UserManager::class.java)?.isUserUnlocked == false

    /**
     * The settings file [name]: the app's own when the phone is unlocked; before the first unlock the phone-protected
     * one (open then, empty at first), because Android throws from getSharedPreferences on the app's own storage.
     * Keep the result only for the work in hand: a view made while locked is made again after the unlock.
     */
    fun prefs(context: Context, name: String): SharedPreferences =
        (if (locked(context)) context.createDeviceProtectedStorageContext() else context).getSharedPreferences(name, Context.MODE_PRIVATE)

    /** Runs [block] now when the phone is unlocked, else once, right after the first unlock. */
    fun whenUnlocked(context: Context, block: () -> Unit) {
        if (!locked(context)) return block()
        val app = context.applicationContext
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                runCatching { app.unregisterReceiver(this) }
                // A throw here would take the keyboard down at the unlock: it is reported instead.
                runCatching(block).onFailure { Report.problem("unlock_work_failed", it.javaClass.simpleName, it) }
            }
        }, IntentFilter(Intent.ACTION_USER_UNLOCKED))
    }
}
