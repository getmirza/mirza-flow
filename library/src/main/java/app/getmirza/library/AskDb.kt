package app.getmirza.library

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** [AskStore] in a small database of its own (`ask.db`), one row per conversation and per message. */
class AskDb private constructor(context: Context) : SQLiteOpenHelper(context, "ask.db", null, 1), AskStore {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE threads(ref TEXT PRIMARY KEY, library_id TEXT, title TEXT NOT NULL, updated_ms INTEGER NOT NULL, message_count INTEGER NOT NULL, deleted INTEGER NOT NULL, dirty INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE messages(ref TEXT PRIMARY KEY, thread_ref TEXT NOT NULL, body TEXT NOT NULL, at_ms INTEGER NOT NULL, state TEXT NOT NULL)")
        db.execSQL("CREATE INDEX messages_thread ON messages(thread_ref, at_ms)")
        db.execSQL("CREATE TABLE meta(key TEXT PRIMARY KEY, value TEXT)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    /** Another account signed in on this phone: the old account's conversations are not shown or sent to the new one. */
    fun forgetAccount() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("messages", null, null)
            db.delete("threads", null, null)
            db.delete("meta", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    override fun threads(libraryId: String?): List<AskThread> = readableDatabase.query(
        "threads", null,
        if (libraryId == null) "deleted = 0" else "deleted = 0 AND library_id = ?",
        libraryId?.let { arrayOf(it) }, null, null, "updated_ms DESC",
    ).use { c -> generateSequence { if (c.moveToNext()) thread(c) else null }.toList() }

    override fun thread(ref: String): AskThread? =
        readableDatabase.query("threads", null, "ref = ?", arrayOf(ref), null, null, null).use { c -> if (c.moveToFirst()) thread(c) else null }

    override fun putThread(thread: AskThread) {
        writableDatabase.insertWithOnConflict("threads", null, ContentValues().apply {
            put("ref", thread.ref); put("library_id", thread.libraryId); put("title", thread.title); put("updated_ms", thread.updatedMs)
            put("message_count", thread.messageCount); put("deleted", if (thread.deleted) 1 else 0); put("dirty", if (thread.dirty) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun messages(threadRef: String): List<StoredMessage> =
        readableDatabase.query("messages", null, "thread_ref = ?", arrayOf(threadRef), null, null, "at_ms ASC")
            .use { c -> generateSequence { if (c.moveToNext()) message(c) else null }.toList() }

    override fun putMessage(message: StoredMessage) {
        writableDatabase.insertWithOnConflict("messages", null, ContentValues().apply {
            put("ref", message.ref); put("thread_ref", message.threadRef); put("at_ms", message.atMs); put("state", message.state.name)
            put("body", AskJson.toJson(listOf(message.message)))
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    override fun removeMessage(ref: String) { writableDatabase.delete("messages", "ref = ?", arrayOf(ref)) }

    override fun removeThread(ref: String) {
        writableDatabase.delete("messages", "thread_ref = ?", arrayOf(ref))
        writableDatabase.delete("threads", "ref = ?", arrayOf(ref))
    }

    override fun inState(state: StoredMessage.State): List<StoredMessage> =
        readableDatabase.query("messages", null, "state = ?", arrayOf(state.name), null, null, "at_ms ASC")
            .use { c -> generateSequence { if (c.moveToNext()) message(c) else null }.toList() }

    override fun dirtyThreads(): List<AskThread> =
        readableDatabase.query("threads", null, "dirty = 1", null, null, null, null).use { c -> generateSequence { if (c.moveToNext()) thread(c) else null }.toList() }

    override fun meta(key: String): String? =
        readableDatabase.query("meta", arrayOf("value"), "key = ?", arrayOf(key), null, null, null).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    override fun setMeta(key: String, value: String?) {
        if (value == null) writableDatabase.delete("meta", "key = ?", arrayOf(key))
        else writableDatabase.insertWithOnConflict("meta", null, ContentValues().apply { put("key", key); put("value", value) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    private fun thread(c: Cursor) = AskThread(
        ref = c.getString(c.getColumnIndexOrThrow("ref")),
        libraryId = c.getString(c.getColumnIndexOrThrow("library_id")),
        title = c.getString(c.getColumnIndexOrThrow("title")),
        updatedMs = c.getLong(c.getColumnIndexOrThrow("updated_ms")),
        messageCount = c.getInt(c.getColumnIndexOrThrow("message_count")),
        deleted = c.getInt(c.getColumnIndexOrThrow("deleted")) == 1,
        dirty = c.getInt(c.getColumnIndexOrThrow("dirty")) == 1,
    )

    private fun message(c: Cursor) = StoredMessage(
        threadRef = c.getString(c.getColumnIndexOrThrow("thread_ref")),
        ref = c.getString(c.getColumnIndexOrThrow("ref")),
        message = AskJson.fromJson(c.getString(c.getColumnIndexOrThrow("body"))).firstOrNull() ?: AskMessage(false, ""),
        atMs = c.getLong(c.getColumnIndexOrThrow("at_ms")),
        state = runCatching { StoredMessage.State.valueOf(c.getString(c.getColumnIndexOrThrow("state"))) }.getOrDefault(StoredMessage.State.SENT),
    )

    companion object {
        @Volatile private var instance: AskDb? = null
        fun get(context: Context): AskDb = instance ?: synchronized(this) { instance ?: AskDb(context.applicationContext).also { instance = it } }
    }
}
