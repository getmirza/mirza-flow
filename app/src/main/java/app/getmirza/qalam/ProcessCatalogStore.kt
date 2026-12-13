package app.getmirza.qalam

import android.content.Context

/**
 * Keeps [ProcessCatalog] on the phone: the saved list is there at once (also offline), and the server's newer
 * one replaces it when it arrives.
 */
object ProcessCatalogStore {
    private const val EVERY_MS = 60 * 60 * 1000L
    @Volatile private var askedAt = 0L

    fun start(context: Context) {
        ProcessCatalog.load(prefs(context).getString("actions", null))
        refresh(context)
    }

    /** Asks the server again, at most once an hour. Returns at once. */
    fun refresh(context: Context) {
        val now = System.currentTimeMillis()
        if (now - askedAt < EVERY_MS) return
        askedAt = now
        val app = context.applicationContext
        Thread({
            val list = MirzaApi(Prefs(app)).fetchAppConfig()?.optJSONArray("process_actions")?.toString()
            if (list == null) askedAt = 0 // no answer: ask again at the next chance
            else if (ProcessCatalog.load(list)) prefs(app).edit().putString("actions", list).apply()
        }, "mirza-actions").start()
    }

    private fun prefs(context: Context) = context.getSharedPreferences("process_actions", Context.MODE_PRIVATE)
}
