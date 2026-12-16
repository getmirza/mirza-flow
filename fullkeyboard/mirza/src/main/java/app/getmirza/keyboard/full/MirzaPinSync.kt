package app.getmirza.keyboard.full

import android.content.Context
import android.content.SharedPreferences
import app.getmirza.qalam.ApiException
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Monitoring
import app.getmirza.qalam.Prefs
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/**
 * How the pins on this phone and the pins on the account become one list (owner, 16 Dec 2026: pins come back after a
 * reinstall or on a new phone). Pure: no disk, no network.
 *
 * The same text with other spaces around it is one pin. [base] holds hashes of the pins of the last good sync (never
 * the texts): a pin in it that is gone here was deleted here, and one gone from the account was deleted on another
 * phone; both deletions win. With no base (a new phone, a reinstall) the result is the union. The order is this
 * phone's, then the account's other pins in the account's order. Then the caps apply, from the end.
 */
object MirzaPinMerge {
    const val MAX_CLIP = MirzaClipHistory.MAX_PINNED
    const val MAX_CLIP_CHARS = MirzaClipHistory.MAX_ITEM_CHARS
    /** UTF-8 bytes of all clipboard pins, so a request stays under the server's 64 KB. */
    const val MAX_CLIP_BYTES = 48 * 1024
    const val MAX_EMOJI = MirzaEmoji.MAX_PINNED
    const val MAX_EMOJI_CHARS = 32

    /** The account's copy. A list is null when the answer has none or one of the wrong kind: unknown, not empty. */
    data class Account(val clip: List<String>?, val emoji: List<String>?, val version: Int)

    /** Null when [raw] is not a JSON object: nothing is merged or sent then. Items that are not text are dropped. */
    fun parse(raw: String): Account? {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        fun list(key: String): List<String>? {
            val array = json.opt(key) as? JSONArray ?: return null
            return (0 until array.length()).mapNotNull { array.opt(it) as? String }
        }
        return Account(list("clip_pins"), list("emoji_pins"), json.optInt("version", 0).coerceAtLeast(0))
    }

    fun hash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.trim().toByteArray()).joinToString("") { "%02x".format(it) }

    fun mergeClip(local: List<String>, account: List<String>?, base: Set<String>) =
        merge(local, account, base, MAX_CLIP, MAX_CLIP_CHARS, MAX_CLIP_BYTES) { true }

    /** An emoji with a space in it would break the saved list (one space between emoji), so it is not kept. */
    fun mergeEmoji(local: List<String>, account: List<String>?, base: Set<String>) =
        merge(local, account, base, MAX_EMOJI, MAX_EMOJI_CHARS, Int.MAX_VALUE) { e -> e.none { it.isWhitespace() } }

    fun merge(
        local: List<String>,
        account: List<String>?,
        base: Set<String>,
        max: Int,
        maxChars: Int,
        maxBytes: Int,
        valid: (String) -> Boolean,
    ): List<String> {
        val here = local.map { it.trim() }.toSet()
        val there = account?.map { it.trim() }?.toSet()
        val kept = LinkedHashMap<String, String>()
        for (text in local + account.orEmpty()) {
            val key = text.trim()
            if (key.isEmpty() || text.length > maxChars || !valid(text) || key in kept) continue
            val synced = hash(key) in base
            if (synced && key !in here) continue
            if (synced && there != null && key !in there) continue
            kept[key] = text
        }
        var bytes = 0
        return kept.values.take(max).takeWhile { text ->
            bytes += text.toByteArray().size
            bytes <= maxBytes
        }
    }
}

/**
 * Keeps the clipboard pins and the emoji pins on the Mirza account (`/dictation/keyboard-sync`), so they come back
 * after a reinstall or on a new phone. Only for a signed-in person with «همگام‌سازی سنجاق‌ها با حساب» on; signed out,
 * nothing is sent. Never the clipboard history (only what was pinned), never pictures, never the voice print.
 *
 * Everything runs on one background thread, never on the typing path. A sync reads the account's copy, merges
 * ([MirzaPinMerge]), changes this phone if needed, and writes the account only if it differs, with the version it read
 * (409: read and merge once more). It runs when the keyboard starts and opens, at most once in [EVERY_MS], at once for
 * a new sign-in, and [DEBOUNCE_MS] after a pin or unpin. A failed sync is remembered on disk and tried again later.
 */
class MirzaPinSync(
    private val state: SharedPreferences,
    private val run: (Runnable) -> Unit,
    private val later: (Long, Runnable) -> Future<*>?,
    private val enabled: () -> Boolean,
    private val signedIn: () -> Boolean,
    private val account: () -> String,
    private val server: Server,
    private val local: Local,
    private val clock: () -> Long = System::currentTimeMillis,
    /** A failed sync: the reason only (a status code or an exception class), never a pin. */
    private val onError: (String) -> Unit = {},
) {
    interface Server {
        fun get(): String
        fun put(body: String): String
    }

    interface Local {
        /**
         * Null with the clipboard history off: the clipboard pins are left alone, here and on the account. Throws
         * [NotReady] while the history is still being read from disk.
         */
        fun clipPins(): List<String>?
        fun emojiPins(): List<String>
        fun setClipPins(texts: List<String>)
        fun setEmojiPins(emoji: List<String>)
    }

    private var pending: Future<*>? = null
    private var retries = 0

    /** When the keyboard starts or opens: a sync if it is due, or a sign-in or a change is waiting. */
    fun maybeSync() = run(Runnable { sync(force = false) })

    /** The switch turned on. */
    fun syncNow() = run(Runnable { sync(force = true) })

    /** A pin or unpin here: written to the account [DEBOUNCE_MS] after the last one. */
    fun changed() = run(Runnable {
        if (!enabled() || !signedIn()) return@Runnable
        state.edit().putBoolean(DIRTY, true).apply()
        pending?.cancel(false)
        pending = later(DEBOUNCE_MS, Runnable { sync(force = true) })
    })

    private fun sync(force: Boolean) {
        if (!enabled() || !signedIn()) return
        val who = account()
        var due = force || state.getBoolean(DIRTY, false) || clock() - state.getLong(LAST, 0) >= EVERY_MS
        if (who != state.getString(ACCOUNT, null)) {
            // Another account (or the first sign-in): what was synced before says nothing about this one.
            state.edit().remove(CLIP_BASE).remove(EMOJI_BASE).remove(LAST).putString(ACCOUNT, who).commit()
            due = true
        }
        if (!due) return
        for (attempt in 0..1) {
            val outcome = runCatching { once() }
            val error = outcome.exceptionOrNull() ?: return done()
            if (error is ApiException && error.code == 409 && attempt == 0) continue
            return failed(error)
        }
    }

    /** One read, merge and write. */
    private fun once() {
        val copy = MirzaPinMerge.parse(server.get()) ?: throw Unreadable()
        val clipHere = local.clipPins()
        val clip = clipHere?.let { MirzaPinMerge.mergeClip(it, copy.clip, base(CLIP_BASE)) }
        val emojiHere = local.emojiPins()
        val emoji = MirzaPinMerge.mergeEmoji(emojiHere, copy.emoji, base(EMOJI_BASE))
        if (clip != null && clip != clipHere) local.setClipPins(clip)
        if (emoji != emojiHere) local.setEmojiPins(emoji)
        val body = JSONObject().put("base_version", copy.version)
        if (clip != null && clip != copy.clip) body.put("clip_pins", JSONArray(clip))
        if (emoji != copy.emoji) body.put("emoji_pins", JSONArray(emoji))
        if (body.length() > 1) server.put(body.toString())
        state.edit().apply {
            if (clip != null) putStringSet(CLIP_BASE, clip.map(MirzaPinMerge::hash).toSet())
            putStringSet(EMOJI_BASE, emoji.map(MirzaPinMerge::hash).toSet())
        }.apply()
    }

    private fun done() {
        retries = 0
        state.edit().putLong(LAST, clock()).putBoolean(DIRTY, false).apply()
    }

    private fun failed(error: Throwable) {
        val code = (error as? ApiException)?.code
        if (error !is NotReady) onError(code?.toString() ?: error.javaClass.simpleName)
        // A refusal that will not change by itself (signed out, too large, invalid, an unreadable account copy): not
        // again until the next due time. Nothing is written over an account copy this phone cannot read.
        val final = error is Unreadable || (code != null && code in 400..499 && code != 408 && code != 409 && code != 429)
        if (final) {
            state.edit().putLong(LAST, clock()).putBoolean(DIRTY, false).apply()
            return
        }
        // Offline or the server is busy: kept on disk, tried again here (1, 2, 4… up to 30 minutes) and at next start.
        state.edit().putBoolean(DIRTY, true).apply()
        val wait = minOf(RETRY_MS shl minOf(retries, 5), MAX_RETRY_MS)
        retries++
        pending?.cancel(false)
        pending = later(wait, Runnable { sync(force = true) })
    }

    private fun base(key: String): Set<String> = state.getStringSet(key, null).orEmpty()

    /** The clipboard history is not read from disk yet: tried again in a minute, not reported. */
    class NotReady : IOException("not ready")
    private class Unreadable : IOException("unreadable")

    companion object {
        const val EVERY_MS = 6 * 60 * 60 * 1000L
        const val DEBOUNCE_MS = 3_000L
        const val RETRY_MS = 60_000L
        const val MAX_RETRY_MS = 30 * 60_000L
        const val STATE = "mirza_pin_sync"
        private const val ON = "on"
        private const val ACCOUNT = "account"
        private const val LAST = "last"
        private const val DIRTY = "dirty"
        private const val CLIP_BASE = "clip_base"
        private const val EMOJI_BASE = "emoji_base"

        @Volatile private var instance: MirzaPinSync? = null
        @Volatile private var lastClip: List<String>? = null

        /** The one made by [get], or null before the phone's storage is open (Direct Boot). */
        fun peek(): MirzaPinSync? = instance

        /** One per process; call on the main thread after the phone is unlocked (it listens to the clipboard store). */
        fun get(context: Context): MirzaPinSync = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app ->
                val prefs = Prefs(app)
                val api = MirzaApi(prefs)
                val store = MirzaClipStore.get(app)
                val emojiPrefs = app.getSharedPreferences("mirza_emoji", Context.MODE_PRIVATE)
                val io: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor {
                    Thread(it, "mirza-pin-sync").apply { priority = Thread.MIN_PRIORITY }
                }
                val sync = MirzaPinSync(
                    state = app.getSharedPreferences(STATE, Context.MODE_PRIVATE),
                    run = { io.execute(it) },
                    later = { ms, task -> io.schedule(task, ms, TimeUnit.MILLISECONDS) },
                    enabled = { isOn(app) },
                    signedIn = { api.auth.isSignedIn },
                    account = { prefs.userId },
                    server = object : Server {
                        override fun get() = api.keyboardSync()
                        override fun put(body: String) = api.putKeyboardSync(body)
                    },
                    local = object : Local {
                        override fun clipPins(): List<String>? = when {
                            !MirzaClipStore.isHistoryOn(app) -> null
                            !store.loaded -> throw NotReady()
                            else -> MirzaClipHistory.pinnedTexts(store.items)
                        }
                        override fun emojiPins() = emojiPrefs.getString(MirzaEmoji.PINNED, "").orEmpty().split(' ').filter { it.isNotEmpty() }
                        override fun setClipPins(texts: List<String>) {
                            lastClip = texts // the store's own change is not a pin made here
                            store.applyPins(texts)
                        }
                        override fun setEmojiPins(emoji: List<String>) =
                            emojiPrefs.edit().putString(MirzaEmoji.PINNED, emoji.joinToString(" ")).apply()
                    },
                    onError = { reason -> Monitoring.event("keyboard_pin_sync_failed", mapOf("reason" to reason)) },
                )
                // A pin or unpin in the clipboard page; the first notice after loading only records the pins.
                store.addListener {
                    if (!store.loaded) return@addListener
                    val now = MirzaClipHistory.pinnedTexts(store.items)
                    val before = lastClip
                    lastClip = now
                    if (before != null && before != now) sync.changed()
                }
                if (store.loaded) lastClip = MirzaClipHistory.pinnedTexts(store.items)
                sync
            }.also { instance = it }
        }

        /** The settings switch «همگام‌سازی سنجاق‌ها با حساب» (on by default). */
        fun isOn(context: Context) = context.getSharedPreferences(STATE, Context.MODE_PRIVATE).getBoolean(ON, true)

        fun setOn(context: Context, on: Boolean) {
            context.getSharedPreferences(STATE, Context.MODE_PRIVATE).edit().putBoolean(ON, on).apply()
            if (on) get(context).syncNow()
        }

        /** The clipboard history was switched off and cleared here: that is not a deletion of the account's pins. */
        fun forgetClipBase(context: Context) {
            context.getSharedPreferences(STATE, Context.MODE_PRIVATE).edit().remove(CLIP_BASE).apply()
            lastClip = null
        }
    }
}
