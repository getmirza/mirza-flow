package app.getmirza.qalam

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.util.UUID

/**
 * The app's own record of the library (owner, 7 Nov): one row per file with an id that never changes, and a log of
 * what happened to each file and when. Android's file index is not enough on its own: it forgets which files are
 * ours after a reinstall, and its ids change when a file is copied back. The file's content and its text are never
 * stored here, only where they are ([textUri] points at a private copy of the text, see [RecordingTexts]).
 *
 * Version 2 (library sync, hub: docs/LIBRARY_PLAN_2026-11.md): every row also carries what the account knows about
 * it ([SyncRow]), and the rows of files that are only in the account (no file on this phone) live here too. The rows
 * are the sync queue: nothing is lost by closing the app or losing the connection. [SqliteSyncStore] is the sync's view.
 */
class LibraryDb private constructor(context: Context) : SQLiteOpenHelper(context.applicationContext, NAME, null, VERSION) {
    private val app = context.applicationContext

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE items (
                uid TEXT PRIMARY KEY,
                kind TEXT NOT NULL,
                library_id TEXT NOT NULL,
                media_id INTEGER UNIQUE,
                name TEXT NOT NULL,
                created_ms INTEGER NOT NULL,
                text_uri TEXT,
                server_task TEXT,
                updated_ms INTEGER NOT NULL
            )""",
        )
        db.execSQL(
            """CREATE TABLE events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                item_uid TEXT NOT NULL,
                at_ms INTEGER NOT NULL,
                type TEXT NOT NULL,
                detail TEXT
            )""",
        )
        db.execSQL("CREATE INDEX events_item ON events(item_uid, at_ms)")
        upgradeToSync(db)
        runCatching { db.execSQL("ALTER TABLE items ADD COLUMN server_library TEXT") }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) upgradeToSync(db)
        if (oldVersion < 3) runCatching { db.execSQL("ALTER TABLE items ADD COLUMN server_library TEXT") }
    }

    /** Version 2: the sync columns. A recording that was already here keeps its row; its fixed id is the row's uid. */
    private fun upgradeToSync(db: SQLiteDatabase) {
        for (column in SYNC_COLUMNS) {
            runCatching { db.execSQL("ALTER TABLE items ADD COLUMN $column") }
        }
        db.execSQL("UPDATE items SET client_ref = uid WHERE client_ref IS NULL")
        db.execSQL("UPDATE items SET local_key = 'media:' || media_id WHERE local_key IS NULL AND media_id IS NOT NULL")
        db.execSQL("UPDATE items SET s_kind = 'recording' WHERE s_kind IS NULL")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS items_client_ref ON items(client_ref) WHERE client_ref IS NOT NULL")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS items_local_key ON items(local_key) WHERE local_key IS NOT NULL")
        db.execSQL("CREATE INDEX IF NOT EXISTS items_server_id ON items(server_id)")
        db.execSQL("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT)")
    }

    /** The row of a recording, made the first time the app sees the file. */
    @Synchronized
    fun ensure(item: LibraryItem): Row {
        find(item.id)?.let { row ->
            if (row.name != item.name) {
                writableDatabase.update("items", ContentValues().apply { put("name", item.name); put("updated_ms", now()) }, "uid = ?", arrayOf(row.uid))
                return row.copy(name = item.name)
            }
            return row
        }
        val uid = UUID.randomUUID().toString()
        val row = Row(uid, item.id, item.name, item.createdSec * 1000, null, null, uid)
        writableDatabase.insertOrThrow("items", null, ContentValues().apply {
            put("uid", row.uid); put("kind", FileKind.RECORDING.name); put("library_id", Library.MAIN_ID)
            put("media_id", row.mediaId); put("name", row.name); put("created_ms", row.createdMs); put("updated_ms", now())
            put("client_ref", uid); put("local_key", "media:${item.id}"); put("s_kind", "recording")
        })
        event(row.uid, "seen", item.folder)
        return row
    }

    fun find(mediaId: Long): Row? = readableDatabase.query(
        "items", arrayOf("uid", "media_id", "name", "created_ms", "text_uri", "server_task", "client_ref"), "media_id = ?", arrayOf(mediaId.toString()), null, null, null,
    ).use { c -> if (c.moveToFirst()) Row(c.getString(0), c.getLong(1), c.getString(2), c.getLong(3), c.getString(4), c.getString(5), c.getString(6) ?: c.getString(0)) else null }

    /** Server texts already given to a recording on this phone. */
    fun serverTasks(): Set<String> = readableDatabase.query("items", arrayOf("server_task"), "server_task IS NOT NULL", null, null, null, null)
        .use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }

    fun setTextUri(uid: String, uri: String) = set(uid, "text_uri", uri)

    fun setServerTask(uid: String, task: String) = set(uid, "server_task", task)

    /**
     * A file is gone because the user removed it here. If the account may know it (it was synced, or a text was asked
     * for with its id), the row stays as a mark that the account must be told ([SyncRow.tombstone]); nothing else about
     * it is kept. A file the account never heard of leaves no trace.
     */
    @Synchronized
    fun forget(mediaId: Long) = forgetKey("media:$mediaId")

    /** Same for any file of the library by its [SyncRow.localKey] (a link or a document: `source:<id>`). */
    @Synchronized
    fun forgetKey(localKey: String) {
        val row = syncRow("local_key = ?", arrayOf(localKey)) ?: return
        writableDatabase.delete("events", "item_uid = ?", arrayOf(row.uid))
        File(app.filesDir, "texts/${row.uid}.md").delete()
        if (row.serverId != null || row.usedOnServer) {
            writableDatabase.update("items", ContentValues().apply {
                put("tombstone", 1); putNull("media_id"); putNull("local_key"); putNull("text_uri"); putNull("server_task"); put("updated_ms", now())
            }, "uid = ?", arrayOf(row.uid))
        } else {
            writableDatabase.delete("items", "uid = ?", arrayOf(row.uid))
        }
    }

    /** Adds to the file's log. [detail] is short and never the content (no text, no names of people). */
    fun event(uid: String, type: String, detail: String? = null) {
        runCatching {
            writableDatabase.insert("events", null, ContentValues().apply {
                put("item_uid", uid); put("at_ms", now()); put("type", type); detail?.let { put("detail", it.take(200)) }
            })
        }
    }

    /** The log of one file, oldest first. */
    fun events(uid: String): List<Event> = readableDatabase.query(
        "events", arrayOf("at_ms", "type", "detail"), "item_uid = ?", arrayOf(uid), null, null, "at_ms, id",
    ).use { c -> buildList { while (c.moveToNext()) add(Event(c.getLong(0), c.getString(1), c.getString(2))) } }

    private fun set(uid: String, column: String, value: String) {
        writableDatabase.update("items", ContentValues().apply { put(column, value); put("updated_ms", now()) }, "uid = ?", arrayOf(uid))
    }

    private fun now() = System.currentTimeMillis()

    // ---- sync ---------------------------------------------------------------------------------------------

    /**
     * The fixed id to send with a text task for the file [key], marking that the account may now know it. Made here
     * when the file has no row yet (a link or document is not in the library table until it is first used).
     */
    @Synchronized
    fun refForTask(key: String, kind: String, title: String, createdMs: Long): String {
        val row = syncRow("local_key = ?", arrayOf(key))
            ?: SyncRow(UUID.randomUUID().toString(), UUID.randomUUID().toString(), key, kind = kind, title = title, createdMs = createdMs).also { saveSync(it) }
        writableDatabase.update("items", ContentValues().apply { put("used_on_server", 1) }, "uid = ?", arrayOf(row.uid))
        return row.clientRef ?: row.uid
    }

    @Synchronized
    fun syncRows(): List<SyncRow> = readableDatabase.query("items", SYNC_READ, null, null, null, null, "created_ms").use { c ->
        buildList { while (c.moveToNext()) add(readSync(c)) }
    }

    @Synchronized
    fun syncRowByKey(key: String): SyncRow? = syncRow("local_key = ?", arrayOf(key))

    private fun syncRow(selection: String, args: Array<String>): SyncRow? =
        readableDatabase.query("items", SYNC_READ, selection, args, null, null, null).use { c -> if (c.moveToFirst()) readSync(c) else null }

    /**
     * Saves the sync side of a row (inserts it when new). A write that was prepared before the user removed the file
     * (a stale copy) matches nothing and changes nothing: it can never bring a removed entry back.
     */
    @Synchronized
    fun saveSync(row: SyncRow) {
        val values = ContentValues().apply {
            put("client_ref", row.clientRef); put("local_key", row.localKey); put("server_id", row.serverId)
            put("s_kind", row.kind); put("created_ms", row.createdMs)
            // A recording's name column is the file name (with its extension), kept by ensure(); the sync must not rewrite it.
            if (row.localKey?.startsWith("media:") != true) put("name", row.title)
            if (row.durationMs != null) put("duration_ms", row.durationMs) else putNull("duration_ms")
            put("remote_state", row.remoteState?.wire); put("remote_deleted", if (row.remoteDeleted) 1 else 0)
            put("media_ref", row.mediaRef); put("task_refs", row.taskRefs.joinToString("\n").ifEmpty { null })
            put("pushed_sig", row.pushedSig); put("origin", row.origin); put("sync_error", row.error); put("server_library", row.libraryId)
            put("updated_ms", now())
            row.localKey?.takeIf { it.startsWith("media:") }?.removePrefix("media:")?.toLongOrNull()?.let { put("media_id", it) }
        }
        try {
            val changed = writableDatabase.update("items", values, "uid = ? AND tombstone = ?", arrayOf(row.uid, if (row.tombstone) "1" else "0"))
            if (row.usedOnServer) writableDatabase.execSQL("UPDATE items SET used_on_server = 1 WHERE uid = ?", arrayOf(row.uid))
            if (changed == 0 && !exists(row.uid)) {
                values.put("uid", row.uid); values.put("library_id", Library.MAIN_ID)
                values.put("name", row.title)
                values.put("kind", SyncRules.listKind(row.kind).name)
                values.put("tombstone", if (row.tombstone) 1 else 0); values.put("used_on_server", if (row.usedOnServer) 1 else 0)
                writableDatabase.insertOrThrow("items", null, values)
            }
        } catch (e: SQLiteConstraintException) {
            // Another thread made the row for this file meanwhile (the same file key or fixed id): the next run reconciles.
            AppLog.w("sync", "row for ${row.localKey} not saved: ${e.message?.take(80)}")
        }
    }

    @Synchronized
    fun removeSync(uid: String) {
        writableDatabase.delete("events", "item_uid = ?", arrayOf(uid))
        writableDatabase.delete("items", "uid = ?", arrayOf(uid))
        // The app's private copy of a text is not touched here: only forgetKey (the user removed the file) deletes it.
    }

    /** A file now lives in [libraryId] (the account has moved it). Only the library changes; the rest of the row is untouched. */
    @Synchronized
    fun setServerLibrary(uid: String, libraryId: String) {
        writableDatabase.update("items", ContentValues().apply { put("server_library", libraryId); put("updated_ms", now()) }, "uid = ? AND tombstone = 0", arrayOf(uid))
    }

    /** The account took a new title for an entry that is only there. */
    @Synchronized
    fun setServerTitle(uid: String, title: String) {
        writableDatabase.update("items", ContentValues().apply { put("name", title); put("updated_ms", now()) }, "uid = ? AND tombstone = 0", arrayOf(uid))
    }

    /**
     * An entry that was only in the account now has a file on this phone ([RemoteDownloads]); [pushedSig] says the
     * account already has what the file says. False when the entry is gone or was removed meanwhile.
     */
    @Synchronized
    fun attachLocal(uid: String, key: String, pushedSig: String): Boolean =
        writableDatabase.update("items", ContentValues().apply { put("local_key", key); put("pushed_sig", pushedSig); put("updated_ms", now()) }, "uid = ? AND tombstone = 0", arrayOf(uid)) > 0

    /** The phone's copy of a downloaded entry was deleted: the entry stays, in the account only. */
    @Synchronized
    fun detachLocal(key: String) {
        writableDatabase.update("items", ContentValues().apply { putNull("local_key"); put("updated_ms", now()) }, "local_key = ?", arrayOf(key))
    }

    /** The user took an entry that is only in the account out of the library: the next sync tells the account. */
    @Synchronized
    fun tombstoneRow(uid: String) {
        writableDatabase.update("items", ContentValues().apply { put("tombstone", 1); putNull("local_key"); putNull("media_id"); put("updated_ms", now()) }, "uid = ?", arrayOf(uid))
    }

    /** Runs [saves] as one write: a page of the account's list is there at once, or (on an error) not at all. */
    @Synchronized
    fun together(saves: () -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            saves()
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /**
     * Another account signed in on this phone ([AccountData]): what tied the rows to the old account goes, the files
     * here stay. Rows only in the old account, and its removals, are dropped; the local files are sent to the new
     * account as new, and its own list is read from the start.
     */
    @Synchronized
    fun forgetAccount() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("items", "local_key IS NULL", null)
            db.execSQL(
                "UPDATE items SET server_id = NULL, remote_state = NULL, remote_deleted = 0, media_ref = NULL, task_refs = NULL, " +
                    "pushed_sig = NULL, used_on_server = 0, sync_error = NULL, server_library = NULL, updated_ms = ?",
                arrayOf<Any>(now()),
            )
            db.delete("meta", "key IN (?, ?)", arrayOf(SqliteSyncStore.CURSOR, SqliteSyncStore.PULLED))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun exists(uid: String) = readableDatabase.query("items", arrayOf("uid"), "uid = ?", arrayOf(uid), null, null, null).use { it.moveToFirst() }

    @Synchronized
    fun meta(key: String): String? = readableDatabase.query("meta", arrayOf("value"), "key = ?", arrayOf(key), null, null, null).use { if (it.moveToFirst()) it.getString(0) else null }

    @Synchronized
    fun setMeta(key: String, value: String?) {
        if (value == null) writableDatabase.delete("meta", "key = ?", arrayOf(key))
        else writableDatabase.insertWithOnConflict("meta", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun readSync(c: Cursor): SyncRow = SyncRow(
        uid = c.getString(0), clientRef = c.getString(1), localKey = c.getString(2), serverId = c.getString(3),
        kind = c.getString(4) ?: "recording", title = c.getString(5).orEmpty(), createdMs = c.getLong(6),
        durationMs = if (c.isNull(7)) null else c.getLong(7), remoteState = SyncState.parse(c.getString(8)),
        remoteDeleted = c.getInt(9) != 0, mediaRef = c.getString(10),
        taskRefs = c.getString(11)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty(),
        pushedSig = c.getString(12), tombstone = c.getInt(13) != 0, usedOnServer = c.getInt(14) != 0, origin = c.getString(15), error = c.getString(16), libraryId = c.getString(17),
    )

    /** [clientRef] is the fixed id sent to the account; for a recording it is the row's [uid]. */
    data class Row(val uid: String, val mediaId: Long, val name: String, val createdMs: Long, val textUri: String?, val serverTask: String?, val clientRef: String = uid)

    data class Event(val atMs: Long, val type: String, val detail: String?)

    companion object {
        private const val NAME = "library.db"
        private const val VERSION = 3

        private val SYNC_COLUMNS = listOf(
            "client_ref TEXT", "local_key TEXT", "server_id TEXT", "s_kind TEXT", "duration_ms INTEGER", "remote_state TEXT",
            "remote_deleted INTEGER NOT NULL DEFAULT 0", "media_ref TEXT", "task_refs TEXT", "pushed_sig TEXT",
            "tombstone INTEGER NOT NULL DEFAULT 0", "used_on_server INTEGER NOT NULL DEFAULT 0", "origin TEXT", "sync_error TEXT",
        )

        private val SYNC_READ = arrayOf(
            "uid", "client_ref", "local_key", "server_id", "s_kind", "name", "created_ms", "duration_ms", "remote_state",
            "remote_deleted", "media_ref", "task_refs", "pushed_sig", "tombstone", "used_on_server", "origin", "sync_error", "server_library",
        )

        @Volatile private var instance: LibraryDb? = null

        fun get(context: Context): LibraryDb = instance ?: synchronized(this) { instance ?: LibraryDb(context).also { instance = it } }
    }
}

/** The sync's view of [LibraryDb]. */
class SqliteSyncStore(private val db: LibraryDb) : SyncStore {
    override fun rows() = db.syncRows()
    override fun save(row: SyncRow) = db.saveSync(row)
    override fun together(saves: () -> Unit) = db.together(saves)
    override fun remove(uid: String) = db.removeSync(uid)
    override fun rowByKey(key: String) = db.syncRowByKey(key)
    override var cursor: String?
        get() = db.meta(CURSOR)
        set(value) = db.setMeta(CURSOR, value)
    override var pulledOnce: Boolean
        get() = db.meta(PULLED) == "1"
        set(value) = db.setMeta(PULLED, if (value) "1" else null)

    companion object {
        const val CURSOR = "changes_cursor"
        const val PULLED = "pulled_once"
    }
}
