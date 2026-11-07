package app.getmirza.qalam

import android.content.ContentValues
import android.content.Context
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
 * Today it holds the recordings; links and documents move in with the library on the server (hub: docs/LIBRARY_PLAN_2026-11.md).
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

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
        val row = Row(UUID.randomUUID().toString(), item.id, item.name, item.createdSec * 1000, null, null)
        writableDatabase.insertOrThrow("items", null, ContentValues().apply {
            put("uid", row.uid); put("kind", FileKind.RECORDING.name); put("library_id", Library.MAIN_ID)
            put("media_id", row.mediaId); put("name", row.name); put("created_ms", row.createdMs); put("updated_ms", now())
        })
        event(row.uid, "seen", item.folder)
        return row
    }

    fun find(mediaId: Long): Row? = readableDatabase.query(
        "items", arrayOf("uid", "media_id", "name", "created_ms", "text_uri", "server_task"), "media_id = ?", arrayOf(mediaId.toString()), null, null, null,
    ).use { c -> if (c.moveToFirst()) Row(c.getString(0), c.getLong(1), c.getString(2), c.getLong(3), c.getString(4), c.getString(5)) else null }

    /** Server texts already given to a recording on this phone. */
    fun serverTasks(): Set<String> = readableDatabase.query("items", arrayOf("server_task"), "server_task IS NOT NULL", null, null, null, null)
        .use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }

    fun setTextUri(uid: String, uri: String) = set(uid, "text_uri", uri)

    fun setServerTask(uid: String, task: String) = set(uid, "server_task", task)

    /** A file is gone (deleted by the user): its row and log go too. */
    @Synchronized
    fun forget(mediaId: Long) {
        val row = find(mediaId) ?: return
        writableDatabase.delete("events", "item_uid = ?", arrayOf(row.uid))
        writableDatabase.delete("items", "uid = ?", arrayOf(row.uid))
        File(app.filesDir, "texts/${row.uid}.md").delete()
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

    data class Row(val uid: String, val mediaId: Long, val name: String, val createdMs: Long, val textUri: String?, val serverTask: String?)

    data class Event(val atMs: Long, val type: String, val detail: String?)

    companion object {
        private const val NAME = "library.db"
        private const val VERSION = 1

        @Volatile private var instance: LibraryDb? = null

        fun get(context: Context): LibraryDb = instance ?: synchronized(this) { instance ?: LibraryDb(context).also { instance = it } }
    }
}
