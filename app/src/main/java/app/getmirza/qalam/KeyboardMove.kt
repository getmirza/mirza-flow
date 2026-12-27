package app.getmirza.qalam

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * The keyboard and the floating bubble left Qalam (owner, 24 Nov): they live only in the keyboard app. Who had them
 * here gets one notice in the library that leads to that app, until they close it.
 *
 * Qalam's old first run could not end without the Mirza keyboard turned on, so everyone who finished it had the
 * keyboard. The answer is fixed the first time this version starts: a new install starts with its first run still
 * ahead, so it never sees the notice.
 */
object KeyboardMove {
    const val NONE = "none"
    const val SHOW = "show"
    const val CLOSED = "closed"

    const val KEYBOARD_PACKAGE = "app.getmirza.keyboard"
    /** The only download for now (keyboard session, 24 Nov: no public or store link yet). One place to change. */
    const val DOWNLOAD_URL = "https://getmirza.ir/app/beta/keyboard/mirza-keyboard.apk"

    private const val FILE = "qalam_keyboard_move"
    private const val KEY = "notice"

    /** What to do with the notice, from what is stored (null: this version's first start) and the first run. */
    fun onStart(stored: String?, firstRunDone: Boolean): String = stored ?: if (firstRunDone) SHOW else NONE

    /** Fixes the answer on the first start, turns the bubble's setting off, and says whether the notice shows. */
    fun showNotice(context: Context, prefs: Prefs): Boolean {
        val store = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val stored = store.getString(KEY, null)
        val state = onStart(stored, prefs.onboardingCompleted)
        if (stored == null) {
            store.edit().putString(KEY, state).apply()
            // The bubble's service is no longer in this app; nothing should try to start it.
            prefs.bubbleEnabled = false
            Monitoring.event("keyboard_move_notice", mapOf("state" to state))
        }
        return state == SHOW
    }

    fun close(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, CLOSED).apply()
        Monitoring.event("keyboard_move_notice_closed")
    }

    /** The keyboard app when it is on the phone, otherwise its download. */
    fun open(context: Context) {
        val app = context.packageManager.getLaunchIntentForPackage(KEYBOARD_PACKAGE)
        Monitoring.event("keyboard_move_notice_tapped", mapOf("installed" to (app != null)))
        val intent = app ?: Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD_URL))
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { Snack.show(context, tr("باز نشد؛ از سایت میرزا برنامه‌ی کیبرد را بگیرید", "Couldn't open it; get the keyboard app from Mirza's site")) }
    }
}
