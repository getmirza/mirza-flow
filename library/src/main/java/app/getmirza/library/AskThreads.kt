package app.getmirza.library

import app.getmirza.qalam.ApiException
import app.getmirza.qalam.MirzaApi
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

/**
 * «بپرس» conversations, kept like a messenger keeps chats (owner, 27 Nov): many per library, all kept in the account,
 * and the phone's copy is what the page shows, so it opens at once and works without internet. A question asked
 * offline waits on the phone ([StoredMessage.State.PENDING]) and is asked when the account can be reached. Renames
 * and deletes wait the same way ([AskThread.dirty]). Older messages of a conversation come from the account a page at
 * a time, when the user scrolls up ([AskSync.loadOlder]).
 *
 * This file holds the rules; [AskDb] keeps them on the phone and [AccountAskServer] talks to the account.
 */
data class AskThread(
    /** Made on the phone; the account keeps the same id. */
    val ref: String,
    /** The library asked; null = every file of the account. */
    val libraryId: String?,
    val title: String,
    val updatedMs: Long,
    val messageCount: Int = 0,
    val deleted: Boolean = false,
    /** Changed here (made, renamed, deleted) and not yet told to the account. */
    val dirty: Boolean = false,
)

data class StoredMessage(val threadRef: String, val ref: String, val message: AskMessage, val atMs: Long, val state: State) {
    enum class State {
        /** The account has it. */
        SENT,
        /** A question waiting to be asked (no internet yet). */
        PENDING,
        /** Made before conversations were kept in the account: still to be sent there. */
        LOCAL,
        /** A question the account refused (no credit…), with its red reason under it: kept on this phone only. */
        FAILED,
    }
}

/** The phone's copy. Every call is short (a local database). */
interface AskStore {
    /** Not deleted, newest first; [libraryId] null = every library. */
    fun threads(libraryId: String?): List<AskThread>
    fun thread(ref: String): AskThread?
    fun putThread(thread: AskThread)
    /** Oldest first. */
    fun messages(threadRef: String): List<StoredMessage>
    fun putMessage(message: StoredMessage)
    fun removeMessage(ref: String)
    fun removeThread(ref: String)
    fun inState(state: StoredMessage.State): List<StoredMessage>
    fun dirtyThreads(): List<AskThread>
    fun meta(key: String): String?
    fun setMeta(key: String, value: String?)
}

/** A page of the account's conversations changed since a cursor. */
data class ThreadPage(val items: List<AskThread>, val nextCursor: String?, val hasMore: Boolean)

/** A page of a conversation's older messages; [nextCursor] reaches further back. */
data class MessagePage(val items: List<StoredMessage>, val nextCursor: String?, val hasMore: Boolean)

/** The account's side. Blocking; throws [IOException] when it cannot be reached and [ApiException] when it refuses. */
interface AskServer {
    fun changes(since: String?): ThreadPage
    fun putThread(thread: AskThread)
    fun putMessage(message: StoredMessage)
    fun olderMessages(threadRef: String, before: String?): MessagePage
    fun ask(thread: AskThread, question: StoredMessage, answerRef: String, history: List<AskMessage>, traceId: String): AskOutcome
}

/**
 * Keeps the phone's copy and the account in step. Not thread-safe by itself: [AskSyncRunner] calls it from one
 * background thread. Every step can be repeated safely: the account files everything by the phone's ids.
 */
class AskSync(private val store: AskStore, private val server: AskServer, private val now: () -> Long = System::currentTimeMillis) {
    data class Flushed(val asked: Int, val offline: Boolean, val busy: Boolean = false)

    /**
     * A new question, kept at once (the page calls this on its own thread, so nothing waits behind a sync). [threadRef]
     * is made by the page for a new conversation ([create]). False when the conversation is gone (deleted on another
     * phone): the question is not kept and not asked.
     */
    @Synchronized
    fun ask(libraryId: String?, threadRef: String, text: String, create: Boolean): Boolean {
        val at = now()
        val thread = store.thread(threadRef)?.takeIf { !it.deleted }
            ?: if (create) AskThread(threadRef, libraryId, titleFrom(text), at, dirty = true) else return false
        store.putThread(thread.copy(updatedMs = at, title = thread.title.ifBlank { titleFrom(text) }, messageCount = thread.messageCount + 1))
        store.putMessage(StoredMessage(thread.ref, newRef("m"), AskMessage(fromUser = true, text = text.trim(), pending = true), at, StoredMessage.State.PENDING))
        return true
    }

    /** «دوباره بپرس» under a refused question: its red reason goes and it waits to be asked again. */
    @Synchronized
    fun retry(questionRef: String) {
        val all = store.inState(StoredMessage.State.FAILED)
        val question = all.firstOrNull { it.ref == questionRef && it.message.fromUser } ?: return
        store.removeMessage(answerRef(question.ref))
        store.putMessage(question.copy(message = question.message.copy(pending = true), state = StoredMessage.State.PENDING))
    }

    @Synchronized
    fun rename(threadRef: String, title: String) {
        val t = store.thread(threadRef) ?: return
        store.putThread(t.copy(title = title.trim().take(TITLE_CHARS), dirty = true))
    }

    /** Gone from the list at once; the account hears of it on the next [flush]. */
    @Synchronized
    fun delete(threadRef: String) {
        val t = store.thread(threadRef) ?: return
        store.putThread(t.copy(deleted = true, dirty = true))
    }

    /**
     * Tells the account what changed here, in order: conversations (made, renamed, deleted), messages from before
     * the account kept them, then the waiting questions, oldest first. Stops at the first sign of no internet.
     */
    fun flush(traceId: () -> String = { "ask-" + UUID.randomUUID().toString().take(8) }): Flushed {
        // A refusal ([ApiException], which is also an IOException) skips that one item; only no internet stops.
        for (t in store.dirtyThreads()) {
            try {
                server.putThread(t)
            } catch (e: ApiException) {
                if (passing(e.code)) return Flushed(0, offline = true) else continue
            } catch (e: IOException) {
                return Flushed(0, offline = true)
            }
            synchronized(this) {
                // Changed again while it was being sent: stays dirty for the next flush.
                if (store.thread(t.ref) == t) {
                    if (t.deleted) store.removeThread(t.ref) else store.putThread(t.copy(dirty = false))
                }
            }
        }
        for (m in store.inState(StoredMessage.State.LOCAL)) {
            try {
                server.putMessage(m)
            } catch (e: ApiException) {
                if (passing(e.code)) return Flushed(0, offline = true) else continue
            } catch (e: IOException) {
                return Flushed(0, offline = true)
            }
            synchronized(this) { if (store.thread(m.threadRef) != null) store.putMessage(m.copy(state = StoredMessage.State.SENT)) }
        }
        var asked = 0
        for (q in store.inState(StoredMessage.State.PENDING).sortedBy { it.atMs }) {
            // Deleted here (its delete not yet accepted): not asked, not charged.
            val thread = store.thread(q.threadRef)?.takeIf { !it.deleted } ?: continue
            // Everything already answered in this conversation (questions go oldest first, so a later question's
            // answer is never here yet).
            val history = store.messages(q.threadRef)
                .filter { it.ref != q.ref && (it.state == StoredMessage.State.SENT || it.state == StoredMessage.State.LOCAL) }
                .map { it.message }
            when (val outcome = server.ask(thread, q, answerRef(q.ref), history, traceId())) {
                is AskOutcome.Answered -> synchronized(this) {
                    // Deleted while it was being asked: the answer has nowhere to go.
                    if (store.thread(q.threadRef) == null) return@synchronized
                    store.putMessage(q.copy(message = q.message.copy(pending = false), state = StoredMessage.State.SENT))
                    store.putMessage(StoredMessage(q.threadRef, answerRef(q.ref), outcome.message, now(), StoredMessage.State.SENT))
                    store.thread(q.threadRef)?.let { store.putThread(it.copy(updatedMs = now(), messageCount = it.messageCount + 1)) }
                    asked++
                }
                is AskOutcome.Failed -> {
                    // No internet, signed out, or the server briefly down: the question keeps waiting.
                    if (outcome.offline || outcome.code?.let(::passing) == true) return Flushed(asked, offline = true)
                    // Another request (a retry from a moment ago) is still answering it: wait, never ask twice.
                    if (outcome.code == 409) return Flushed(asked, offline = false, busy = true)
                    store.putMessage(q.copy(message = q.message.copy(pending = false), state = StoredMessage.State.FAILED))
                    store.putMessage(StoredMessage(q.threadRef, answerRef(q.ref), AskMessage(fromUser = false, text = outcome.reason, failed = true), q.atMs + 1, StoredMessage.State.FAILED))
                }
            }
        }
        return Flushed(asked, offline = false)
    }

    /**
     * Brings the account's conversations here (from another phone, or after a new install), a page at a time.
     * A conversation changed here and not yet sent keeps what was done here. Returns false when offline.
     */
    fun pull(): Boolean {
        var cursor = store.meta(CURSOR)
        try {
            do {
                val page = server.changes(cursor)
                synchronized(this) {
                    for (remote in page.items) {
                        val local = store.thread(remote.ref)
                        when {
                            local?.dirty == true -> {}
                            remote.deleted -> store.removeThread(remote.ref)
                            else -> {
                                store.putThread(remote.copy(dirty = false))
                                // New messages there (asked on another phone): read the conversation again from its end.
                                if (local != null && local.messageCount != remote.messageCount) {
                                    store.setMeta(OLDER + remote.ref, null)
                                    store.setMeta(OLDER_DONE + remote.ref, null)
                                }
                            }
                        }
                    }
                }
                cursor = page.nextCursor
                store.setMeta(CURSOR, cursor)
            } while (page.hasMore && page.items.isNotEmpty())
        } catch (e: ApiException) {
            return false
        } catch (e: IOException) {
            return false
        }
        return true
    }

    /**
     * The next page further back of a conversation from the account (the first call brings its latest messages).
     * Messages already here are kept as they are. Returns whether there is more, or null when offline.
     */
    fun loadOlder(threadRef: String): Boolean? {
        if (store.meta(OLDER_DONE + threadRef) != null) return false
        val page = try {
            server.olderMessages(threadRef, store.meta(OLDER + threadRef))
        } catch (e: ApiException) {
            // 404: not in the account (yet): nothing to bring now, but try again another time.
            return if (e.code == 404) false else null
        } catch (e: IOException) {
            return null
        }
        synchronized(this) {
            if (store.thread(threadRef) == null) return false
            val have = store.messages(threadRef).map { it.ref }.toSet()
            page.items.filter { it.ref !in have }.forEach(store::putMessage)
            store.setMeta(OLDER + threadRef, page.nextCursor)
            if (!page.hasMore) store.setMeta(OLDER_DONE + threadRef, "1")
        }
        return page.hasMore
    }

    /**
     * The one conversation the phone kept before (a JSON file per library): it becomes a saved conversation. Its ids
     * come from [key] (the file), so doing it again after a crash rewrites the same rows instead of making a copy.
     */
    @Synchronized
    fun adopt(key: String, libraryId: String?, messages: List<AskMessage>, atMs: Long) {
        val kept = messages.filter { !it.failed && it.text.isNotBlank() }
        if (kept.isEmpty()) return
        val id = UUID.nameUUIDFromBytes(key.toByteArray()).toString()
        val ref = "t-old-$id"
        val title = titleFrom(kept.firstOrNull { it.fromUser }?.text ?: kept.first().text)
        store.putThread(AskThread(ref, libraryId, title, atMs, kept.size, dirty = true))
        kept.forEachIndexed { i, m ->
            store.putMessage(StoredMessage(ref, "m-old-$id-$i", m.copy(pending = false), atMs - (kept.size - i), StoredMessage.State.LOCAL))
        }
    }

    companion object {
        const val TITLE_CHARS = 80
        private const val CURSOR = "threads_cursor"
        private const val OLDER = "older:"
        private const val OLDER_DONE = "older_done:"

        fun answerRef(questionRef: String) = "$questionRef.a"

        /** A refusal that passes (signed out, too many requests, the server down for a moment): wait, do not give up. */
        fun passing(code: Int) = code == 401 || code == 429 || code >= 500

        /** The first line of the first question, short: what the list shows. */
        fun titleFrom(text: String): String = text.trim().lineSequence().firstOrNull().orEmpty().take(TITLE_CHARS)

        fun newRef(kind: String) = kind + "-" + UUID.randomUUID().toString()
    }
}

/** [AskServer] over the account's library routes. */
class AccountAskServer(private val api: MirzaApi) : AskServer {
    private val asker = LibraryAsker(api)

    override fun changes(since: String?): ThreadPage {
        val query = buildString {
            append("/ask/threads/changes?limit=100")
            since?.let { append("&since=").append(java.net.URLEncoder.encode(it, "UTF-8")) }
        }
        val o = JSONObject(api.libraryCall("GET", query))
        val items = o.optJSONArray("items") ?: org.json.JSONArray()
        return ThreadPage(
            (0 until items.length()).mapNotNull { i -> items.optJSONObject(i)?.let(::thread) },
            o.optString("next_cursor").takeIf { !o.isNull("next_cursor") && it.isNotBlank() },
            o.optBoolean("has_more"),
        )
    }

    override fun putThread(thread: AskThread) {
        val body = JSONObject().put("title", thread.title).put("deleted", thread.deleted)
        thread.libraryId?.let { body.put("library_id", it) }
        api.libraryCall("PUT", "/ask/threads/${thread.ref}", body.toString())
    }

    override fun putMessage(message: StoredMessage) {
        api.libraryCall("PUT", "/ask/threads/${message.threadRef}/messages/${message.ref}", AskJson.messageBody(message.message, message.atMs).toString())
    }

    override fun olderMessages(threadRef: String, before: String?): MessagePage {
        val query = "/ask/threads/$threadRef/messages?limit=30" + (before?.let { "&before=" + java.net.URLEncoder.encode(it, "UTF-8") } ?: "")
        val o = JSONObject(api.libraryCall("GET", query))
        val items = o.optJSONArray("items") ?: org.json.JSONArray()
        return MessagePage(
            (0 until items.length()).mapNotNull { i ->
                val m = items.optJSONObject(i) ?: return@mapNotNull null
                StoredMessage(threadRef, m.optString("client_ref"), AskJson.storedMessage(m), millis(m.optString("at")), StoredMessage.State.SENT)
            },
            o.optString("next_cursor").takeIf { !o.isNull("next_cursor") && it.isNotBlank() },
            o.optBoolean("has_more"),
        )
    }

    override fun ask(thread: AskThread, question: StoredMessage, answerRef: String, history: List<AskMessage>, traceId: String): AskOutcome =
        asker.ask(AskScope.Library(thread.libraryId), question.message.text, history, traceId, AskJson.ThreadRefs(thread.ref, question.ref, answerRef))

    private fun thread(o: JSONObject) = AskThread(
        ref = o.optString("client_ref"),
        libraryId = o.optString("library_id").takeIf { !o.isNull("library_id") && it.isNotBlank() },
        title = o.optString("title"),
        updatedMs = millis(o.optString("last_message_at").takeIf { !o.isNull("last_message_at") } ?: o.optString("updated_at")),
        messageCount = o.optInt("message_count"),
        deleted = o.optBoolean("deleted"),
    )

    companion object {
        /** The account writes times in UTC, sometimes without the zone. */
        fun millis(iso: String): Long {
            if (iso.isBlank()) return 0L
            runCatching { return java.time.Instant.parse(iso).toEpochMilli() }
            runCatching { return java.time.OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
            return runCatching { java.time.LocalDateTime.parse(iso).toInstant(java.time.ZoneOffset.UTC).toEpochMilli() }.getOrDefault(0L)
        }
    }
}
