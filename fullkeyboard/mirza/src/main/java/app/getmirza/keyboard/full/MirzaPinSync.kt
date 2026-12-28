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
 * The same text with other spaces around it is one pin. [base] holds hashes of the pins last sent (never the texts):
 * a pin in it that is gone here was deleted here, and one gone from the account was deleted on another phone; both
 * deletions win. With no base (a new phone, a reinstall, a wiped account copy) the result is the union. The order is
 * this phone's, then the account's other pins in the account's order.
 *
 * The merge has no caps, so a sync never unpins anything here; only what is sent is capped ([sendClip], [sendEmoji]).
 */
object MirzaPinMerge {
    const val MAX_CLIP = MirzaClipHistory.MAX_PINNED
    const val MAX_CLIP_CHARS = MirzaClipHistory.MAX_ITEM_CHARS
    /** UTF-8 bytes of all clipboard pins sent, so a request stays under the server's 64 KB. */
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

    private fun clipOk(text: String) = text.length <= MAX_CLIP_CHARS
    /** An emoji with a space in it would break the saved list (one space between emoji), so it is not taken. */
    private fun emojiOk(e: String) = e.length <= MAX_EMOJI_CHARS && e.none { it.isWhitespace() }

    fun mergeClip(local: List<String>, account: List<String>?, base: Set<String>) = merge(local, account, base, ::clipOk)
    fun mergeEmoji(local: List<String>, account: List<String>?, base: Set<String>) = merge(local, account, base, ::emojiOk)

    /** What is sent of [merged]: the server's limits, from the end. */
    fun sendClip(merged: List<String>): List<String> {
        var bytes = 0
        return merged.filter(::clipOk).take(MAX_CLIP).takeWhile { text ->
            bytes += text.toByteArray().size
            bytes <= MAX_CLIP_BYTES
        }
    }

    fun sendEmoji(merged: List<String>): List<String> = merged.filter(::emojiOk).take(MAX_EMOJI)

    /** Every pin here stays (unless deleted on another phone); the account's pins come in when [valid]. */
    fun merge(local: List<String>, account: List<String>?, base: Set<String>, valid: (String) -> Boolean): List<String> {
        val here = local.map { it.trim() }.toSet()
        val there = account?.map { it.trim() }?.toSet()
        val kept = LinkedHashMap<String, String>()
        for (text in local) {
            val key = text.trim()
            if (key.isEmpty() || key in kept) continue
            if (hash(key) in base && there != null && key !in there) continue
            kept[key] = text
        }
        for (text in account.orEmpty()) {
            val key = text.trim()
            if (key.isEmpty() || key in kept || !valid(text)) continue
            if (hash(key) in base && key !in here) continue
            kept[key] = text
        }
        return kept.values.toList()
    }
}

/**
 * Keeps pins on the Mirza account (`/dictation/keyboard-sync`), so they come back after a reinstall or on a new phone.
 * Two switches, both on by default (owner, 16 Dec 2026: «وقتی می‌گم سینک کن بشه باید بشه»): emoji and clipboard pins. Signed
 * out, or both off, nothing is sent. Never the clipboard history (only what was pinned), pictures or the voice print.
 *
 * Everything runs on one background thread, never on the typing path. A sync reads the account's copy, merges
 * ([MirzaPinMerge]), changes this phone if needed, and writes the account only if what it sends differs, with the
 * version it read (409: read and merge once more). It runs when the keyboard starts and opens, at most once in
 * [EVERY_MS], at once for a new sign-in, and [DEBOUNCE_MS] after a pin or unpin. A failed sync is remembered on disk
 * and tried again later. An account copy with a lower version than last seen was wiped or lost: both bases are
 * forgotten, so this phone's pins are offered again instead of being taken as deleted.
 */
class MirzaPinSync(
    private val state: SharedPreferences,
    private val run: (Runnable) -> Unit,
    private val later: (Long, Runnable) -> Future<*>?,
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
        fun delete()
    }

    interface Local {
        /**
         * Null with the clipboard switch or the history off: the clipboard pins are left alone, here and on the
         * account. Throws [NotReady] while the history is still being read from disk.
         */
        fun clipPins(): List<String>?
        /** Null with the emoji switch off. */
        fun emojiPins(): List<String>?
        fun setClipPins(texts: List<String>)
        fun setEmojiPins(emoji: List<String>)
    }

    private var pending: Future<*>? = null
    private var retries = 0

    private fun enabled() = app.getmirza.qalam.RemoteFlags.on(app.getmirza.qalam.RemoteFlags.CLIPBOARD_SYNC) &&
        (state.getBoolean(CLIP_ON, true) || state.getBoolean(EMOJI_ON, true))

    /** When the keyboard starts or opens: a sync if it is due, or a sign-in or a change is waiting. */
    fun maybeSync() = run(Runnable { sync(force = false) })

    /** A switch turned on. */
    fun syncNow() = run(Runnable { sync(force = true) })

    /** A pin or unpin here: written to the account [DEBOUNCE_MS] after the last one. */
    fun changed() = run(Runnable {
        if (!enabled() || !signedIn()) return@Runnable
        state.edit().putBoolean(DIRTY, true).apply()
        pending?.cancel(false)
        pending = later(DEBOUNCE_MS, Runnable { sync(force = true) })
    })

    /**
     * «پاک کردن از حساب»: both switches off (so nothing is sent again), then the pins are removed from the account.
     * [done] gets true when removed, false when it failed, null when signed out (nothing to remove).
     */
    fun forgetAccount(done: (Boolean?) -> Unit) {
        state.edit().putBoolean(CLIP_ON, false).putBoolean(EMOJI_ON, false).commit()
        run(Runnable {
            pending?.cancel(false)
            if (!signedIn()) return@Runnable done(null)
            val ok = runCatching { server.delete() }.onFailure { onError((it as? ApiException)?.code?.toString() ?: it.javaClass.simpleName) }.isSuccess
            if (ok) state.edit().remove(CLIP_BASE).remove(EMOJI_BASE).remove(SEEN_VERSION).putBoolean(DIRTY, false).apply()
            done(ok)
        })
    }

    private fun sync(force: Boolean) {
        if (!enabled() || !signedIn()) return
        val who = account()
        if (who.isBlank()) return
        var due = force || state.getBoolean(DIRTY, false) || clock() - state.getLong(LAST, 0) >= EVERY_MS
        val before = state.getString(ACCOUNT, null)
        if (who != before) {
            // Another account (or the first sign-in): what was synced before says nothing about this one, and this
            // account has not chosen to keep clipboard text.
            state.edit().remove(CLIP_BASE).remove(EMOJI_BASE).remove(LAST).remove(SEEN_VERSION).putString(ACCOUNT, who).apply {
                if (before != null) putBoolean(CLIP_ON, false)
            }.commit()
            due = true
        }
        if (!due || !enabled()) return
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
        if (copy.version < state.getInt(SEEN_VERSION, 0)) state.edit().remove(CLIP_BASE).remove(EMOJI_BASE).commit()
        val clipHere = local.clipPins()
        val clip = clipHere?.let { MirzaPinMerge.mergeClip(it, copy.clip, base(CLIP_BASE)) }
        val emojiHere = local.emojiPins()
        val emoji = emojiHere?.let { MirzaPinMerge.mergeEmoji(it, copy.emoji, base(EMOJI_BASE)) }
        if (clip != null && clip != clipHere) local.setClipPins(clip)
        if (emoji != null && emoji != emojiHere) local.setEmojiPins(emoji)
        val clipSent = clip?.let(MirzaPinMerge::sendClip)
        val emojiSent = emoji?.let(MirzaPinMerge::sendEmoji)
        val body = JSONObject().put("base_version", copy.version)
        if (clipSent != null && clipSent != copy.clip) body.put("clip_pins", JSONArray(clipSent))
        if (emojiSent != null && emojiSent != copy.emoji) body.put("emoji_pins", JSONArray(emojiSent))
        val version = if (body.length() > 1) MirzaPinMerge.parse(server.put(body.toString()))?.version ?: (copy.version + 1) else copy.version
        state.edit().apply {
            if (clipSent != null) putStringSet(CLIP_BASE, clipSent.map(MirzaPinMerge::hash).toSet())
            if (emojiSent != null) putStringSet(EMOJI_BASE, emojiSent.map(MirzaPinMerge::hash).toSet())
            putInt(SEEN_VERSION, version)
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
        internal const val CLIP_ON = "clip_on"
        internal const val EMOJI_ON = "emoji_on"
        private const val SEEN_VERSION = "seen_version"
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
                    signedIn = { api.auth.isSignedIn },
                    account = { prefs.userId },
                    server = object : Server {
                        override fun get() = api.keyboardSync()
                        override fun put(body: String) = api.putKeyboardSync(body)
                        override fun delete() = api.deleteKeyboardSync()
                    },
                    local = object : Local {
                        override fun clipPins(): List<String>? = when {
                            !isClipOn(app) || !MirzaClipStore.isHistoryOn(app) -> null
                            !store.loaded -> throw NotReady()
                            else -> MirzaClipHistory.pinnedTexts(store.items)
                        }
                        override fun emojiPins() = if (!isEmojiOn(app)) null else emojiPrefs.getString(MirzaEmoji.PINNED, "").orEmpty().split(' ').filter { it.isNotEmpty() }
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

        private fun prefs(context: Context) = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)

        /** «همگام‌سازی سنجاق‌های کلیپ‌بورد با حساب»: on by default (owner, 16 Dec), and off after a switch of account. */
        fun isClipOn(context: Context) = prefs(context).getBoolean(CLIP_ON, true)
        /** «همگام‌سازی سنجاق‌های ایموجی با حساب»: on by default. */
        fun isEmojiOn(context: Context) = prefs(context).getBoolean(EMOJI_ON, true)

        fun setClipOn(context: Context, on: Boolean) = set(context, CLIP_ON, on)
        fun setEmojiOn(context: Context, on: Boolean) = set(context, EMOJI_ON, on)

        private fun set(context: Context, key: String, on: Boolean) {
            prefs(context).edit().putBoolean(key, on).commit()
            if (on) get(context).syncNow()
        }

        /** The clipboard history was switched off and cleared here: that is not a deletion of the account's pins. */
        fun forgetClipBase(context: Context) {
            context.getSharedPreferences(STATE, Context.MODE_PRIVATE).edit().remove(CLIP_BASE).apply()
            lastClip = null
        }
    }
}
