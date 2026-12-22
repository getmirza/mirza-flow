package app.getmirza.keyboard.full

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import app.getmirza.qalam.AccountSettingsOffer
import app.getmirza.qalam.ApiException
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import app.getmirza.qalam.RemoteFlags
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * The keyboard's settings as the account keeps them (`settings` of `/dictation/keyboard-sync`): a switch, a number, a
 * choice's name or a list of names under a short name. Never free text. Pure: no disk, no network.
 */
object MirzaAccountSettings {
    const val MAX = 64
    const val MAX_TEXT = 64

    /**
     * The account's copy. [settings] is null when the account keeps none. [known] is false when the answer has no
     * `settings` at all: a server from before this feature, which would drop what is sent.
     */
    data class Copy(val settings: Map<String, Any>?, val known: Boolean, val version: Int)

    /** Null when [raw] is not a JSON object. A value of a kind the keyboard does not keep is dropped. */
    fun parse(raw: String): Copy? {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val settings = (json.opt("settings") as? JSONObject)?.let(::values)?.takeIf { it.isNotEmpty() }
        return Copy(settings, json.has("settings"), json.optInt("version", 0).coerceAtLeast(0))
    }

    private fun values(json: JSONObject): Map<String, Any> = buildMap {
        for (key in json.keys()) {
            when (val value = json.opt(key)) {
                is Boolean, is Int -> put(key, value)
                is String -> if (value.length <= MAX_TEXT) put(key, value)
                is JSONArray -> put(key, (0 until value.length()).mapNotNull { (value.opt(it) as? String)?.takeIf { s -> s.length <= MAX_TEXT } })
            }
        }
    }

    private fun json(settings: Map<String, Any>) = JSONObject().apply {
        for ((key, value) in settings.toSortedMap()) put(key, if (value is List<*>) JSONArray(value) else value)
    }

    /** What is sent: the settings and nothing else (no pins, no voice print). */
    fun body(settings: Map<String, Any>): String = JSONObject().put("settings", json(settings)).toString()

    /** The settings as one line of text, for this phone's own note of what was last in step with the account. */
    fun write(settings: Map<String, Any>): String = json(settings).toString()

    fun read(text: String?): Map<String, Any>? = text?.let { runCatching { values(JSONObject(it)) }.getOrNull() }
}

/**
 * Keeps the keyboard's settings on the Mirza account (owner, 22 Dec 2026: «همه‌ی تنظیمات کیبورد روی حساب کاربر باشد»), with
 * the route the pins use ([MirzaPinSync], `/dictation/keyboard-sync`).
 *
 * The account's copy comes to this phone only when the person chooses it ([use]): the first run offers it, chosen by
 * default, in place of the setup questions ([available]); later the settings page has a row for it. It is never
 * applied by itself, so an install that has its own settings is not overwritten. A setting the person changes here is
 * saved to the account [DEBOUNCE_MS] later, all settings in one write and the last phone to change one wins; an
 * account that keeps none takes this phone's at the first start. Signed out, nothing is read or sent.
 *
 * What is kept is [MirzaSettingsSnapshot]: layout, sizes, switches, languages. The network is on one background
 * thread, never on the typing path; the settings themselves are read and set on the main thread ([main]). Every
 * failure is counted ([FAILED]: the step and a status code or exception class) and none stops the setup or typing.
 */
class MirzaSettingsSync(
    private val state: SharedPreferences,
    private val run: (Runnable) -> Unit,
    private val main: (Runnable) -> Unit,
    private val later: (Long, Runnable) -> Future<*>?,
    private val signedIn: () -> Boolean,
    private val account: () -> String,
    private val server: MirzaPinSync.Server,
    private val local: Local,
    private val clock: () -> Long = System::currentTimeMillis,
    /** A usage event: counts, places and reasons only, never a setting's value. */
    private val onEvent: (String, Map<String, Any?>) -> Unit = { _, _ -> },
) {
    interface Local {
        /** This phone's settings now. Main thread. */
        fun read(): Map<String, Any>
        /** Sets what [settings] holds that this version knows and that differs; how many it changed. Main thread. */
        fun apply(settings: Map<String, Any>): Int
    }

    enum class Result { APPLIED, NONE, FAILED }

    private var pending: Future<*>? = null
    private var retries = 0
    /** The account's copy as last read, whose it is and when: the offer and its use are one read. */
    private var cache: Triple<String, MirzaAccountSettings.Copy, Long>? = null

    private fun enabled() = RemoteFlags.on(RemoteFlags.SETTINGS_SYNC) && signedIn()

    /** At the app's start, and [DEBOUNCE_MS] after a change: saves what the person changed here. */
    fun maybeSync() = main(Runnable {
        if (!enabled()) return@Runnable
        val snapshot = runCatching { local.read() }.getOrElse { e -> return@Runnable run(Runnable { failed("snapshot", e) }) }
        run(Runnable { sync(snapshot) })
    })

    /** A setting may have changed here: looked at [DEBOUNCE_MS] after the last one. */
    fun changed() = run(Runnable {
        if (!enabled()) return@Runnable
        pending?.cancel(false)
        pending = later(DEBOUNCE_MS, Runnable { maybeSync() })
    })

    /** A sign-in: the account's copy is read now, so the first run's offer does not wait for it. Failures are silent here. */
    fun prefetch() = run(Runnable { if (enabled()) runCatching { copy(who() ?: return@Runnable) } })

    /**
     * Whether the account has settings to offer. False signed out, once the person answered the offer on this
     * install, when the account keeps none, and when it could not be read (counted; the setup goes on without it).
     * [done] says whether the answer was still wanted (the first run did not go on without it): only then is an
     * offer counted as made.
     */
    fun available(where: String, done: (Boolean) -> Boolean) = run(Runnable {
        val who = who()
        if (!enabled() || who == null || state.getBoolean(ANSWERED, false)) return@Runnable main(Runnable { done(false) })
        val copy = runCatching { copy(who) }.getOrElse {
            failed("read", it)
            return@Runnable main(Runnable { done(false) })
        }
        val has = copy.settings != null
        main(Runnable { if (done(has) && has) run(Runnable { onEvent(OFFERED, mapOf("where" to where)) }) })
    })

    /** «استفاده از تنظیمات حسابم»: the account's settings are set on this phone. The account is not written. */
    fun use(where: String, done: (Result) -> Unit) = run(Runnable {
        val who = who()
        if (!enabled() || who == null) return@Runnable main(Runnable { done(Result.FAILED) })
        val settings = runCatching { copy(who) }.getOrElse {
            failed("read", it)
            return@Runnable main(Runnable { done(Result.FAILED) })
        }.settings ?: return@Runnable main(Runnable { done(Result.NONE) })
        main(Runnable {
            val outcome = runCatching { local.apply(settings) to local.read() }
            run(Runnable {
                outcome.onFailure { failed("apply", it) }.onSuccess { (changed, now) ->
                    // What this phone has now is in step with the account: only a later change is saved.
                    state.edit().putString(BASE, MirzaAccountSettings.write(now)).putBoolean(DIRTY, false).putBoolean(ANSWERED, true).commit()
                    onEvent(APPLIED, mapOf("where" to where, "n" to changed))
                }
            })
            done(if (outcome.isSuccess) Result.APPLIED else Result.FAILED)
        })
    })

    /** «تنظیم از نو»: the account's copy is left; what the person sets up here is saved over it. */
    fun fresh(where: String) = run(Runnable {
        who() ?: return@Runnable
        state.edit().putBoolean(ANSWERED, true).putBoolean(DIRTY, true).commit()
        onEvent(DECLINED, mapOf("where" to where))
    })

    /** The signed-in account, or null. Another account than last time: what was in step with that one is forgotten. */
    private fun who(): String? {
        val who = account().takeIf { it.isNotBlank() } ?: return null
        if (who != state.getString(ACCOUNT, null)) {
            state.edit().clear().putString(ACCOUNT, who).commit()
            cache = null
            retries = 0
        }
        return who
    }

    private fun copy(who: String): MirzaAccountSettings.Copy {
        cache?.let { (whose, copy, at) -> if (whose == who && clock() - at in 0 until CACHE_MS) return copy }
        return read(who)
    }

    private fun read(who: String): MirzaAccountSettings.Copy {
        val copy = MirzaAccountSettings.parse(server.get()) ?: throw Unreadable()
        cache = Triple(who, copy, clock())
        return copy
    }

    private fun sync(snapshot: Map<String, Any>) {
        val who = who() ?: return
        val base = MirzaAccountSettings.read(state.getString(BASE, null))
        val dirty = state.getBoolean(DIRTY, false)
        // A setting this version added is not a change by the person: only a value that differs from the last one in step.
        val changed = base == null || base.any { (key, value) -> key in snapshot && snapshot[key] != value }
        if (!changed && !dirty) return
        if (clock() < state.getLong(NOT_BEFORE, 0)) return
        try {
            val copy = read(who)
            if (!copy.known) throw Unsupported()
            // The first time this install meets an account that already keeps settings: neither side is written.
            if (base == null && !dirty && copy.settings != null) return inStep(snapshot)
            // Only what was changed here goes up: another phone's newer values are not undone by this one's old ones.
            // The whole set goes only when there is nothing to compare with, or the account keeps nothing yet.
            val mine = if (base == null || copy.settings == null) snapshot else snapshot.filter { (key, value) -> base[key] != value }
            val merged = copy.settings.orEmpty() + mine
            if (merged != copy.settings) {
                val answer = MirzaAccountSettings.parse(server.put(MirzaAccountSettings.body(merged)))
                if (answer?.settings == null) throw Unsupported()
                cache = Triple(who, answer, clock())
                onEvent(SAVED, mapOf("n" to snapshot.size, "first" to (copy.settings == null)))
            }
            inStep(snapshot)
        } catch (e: Exception) {
            failed("save", e)
            val code = (e as? ApiException)?.code
            // A refusal that will not change by itself: not again before the next due time.
            if (e is Unsupported || e is Unreadable || (code != null && code in 400..499 && code != 408 && code != 429)) {
                state.edit().putLong(NOT_BEFORE, clock() + EVERY_MS).apply()
                return
            }
            // Offline or the server is busy: kept on disk, tried again here (1, 2, 4… up to 30 minutes) and at the next start.
            state.edit().putBoolean(DIRTY, true).apply()
            val wait = minOf(RETRY_MS shl minOf(retries, 5), MAX_RETRY_MS)
            retries++
            pending?.cancel(false)
            pending = later(wait, Runnable { maybeSync() })
        }
    }

    private fun inStep(snapshot: Map<String, Any>) {
        retries = 0
        state.edit().putString(BASE, MirzaAccountSettings.write(snapshot)).putBoolean(DIRTY, false).remove(NOT_BEFORE).apply()
    }

    private fun failed(op: String, error: Throwable) {
        val reason = when (error) {
            is ApiException -> error.code.toString()
            is Unsupported -> "unsupported"
            else -> error.javaClass.simpleName
        }
        onEvent(FAILED, mapOf("op" to op, "reason" to reason))
    }

    private class Unreadable : IOException("unreadable")
    /** The server does not keep settings yet. */
    private class Unsupported : IOException("unsupported")

    companion object {
        const val EVERY_MS = 6 * 60 * 60 * 1000L
        const val DEBOUNCE_MS = 3_000L
        const val RETRY_MS = 60_000L
        const val MAX_RETRY_MS = 30 * 60_000L
        const val CACHE_MS = 10 * 60_000L
        /** The first run waits this long for the account's answer, then goes on to its questions. */
        const val OFFER_WAIT_MS = 4_000L
        const val STATE = "mirza_settings_sync"
        private const val ACCOUNT = "account"
        private const val BASE = "base"
        private const val DIRTY = "dirty"
        private const val ANSWERED = "answered"
        private const val NOT_BEFORE = "not_before"

        /** The usage events (content-free): the offer shown, taken, declined; a save; a failure (step, reason). */
        const val OFFERED = "keyboard_settings_offered"
        const val APPLIED = "keyboard_settings_applied"
        const val DECLINED = "keyboard_settings_declined"
        const val SAVED = "keyboard_settings_saved"
        const val FAILED = "keyboard_settings_failed"

        @Volatile private var instance: MirzaSettingsSync? = null
        /** Kept here: Android holds preference listeners weakly. */
        private var listeners: List<SharedPreferences.OnSharedPreferenceChangeListener> = emptyList()

        fun peek(): MirzaSettingsSync? = instance

        /** One per process; call on the main thread after the phone is unlocked (it listens to the settings' storage). */
        fun get(context: Context): MirzaSettingsSync = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                val prefs = Prefs(app)
                val api = MirzaApi(prefs)
                val handler = Handler(Looper.getMainLooper())
                val io: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor {
                    Thread(it, "mirza-settings-sync").apply { priority = Thread.MIN_PRIORITY }
                }
                val sync = MirzaSettingsSync(
                    state = app.getSharedPreferences(STATE, Context.MODE_PRIVATE),
                    run = { io.execute(it) },
                    main = { handler.post(it) },
                    later = { ms, task -> io.schedule(task, ms, TimeUnit.MILLISECONDS) },
                    signedIn = { api.auth.isSignedIn },
                    account = { prefs.userId },
                    server = object : MirzaPinSync.Server {
                        override fun get() = api.keyboardSync()
                        override fun put(body: String) = api.putKeyboardSync(body)
                        override fun delete() = Unit // the settings are never deleted through the pins' route
                    },
                    local = object : Local {
                        override fun read() = MirzaSettingsSnapshot.read(app)
                        override fun apply(settings: Map<String, Any>) = MirzaSettingsSnapshot.apply(app, settings)
                    },
                    onEvent = { name, props -> Monitoring.event(name, props) },
                )
                // Any setting written, by any page: looked at a few seconds later, off the main thread's hot paths.
                listeners = MirzaSettingsSnapshot.listen(app) { sync.changed() }
                sync
            }.also { instance = it }
        }
    }
}

/** The first run's «تنظیمات حسابم» offer, for the shared onboarding screen ([app.getmirza.qalam.OnboardingScreen]). */
object MirzaAccountSettingsOffer : AccountSettingsOffer {
    private const val WHERE = "onboarding"
    private val handler = Handler(Looper.getMainLooper())

    override fun prefetch(activity: Activity) = MirzaSettingsSync.get(activity).prefetch().let { }

    override fun available(activity: Activity, done: (Boolean) -> Unit) {
        // One answer, in time: a slow network must not hold the first run.
        var answered = false
        val once = { has: Boolean -> (!answered).also { first -> if (first) { answered = true; done(has) } } }
        val timeout = Runnable {
            if (once(false)) Monitoring.event(MirzaSettingsSync.FAILED, mapOf("op" to "read", "reason" to "timeout"))
        }
        handler.postDelayed(timeout, MirzaSettingsSync.OFFER_WAIT_MS)
        MirzaSettingsSync.get(activity).available(WHERE) { has ->
            handler.removeCallbacks(timeout)
            once(has)
        }
    }

    override fun use(activity: Activity, done: (Boolean) -> Unit) {
        val app = activity.applicationContext
        MirzaSettingsSync.get(app).use(WHERE) { result ->
            val ok = result == MirzaSettingsSync.Result.APPLIED
            // The layout question is answered by the account's settings: the first run does not ask it.
            if (ok && MirzaPreviousKeyboard.choice(app) == null) MirzaPreviousKeyboard.answer(app, MirzaPreviousKeyboard.Origin.OTHER)
            done(ok)
        }
    }

    override fun fresh(activity: Activity) = MirzaSettingsSync.get(activity).fresh(WHERE).let { }
}
