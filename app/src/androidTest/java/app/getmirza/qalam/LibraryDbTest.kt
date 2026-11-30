package app.getmirza.qalam

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A pretend account: one source per fixed id, a feed of changes, and a switch that cuts the connection. */
class PretendAccount : SyncApi {
    val sources = LinkedHashMap<String, Remote>()
    private val feed = ArrayList<String>()
    var offline = false
    val puts = ArrayList<Pair<String, Payload>>()

    fun alive() = sources.values.filter { !it.deleted }

    override fun put(clientRef: String, payload: Payload, traceId: String): Remote {
        if (offline) throw java.io.IOException("no network")
        puts += clientRef to payload
        val id = sources.values.firstOrNull { it.clientRef == clientRef }?.id ?: "srv-${sources.size + 1}"
        val r = Remote(id, clientRef, payload.kind, "app", payload.title, payload.state ?: SyncState.SYNCED, payload.durationMs, null, emptyList(), payload.createdMs, false)
        sources[id] = r
        feed += id
        return r
    }

    override fun delete(serverId: String, traceId: String) {
        if (offline) throw java.io.IOException("no network")
        sources[serverId] = sources.getValue(serverId).copy(deleted = true)
        feed += serverId
    }

    override fun changes(cursor: String?, limit: Int, traceId: String): ChangesPage {
        if (offline) throw java.io.IOException("no network")
        val from = cursor?.toInt() ?: 0
        val to = minOf(feed.size, from + limit)
        return ChangesPage((from until to).map { sources.getValue(feed[it]) }, if (to > from) to.toString() else cursor, to < feed.size)
    }
}

class PretendLocal : LocalLibrary {
    override var signedIn = true
    override var enabled = true
    val items = ArrayList<LocalItem>()
    override fun snapshot() = items.toList()
}

/**
 * The real database on a device: the step from the old file (version 1, what 0.17.0 left on a phone) to the sync
 * columns, and the rules of removing a file. The sync engine itself is tested without a phone (LibrarySyncTest).
 * Run only on a test device: it replaces the app's own `library.db`.
 */
@RunWith(AndroidJUnit4::class)
class LibraryDbTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** The file as 0.17.0 made it, with one recording in it. */
    private fun oldDatabase() {
        context.deleteDatabase("library.db")
        val db = SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath("library.db"), null)
        db.execSQL("CREATE TABLE items (uid TEXT PRIMARY KEY, kind TEXT NOT NULL, library_id TEXT NOT NULL, media_id INTEGER UNIQUE, name TEXT NOT NULL, created_ms INTEGER NOT NULL, text_uri TEXT, server_task TEXT, updated_ms INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE events (id INTEGER PRIMARY KEY AUTOINCREMENT, item_uid TEXT NOT NULL, at_ms INTEGER NOT NULL, type TEXT NOT NULL, detail TEXT)")
        db.execSQL("INSERT INTO items VALUES ('11111111-aaaa', 'RECORDING', 'main', 5, 'ضبط قدیمی.ogg', 1000, 'content://x/1', 'task-1', 2000)")
        db.execSQL("INSERT INTO events (item_uid, at_ms, type) VALUES ('11111111-aaaa', 1, 'seen')")
        db.version = 1
        db.close()
        // The helper is a singleton per process; a fresh instance reads the file again.
        LibraryDb::class.java.getDeclaredField("instance").apply { isAccessible = true }.set(null, null)
    }

    @Test fun an_old_file_gets_the_sync_columns_and_keeps_its_rows() {
        oldDatabase()
        val db = LibraryDb.get(context)
        val row = db.syncRows().single()
        assertEquals("11111111-aaaa", row.uid)
        // The fixed id of an old recording is its row's id, and its file key follows its Android id.
        assertEquals("11111111-aaaa", row.clientRef)
        assertEquals("media:5", row.localKey)
        assertEquals("recording", row.kind)
        assertEquals("ضبط قدیمی.ogg", row.title)
        assertNull(row.serverId)
        // What 0.17.0 used still works.
        val old = db.find(5)!!
        assertEquals("11111111-aaaa", old.clientRef)
        assertEquals("task-1", old.serverTask)
        assertEquals(1, db.events("11111111-aaaa").size)
        db.setMeta("changes_cursor", "c1")
        assertEquals("c1", db.meta("changes_cursor"))
        db.setMeta("changes_cursor", null)
        assertNull(db.meta("changes_cursor"))
    }

    @Test fun another_account_keeps_the_files_but_not_the_old_accounts_entries_or_place() {
        oldDatabase()
        val db = LibraryDb.get(context)
        db.saveSync(db.syncRowByKey("media:5")!!.copy(serverId = "srv-5", pushedSig = "s", remoteState = SyncState.TEXT_READY, error = "x"))
        db.saveSync(SyncRow("u-srv", "ref-srv-0002", null, serverId = "srv-2", title = "فقط در حساب قبلی"))
        db.setMeta(SqliteSyncStore.CURSOR, "c9")
        db.setMeta(SqliteSyncStore.PULLED, "1")
        db.forgetAccount()
        val row = db.syncRows().single()
        // The file here stays, with its fixed id; nothing ties it to the old account.
        assertEquals("media:5", row.localKey)
        assertEquals("11111111-aaaa", row.clientRef)
        assertNull(row.serverId)
        assertNull(row.pushedSig)
        assertNull(row.remoteState)
        assertNull(row.error)
        assertNull(db.meta(SqliteSyncStore.CURSOR))
        assertNull(db.meta(SqliteSyncStore.PULLED))
        // The recording's own text record is not touched.
        assertEquals("task-1", db.find(5)!!.serverTask)
    }

    @Test fun signing_in_as_another_account_resets_the_record_once_and_the_same_account_keeps_it() {
        oldDatabase()
        val db = LibraryDb.get(context)
        val prefs = Prefs(context)
        val before = prefs.userId to prefs.dataOwner
        try {
            prefs.userId = "acct-a"; prefs.dataOwner = ""
            AccountData.claim(context)
            assertEquals("acct-a", prefs.dataOwner)
            db.saveSync(SyncRow("u-srv", "ref-srv-0002", null, serverId = "srv-2", title = "فقط در حساب الف"))
            // Signed out and back in as the same account: nothing changes.
            prefs.userId = ""; AccountData.claim(context)
            prefs.userId = "acct-a"; AccountData.claim(context)
            assertEquals(2, db.syncRows().size)
            // Another account: the old account's entry goes, the file here stays.
            prefs.userId = "acct-b"; AccountData.claim(context)
            assertEquals("acct-b", prefs.dataOwner)
            assertEquals(listOf("media:5"), db.syncRows().map { it.localKey })
        } finally {
            prefs.userId = before.first; prefs.dataOwner = before.second
        }
    }

    @Test fun a_row_is_saved_read_and_updated_in_place() {
        oldDatabase()
        val db = LibraryDb.get(context)
        val row = SyncRow("u-new", "ref-new-0001", "source:9", kind = "link", title = "سایت", createdMs = 5000, serverId = "srv-1", remoteState = SyncState.TEXT_READY, taskRefs = listOf("link:t1", "ocr:t2"))
        db.saveSync(row)
        val read = db.syncRowByKey("source:9")!!
        assertEquals(row, read.copy(durationMs = null))
        db.saveSync(read.copy(title = "سایت دو", pushedSig = "sig"))
        assertEquals(2, db.syncRows().size)
        assertEquals("سایت دو", db.syncRowByKey("source:9")!!.title)
        assertEquals("sig", db.syncRowByKey("source:9")!!.pushedSig)
        // An entry only in the account has no file key and no media id.
        db.saveSync(SyncRow("u-srv", "ref-srv-0002", null, serverId = "srv-2", title = "فقط سرور"))
        assertEquals(3, db.syncRows().size)
        db.removeSync("u-srv")
        assertEquals(2, db.syncRows().size)
    }

    @Test fun a_file_the_account_knows_is_kept_as_a_mark_when_removed_and_one_it_never_knew_is_not() {
        oldDatabase()
        val db = LibraryDb.get(context)
        // Known to the account.
        db.saveSync(db.syncRowByKey("media:5")!!.copy(serverId = "srv-5", pushedSig = "s"))
        db.forget(5)
        val mark = db.syncRows().single()
        assertTrue(mark.tombstone)
        assertNull(mark.localKey)
        assertNull(db.find(5))
        // A copy prepared before the removal cannot bring the entry back.
        db.saveSync(mark.copy(tombstone = false, localKey = "media:5", title = "زنده شد"))
        assertTrue(db.syncRows().single().tombstone)
        assertNull(db.syncRows().single().localKey)
        db.removeSync(mark.uid)
        // Never sent anywhere.
        db.saveSync(SyncRow("u-local", "ref-local-0003", "media:6", title = "محلی"))
        db.forgetKey("media:6")
        assertTrue(db.syncRows().isEmpty())
    }

    @Test fun asking_for_a_text_marks_the_file_as_possibly_known_and_gives_a_stable_id() {
        oldDatabase()
        val db = LibraryDb.get(context)
        val a = db.refForTask("source:3", "document", "سند", 7000)
        val b = db.refForTask("source:3", "document", "سند", 7000)
        assertEquals(a, b)
        assertTrue(Regex("^[A-Za-z0-9._:-]{8,80}\$").matches(a))
        db.forgetKey("source:3")
        // A text task carried the id, so the account may know it: the mark stays to tell the account.
        val mark = db.syncRows().single { it.clientRef == a }
        assertTrue(mark.tombstone)
        assertTrue(mark.usedOnServer)
        // An entry the user takes out of the list when it has no file.
        db.saveSync(SyncRow("u-srv", "ref-srv-0004", null, serverId = "srv-9", title = "x"))
        db.tombstoneRow("u-srv")
        assertTrue(db.syncRows().single { it.uid == "u-srv" }.tombstone)
    }

    @Test fun the_accounts_nulls_are_nulls_on_this_android() {
        val page = ChangesPage.fromJson(org.json.JSONObject("""{"items":[{"id":"9","client_ref":null,"kind":"voice","origin":"telegram","title":"ویس","state":"text_ready","duration_ms":null,"media_ref":null,"task_refs":[],"created_at":"2026-11-07T10:00:00","deleted":false}],"next_cursor":null,"has_more":false}"""))
        val r = page.items.single()
        // On Android a plain optString would turn JSON null into the word "null".
        assertNull(r.clientRef)
        assertNull(r.mediaRef)
        assertNull(page.nextCursor)
        assertTrue(r.createdMs > 0)
    }

    @Test fun the_possibly_known_mark_is_kept_in_the_database() {
        oldDatabase()
        val db = LibraryDb.get(context)
        db.saveSync(db.syncRowByKey("media:5")!!.copy(usedOnServer = true))
        assertTrue(db.syncRowByKey("media:5")!!.usedOnServer)
        // A later write from a copy that does not know the mark cannot clear it.
        db.saveSync(db.syncRowByKey("media:5")!!.copy(usedOnServer = false, title = "ضبط قدیمی"))
        assertTrue(db.syncRowByKey("media:5")!!.usedOnServer)
        // The file name column (with its extension) is not rewritten by the sync.
        assertEquals("ضبط قدیمی.ogg", db.find(5)!!.name)
    }

    @Test fun two_rows_cannot_claim_the_same_file_or_the_same_fixed_id() {
        oldDatabase()
        val db = LibraryDb.get(context)
        db.saveSync(SyncRow("u-a", "ref-dup-0005", "source:1", title = "الف"))
        // The second is refused quietly, not by crashing; the first stays.
        db.saveSync(SyncRow("u-b", "ref-dup-0006", "source:1", title = "ب"))
        db.saveSync(SyncRow("u-c", "ref-dup-0005", "source:2", title = "ج"))
        assertEquals(listOf("u-a"), db.syncRows().filter { it.uid != "11111111-aaaa" }.map { it.uid })
    }

    @Test fun the_sync_runs_against_the_real_database_and_a_second_run_sends_nothing() {
        oldDatabase()
        val db = LibraryDb.get(context)
        val account = PretendAccount()
        val local = PretendLocal()
        local.items += LocalItem("media:5", "recording", "ضبط قدیمی", 1000, 60_000, FileStatus.NONE)
        local.items += LocalItem("source:7", "link", "سایت", 2000, null, FileStatus.READY)
        val sync = LibrarySync(SqliteSyncStore(db), account, local)
        assertEquals(LibrarySync.Outcome.DONE, sync.run())
        assertEquals(2, account.alive().size)
        assertEquals(2, account.puts.size)
        // The old recording's fixed id is the one it always had.
        assertTrue(account.puts.any { it.first == "11111111-aaaa" })
        assertTrue(db.syncRows().all { it.serverId != null })
        assertEquals(LibrarySync.Outcome.DONE, sync.run())
        assertEquals(2, account.puts.size)
        assertNotNull(db.meta("changes_cursor"))
        assertEquals("1", db.meta("pulled_once"))
        assertFalse(account.alive().any { it.title.isEmpty() })
        // Offline later: nothing breaks, nothing is lost.
        account.offline = true
        local.items.add(LocalItem("media:8", "recording", "تازه", 3000, 1000, FileStatus.NONE))
        assertEquals(LibrarySync.Outcome.LATER, sync.run())
        account.offline = false
        assertEquals(LibrarySync.Outcome.DONE, sync.run())
        assertEquals(3, account.alive().size)
    }

}
