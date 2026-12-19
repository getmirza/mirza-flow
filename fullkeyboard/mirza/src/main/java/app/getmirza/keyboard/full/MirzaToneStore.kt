package app.getmirza.keyboard.full

import android.content.Context
import android.content.SharedPreferences
import androidx.core.os.UserManagerCompat
import app.getmirza.qalam.DirectBoot

/**
 * «لحن‌یاد» on the phone (K3; spec ص۹): the switch (off until the person turns it on), a switch for each app, and
 * the counts of each app ([MirzaTone.Counts]), saved in the app's own storage and nowhere else. The person can see
 * them ([apps]), switch them off and delete them; switching off deletes. At most [MAX_APPS] apps: the one not typed
 * in for the longest goes first. Everything is read from memory; the keyboard never waits for the disk here.
 */
object MirzaToneStore {
    const val MAX_APPS = 30
    private const val FILE = "mirza_tone"
    private const val ON = "on"
    private const val APP = "app:" // app:<package> = "<day>;<counts>"
    private const val OFF = "off:" // off:<package> = true: the person switched this app off

    private class Entry(var day: Int, val counts: MirzaTone.Counts)

    /** One app on the settings page: its counts in plain Persian (null: not enough typing yet), and its switch. */
    data class App(val packageName: String, val summary: String?, val on: Boolean)

    /** On unless the person turned it off; off until the setting can be read after a restart. */
    @Volatile var on = false
        private set

    private val apps = HashMap<String, Entry>()
    /** Replaced whole on each change, never changed in place: a key reads it without waiting ([countsIn]). */
    @Volatile private var off: Set<String> = emptySet()

    /** The day number of now; a test moves it. */
    @Volatile var today: () -> Int = { (System.currentTimeMillis() / 86_400_000L).toInt() }

    private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Reads the switches and the counts now, or right after the first unlock when the phone is still locked. */
    fun load(context: Context) {
        val app = context.applicationContext
        DirectBoot.whenUnlocked(app) { read(app) }
    }

    @Synchronized private fun read(context: Context) {
        apps.clear()
        val all = prefs(context).all
        off = all.keys.filter { it.startsWith(OFF) }.map { it.removePrefix(OFF) }.toSet()
        for ((key, value) in all) {
            if (!key.startsWith(APP) || value !is String) continue
            val day = value.substringBefore(';').toIntOrNull() ?: continue
            val counts = MirzaTone.Counts.decode(value.substringAfter(';')) ?: continue
            apps[key.removePrefix(APP)] = Entry(day, counts)
        }
        // On unless the person turned it off (owner, 19 Dec 2026: «لحن‌یاد» is on by default); a stored choice wins.
        on = (all[ON] as? Boolean) ?: true
    }

    /** The person's switch. Off deletes every count and the names of the apps the person switched off. */
    @Synchronized fun setOn(context: Context, value: Boolean) {
        on = value
        if (value) prefs(context).edit().putBoolean(ON, true).apply() else forget(context)
    }

    /** «پاک کردن همه»: every count goes, and the names of the apps the person switched off; «لحن‌یاد» stays as it is. */
    @Synchronized fun clear(context: Context) = forget(context)

    /** Nothing is left but the switch: no count and no app's name, in memory or on disk. */
    private fun forget(context: Context) {
        apps.clear()
        off = emptySet()
        prefs(context).edit().clear().putBoolean(ON, on).apply()
    }

    /** A key asks: is typing counted in [packageName]? No lock and no disk: two reads. */
    fun countsIn(packageName: String): Boolean = on && packageName !in off

    /** The switch of one app. Off deletes its counts and nothing is counted there again. */
    @Synchronized fun setAppOn(context: Context, packageName: String, value: Boolean) {
        off = if (value) off - packageName else off + packageName
        if (!value) apps -= packageName
        prefs(context).edit().apply {
            if (value) remove(OFF + packageName) else putBoolean(OFF + packageName, true).remove(APP + packageName)
        }.apply()
    }

    /**
     * [typed] is what the keys wrote in [packageName] while the keyboard was open: it becomes counts, and the text is
     * not kept. Called when the keyboard closes or the field changes, never on a key.
     */
    @Synchronized fun learn(context: Context, packageName: String, typed: String) {
        if (!on || typed.isBlank() || packageName.isBlank() || packageName in off) return
        if (!UserManagerCompat.isUserUnlocked(context)) return
        val more = MirzaTone.count(typed)
        if (more.values().all { it == 0 }) return
        val now = today()
        val edit = prefs(context).edit()
        if (packageName !in apps && apps.size >= MAX_APPS) {
            apps.minByOrNull { it.value.day }?.key?.let { oldest ->
                apps -= oldest
                edit.remove(APP + oldest)
            }
        }
        val entry = apps.getOrPut(packageName) { Entry(now, MirzaTone.Counts()) }
        fade(entry, now)
        entry.counts.add(more)
        entry.day = now
        edit.putString(APP + packageName, "${entry.day};${entry.counts.encode()}").apply()
    }

    /** Counts not added to for whole periods of [MirzaTone.HALF_LIFE_DAYS] fade by those periods. */
    private fun fade(entry: Entry, now: Int) {
        val days = (now - entry.day) / MirzaTone.HALF_LIFE_DAYS * MirzaTone.HALF_LIFE_DAYS
        if (days <= 0) return
        entry.counts.age(days)
        entry.day += days
    }

    /** The `tone_profile` of [packageName] for «مثل خودم»; null: off, switched off there, or not enough typing. */
    @Synchronized fun profile(packageName: String): String? {
        if (!on || packageName in off) return null
        val entry = apps[packageName] ?: return null
        fade(entry, today())
        return entry.counts.profile()
    }

    /** What the settings page shows: every app with counts or with its switch off, by name of package. */
    @Synchronized fun apps(): List<App> {
        val now = today()
        val counted = apps.map { (name, entry) ->
            fade(entry, now)
            App(name, entry.counts.summary(), true)
        }
        return (counted + off.map { App(it, null, false) }).sortedBy { it.packageName }
    }

    @Synchronized fun resetForTests() {
        on = false
        apps.clear()
        off = emptySet()
        today = { (System.currentTimeMillis() / 86_400_000L).toInt() }
    }
}
