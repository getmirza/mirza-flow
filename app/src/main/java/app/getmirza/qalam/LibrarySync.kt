package app.getmirza.qalam

import java.io.IOException
import java.util.UUID

/** The account's side of the library (`/library/sources`). Errors are [ApiException] (the status code) or [IOException] (no network). */
interface SyncApi {
    /** `PUT /sources/by-ref/{client_ref}`: makes the source or changes it; the same ref again never makes a second. */
    fun put(clientRef: String, payload: Payload, traceId: String): Remote

    /** `DELETE /sources/{id}`: takes it out of the library; no file is deleted anywhere. */
    fun delete(serverId: String, traceId: String)

    /** `GET /sources/changes`: the changes after [cursor] (null = from the start), oldest first. */
    fun changes(cursor: String?, limit: Int, traceId: String): ChangesPage
}

/** The app's durable record of the library: this is the queue too (a row not yet sent is sent on the next run). */
interface SyncStore {
    fun rows(): List<SyncRow>
    fun save(row: SyncRow)
    fun remove(uid: String)

    /** The row of one file, read fresh (a row may have been made since the list was read). */
    fun rowByKey(key: String): SyncRow?

    /** Where the changes feed stopped; saved after every page that was applied. */
    var cursor: String?

    /** Many saves at once (a page of the account's list): one write to the disk instead of one each. */
    fun together(saves: () -> Unit) = saves()

    /** True once the whole feed was read at least once: before that nothing new is sent (see [LibrarySync.run]). */
    var pulledOnce: Boolean
}

/** What is on this phone, and whether syncing is allowed now. */
interface LocalLibrary {
    val signedIn: Boolean

    /** The user's switch «همگام‌سازی کتابخانه». Off: nothing at all is sent. */
    val enabled: Boolean

    fun snapshot(): List<LocalItem>

    /**
     * The entry that the text copy [key] ([LocalItem.downloaded]) was the phone's copy of now has its real file here.
     * The copy stays on the phone as a text of its own that is not sent to the account.
     */
    fun released(key: String) {}
}

/** Structured log of a run: every line carries the run's `trace_id`, which the server writes down as well. */
fun interface SyncLog {
    fun event(name: String, traceId: String, data: Map<String, Any?>)
}

/**
 * Keeps the phone's library and the account's library the same, without ever deleting a file.
 *
 * One run does, in this order (so a reinstall or a second phone never makes duplicates):
 *  1. read the account's changes, from where the last run stopped (repeated changes are harmless: they are applied by id);
 *  2. match each file the app does not know yet with an entry the account already has (same name, length and time),
 *     otherwise give it a new fixed id;
 *  3. send what changed (only what changed), then tell the account about entries the user removed.
 *
 * It sends nothing until the first full read of the account succeeded. A network or server problem stops the run
 * ([Outcome.LATER]) with everything kept: the rows are the queue, so the next run continues where this one stopped.
 */
class LibrarySync(
    private val store: SyncStore,
    private val api: SyncApi,
    private val local: LocalLibrary,
    private val log: SyncLog = SyncLog { _, _, _ -> },
    private val newRef: () -> String = { UUID.randomUUID().toString() },
    private val newTrace: () -> String = { Tracing.newTraceId() },
) {
    enum class Outcome {
        /** Everything is in step. */
        DONE,
        /** Signed out: nothing was tried; signing in runs it again. */
        SIGNED_OUT,
        /** The user switched syncing off. */
        OFF,
        /** The network or the server did not answer; the scheduler tries again later. */
        LATER,
    }

    fun run(): Outcome = synchronized(LOCK) { runLocked() }

    private fun runLocked(): Outcome {
        if (!local.signedIn) return Outcome.SIGNED_OUT
        if (!local.enabled) return Outcome.OFF
        val trace = newTrace()
        val started = System.currentTimeMillis()
        log.event("library_sync_started", trace, mapOf("first" to !store.pulledOnce))
        var sent = 0
        var applied = 0
        return try {
            for (pass in 1..MAX_PASSES) {
                val items = local.snapshot()
                applied += pull(items, trace)
                val result = push(items, trace)
                sent += result
                if (result == 0) break
            }
            log.event("library_sync_done", trace, mapOf("sent" to sent, "received" to applied, "ms" to (System.currentTimeMillis() - started)))
            Outcome.DONE
        } catch (e: ApiException) {
            if (e.code == 401 || e.code == 403) {
                log.event("library_sync_failed", trace, mapOf("reason" to "signed_out", "code" to e.code))
                Outcome.SIGNED_OUT
            } else {
                log.event("library_sync_failed", trace, mapOf("reason" to "server", "code" to e.code, "sent" to sent))
                Outcome.LATER
            }
        } catch (e: IOException) {
            log.event("library_sync_failed", trace, mapOf("reason" to "network", "detail" to (e.message ?: e::class.java.simpleName).take(80), "sent" to sent))
            Outcome.LATER
        }
    }

    // ---- reading the account ------------------------------------------------------------------------------

    private fun pull(items: List<LocalItem>, trace: String): Int {
        val keys = items.mapTo(HashSet()) { it.key }
        val copies = items.filter { it.downloaded }.mapTo(HashSet()) { it.key }
        val first = !store.pulledOnce
        val index = Index(store.rows())
        var cursor = store.cursor
        var count = 0
        var made = 0
        for (page in 1..MAX_PAGES) {
            val answer = api.changes(cursor, PAGE_SIZE, trace)
            store.together {
                for (remote in answer.items) {
                    if (apply(remote, keys, copies, index)) made++
                }
            }
            count += answer.items.size
            val next = answer.nextCursor
            if (next != null) {
                cursor = next
                store.cursor = next
            }
            if (!answer.hasMore || next == null) break
        }
        store.pulledOnce = true
        if (first && made > 0) log.event("library_rebuilt", trace, mapOf("entries" to made))
        return count
    }

    /** Applies one change from the account by id. Returns true when it made a row that was not there. */
    private fun apply(remote: Remote, keys: Set<String>, copies: Set<String>, index: Index): Boolean {
        val existing = remote.clientRef?.let { index.byRef[it] } ?: index.byServer[remote.id]
        if (existing == null) {
            if (remote.deleted) return false
            index.put(SyncRow(
                uid = newRef(), clientRef = remote.clientRef, localKey = null, serverId = remote.id, kind = remote.kind, title = remote.title,
                createdMs = remote.createdMs, durationMs = remote.durationMs, remoteState = remote.state, mediaRef = remote.mediaRef,
                taskRefs = remote.taskRefs, origin = remote.origin, libraryId = remote.libraryId,
            ).also { store.save(it) })
            return true
        }
        // The user took it out here and the account has not heard yet: the delete goes out in this run.
        if (existing.tombstone) {
            if (existing.serverId == null) index.put(existing.copy(serverId = remote.id).also { store.save(it) })
            return false
        }
        val fileHere = existing.localKey != null && existing.localKey in keys
        if (remote.deleted) {
            // Another device took it out of the library. A file on this phone stays (and is not sent again); a row
            // that is only a pointer to the account's copy goes.
            if (fileHere) {
                index.put(existing.copy(serverId = remote.id, remoteDeleted = true, remoteState = remote.state).also { store.save(it) })
            } else {
                store.remove(existing.uid)
                index.drop(existing)
            }
            return false
        }
        val updated = existing.copy(
            clientRef = existing.clientRef ?: remote.clientRef, serverId = remote.id, remoteState = remote.state, remoteDeleted = false,
            mediaRef = remote.mediaRef, taskRefs = remote.taskRefs, origin = remote.origin, libraryId = remote.libraryId ?: existing.libraryId,
        )
        // An entry without a file here shows what the account says; a file here keeps the phone's own title and time.
        // A text copy of the entry is not that file: its row goes on saying what the account says.
        index.put((if (fileHere && existing.localKey !in copies) updated else updated.copy(kind = remote.kind, title = remote.title, createdMs = remote.createdMs, durationMs = remote.durationMs)).also { store.save(it) })
        return false
    }

    // ---- telling the account ------------------------------------------------------------------------------

    /** Returns how many sends were made (0 = nothing was left to send). */
    private fun push(items: List<LocalItem>, trace: String): Int {
        var sent = 0
        val rows = store.rows()
        val byKey = rows.filter { it.localKey != null }.associateBy { it.localKey!! }.toMutableMap()
        val keys = items.mapTo(HashSet()) { it.key }
        val copies = items.filter { it.downloaded }.mapTo(HashSet()) { it.key }
        // Entries the account has whose file is not on this phone: a new file may be one of them. One that only has
        // its text copy here counts too (after a reinstall the recordings show up later, once audio access is given).
        val pool = rows.filter { !it.tombstone && it.serverId != null && it.clientRef != null && !it.remoteDeleted && (it.localKey == null || it.localKey !in keys || it.localKey in copies) }.toMutableList()
        val released = HashSet<String>()
        for (item in items) {
            if (item.key in released) continue
            var row = byKey[item.key] ?: store.rowByKey(item.key)
            if (row == null) {
                // A text copy is never an entry of its own: without its entry (taken over, or lost) nothing is sent for it.
                if (item.downloaded) continue
                val found = SyncRules.match(item, pool)
                if (found != null) pool.remove(found)
                row = (found ?: SyncRow(uid = newRef(), clientRef = newRef(), localKey = item.key)).copy(localKey = item.key)
                // The real file takes the entry over from its text copy: the row moves first, then the copy is told.
                found?.localKey?.takeIf { it in copies }?.let { copy ->
                    store.save(row)
                    release(copy, item, released, byKey, trace)
                }
            } else if (!item.downloaded && row.serverId == null && !row.usedOnServer && row.pushedSig == null && !row.tombstone && !row.remoteDeleted) {
                // The app made the file's row before this run (reading a recording does), but the account has never
                // heard of that row: if the file is the real one of an entry held by its text copy, the row becomes
                // that entry (its ids), instead of being sent as a second one.
                val found = SyncRules.match(item, pool.filter { it.localKey in copies })
                if (found != null) {
                    pool.remove(found)
                    // The entry's old row goes first: one fixed id is one row.
                    store.remove(found.uid)
                    row = row.copy(
                        clientRef = found.clientRef, serverId = found.serverId, remoteState = found.remoteState, mediaRef = found.mediaRef,
                        taskRefs = found.taskRefs, origin = found.origin, libraryId = found.libraryId, pushedSig = found.pushedSig,
                    )
                    store.save(row)
                    release(found.localKey!!, item, released, byKey, trace)
                }
            }
            // A text copy's row keeps the account's own title and time: the entry's real file is matched by them.
            row = if (item.downloaded) row.copy(kind = item.kind) else row.copy(kind = item.kind, title = item.title, createdMs = item.createdMs, durationMs = item.durationMs ?: row.durationMs)
            // «فقط پردازش» and «another device removed it» both mean: not listed, so nothing is sent. Nor for an entry
            // the bot made, whose text was downloaded here: it has no fixed id the account could be told by.
            if (item.processOnly || row.remoteDeleted || row.tombstone || row.clientRef == null) {
                store.save(row)
                continue
            }
            val payload = Payload.of(item, row.remoteState)
            if (row.serverId != null && payload.signature == row.pushedSig) {
                store.save(row)
                continue
            }
            // Same payload that the account already refused (a 4xx): not sent again until something changes.
            if (row.error != null && payload.signature == row.pushedSig) {
                store.save(row)
                continue
            }
            // The fixed id is saved before it is sent, and marked as possibly known to the account: if the answer is lost, the
            // next run sends the same id (not a new one), and a removal tells the account.
            row = row.copy(usedOnServer = true)
            store.save(row)
            // Another thread saved a row for this file first: its id is the file's, so this one is not sent (the next run uses it).
            if (store.rowByKey(item.key)?.uid.let { it != null && it != row.uid }) continue
            try {
                val remote = api.put(row.clientRef!!, payload, trace)
                row = row.copy(
                    serverId = remote.id, remoteState = remote.state, mediaRef = remote.mediaRef, taskRefs = remote.taskRefs,
                    origin = remote.origin.ifEmpty { "app" }, pushedSig = payload.signature, error = null,
                )
                sent++
            } catch (e: ApiException) {
                if (!retriable(e.code)) {
                    log.event("library_row_refused", trace, mapOf("code" to e.code, "kind" to item.kind))
                    row = row.copy(pushedSig = payload.signature, error = e.code.toString())
                } else {
                    store.save(row)
                    throw e
                }
            }
            store.save(row)
        }
        sent += removals(trace)
        return sent
    }

    /** The text copy [copy] no longer holds its entry ([item], the entry's real file, does): it is not sent, now or later. */
    private fun release(copy: String, item: LocalItem, released: MutableSet<String>, byKey: MutableMap<String, SyncRow>, trace: String) {
        released += copy
        byKey.remove(copy)
        local.released(copy)
        log.event("library_copy_released", trace, mapOf("kind" to item.kind))
    }

    /** Entries the user took out of the library here: the account is told once, then the row goes. */
    private fun removals(trace: String): Int {
        var done = 0
        for (row in store.rows().filter { it.tombstone }) {
            try {
                var id = row.serverId
                // A text task was started with this id, so the account may have an entry it never told us about.
                if (id == null && row.usedOnServer && row.clientRef != null) {
                    id = api.put(row.clientRef, Payload(row.kind, "", row.createdMs, null, null), trace).id
                }
                if (id != null) api.delete(id, trace)
                store.remove(row.uid)
                done++
            } catch (e: ApiException) {
                when {
                    e.code == 404 -> store.remove(row.uid)
                    retriable(e.code) -> throw e
                    else -> {
                        log.event("library_row_refused", trace, mapOf("code" to e.code, "op" to "delete"))
                        store.save(row.copy(error = e.code.toString()))
                    }
                }
            }
        }
        return done
    }

    /** A 5xx, a busy server, a timeout, or a sign-in that must be renewed: worth another try later. */
    private fun retriable(code: Int) = code >= 500 || code == 408 || code == 429 || code == 401 || code == 403

    /** The rows by their two ids, kept up to date while a page is applied. */
    private class Index(rows: List<SyncRow>) {
        val byRef = HashMap<String, SyncRow>()
        val byServer = HashMap<String, SyncRow>()

        init { rows.forEach { put(it) } }

        fun put(row: SyncRow) {
            row.clientRef?.let { byRef[it] = row }
            row.serverId?.let { byServer[it] = row }
        }

        fun drop(row: SyncRow) {
            row.clientRef?.let { byRef.remove(it) }
            row.serverId?.let { byServer.remove(it) }
        }
    }

    companion object {
        /**
         * One run at a time in the app: the periodic and the on-demand worker must never make two ids for one file. A
         * change of account ([AccountData]) takes it too, so no run reads half-reset rows.
         */
        val LOCK = Any()
        private const val PAGE_SIZE = 200
        private const val MAX_PAGES = 500
        const val MAX_PASSES = 3
    }
}
