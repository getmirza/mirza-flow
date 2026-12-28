package app.getmirza.qalam

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The library sync, run against a pretend account: no network, no phone. */
class LibrarySyncTest {
    // ---- the pretend parts ----------------------------------------------------------------------------

    class MemoryStore : SyncStore {
        val map = LinkedHashMap<String, SyncRow>()
        override fun rows() = map.values.toList()
        override fun save(row: SyncRow) { map[row.uid] = row }
        override fun remove(uid: String) { map.remove(uid) }
        override fun rowByKey(key: String) = map.values.firstOrNull { it.localKey == key }
        override var cursor: String? = null
        override var pulledOnce = false
    }

    /** The account. Keeps one source per fixed id, a feed of changes with a cursor, and can lose the connection. */
    class FakeAccount : SyncApi {
        val sources = LinkedHashMap<String, Remote>()
        private val feed = ArrayList<String>()
        private var next = 1
        var offline = false
        var loseResponses = 0
        var failPut: ((String) -> Throwable?)? = null
        var failChanges: Throwable? = null
        var pageSize = 200
        val puts = ArrayList<Pair<String, Payload>>()
        val deletes = ArrayList<String>()
        val traces = ArrayList<String>()

        fun seed(ref: String?, title: String, createdMs: Long, durationMs: Long? = 60_000, kind: String = "recording", state: SyncState = SyncState.TEXT_READY, tasks: List<String> = emptyList(), origin: String = "app"): Remote {
            val id = "srv-${next++}"
            val r = Remote(id, ref, kind, origin, title, state, durationMs, null, tasks, createdMs, false)
            sources[id] = r
            feed += id
            return r
        }

        /** Another device (or the library page) changed the source: it appears in the feed again. */
        fun change(id: String, edit: (Remote) -> Remote) {
            sources[id] = edit(sources.getValue(id))
            feed += id
        }

        fun markDeleted(id: String) {
            sources[id] = sources.getValue(id).copy(deleted = true)
            feed += id
        }

        private fun check(trace: String) {
            traces += trace
            if (offline) throw IOException("no network")
        }

        override fun put(clientRef: String, payload: Payload, traceId: String): Remote {
            check(traceId)
            failPut?.invoke(clientRef)?.let { throw it }
            puts += clientRef to payload
            val existing = sources.values.firstOrNull { it.clientRef == clientRef }
            val id = existing?.id ?: "srv-${next++}"
            val merged = Remote(
                id, clientRef, payload.kind, "app", payload.title.ifEmpty { existing?.title.orEmpty() }, payload.state ?: existing?.state ?: SyncState.SYNCED,
                payload.durationMs ?: existing?.durationMs, existing?.mediaRef, existing?.taskRefs.orEmpty(), payload.createdMs, deleted = false,
            )
            sources[id] = merged
            feed += id
            // The answer is lost on the way back: the account has the change, the phone does not know.
            if (loseResponses > 0) { loseResponses--; throw IOException("connection reset") }
            return merged
        }

        override fun delete(serverId: String, traceId: String) {
            check(traceId)
            val r = sources[serverId] ?: throw ApiException(404, "gone")
            deletes += serverId
            sources[serverId] = r.copy(deleted = true)
            feed += serverId
        }

        override fun changes(cursor: String?, limit: Int, traceId: String): ChangesPage {
            check(traceId)
            failChanges?.let { throw it }
            val from = cursor?.toInt() ?: 0
            val to = minOf(feed.size, from + minOf(limit, pageSize))
            val items = (from until to).map { sources.getValue(feed[it]) }
            return ChangesPage(items, if (to > from) to.toString() else cursor, to < feed.size)
        }

        fun alive() = sources.values.filter { !it.deleted }
    }

    class FakeLocal : LocalLibrary {
        override var signedIn = true
        override var enabled = true
        val items = ArrayList<LocalItem>()
        override fun snapshot() = items.toList()
    }

    private class Rig {
        val store = MemoryStore()
        val account = FakeAccount()
        val local = FakeLocal()
        val events = ArrayList<Pair<String, Map<String, Any?>>>()
        private var refs = 0
        private var traces = 0
        val sync = LibrarySync(store, account, local, { name, trace, data -> events += name to (data + ("trace" to trace)) }, { "ref-%04d".format(++refs) }, { "trace-${++traces}" })
    }

    private fun recording(id: Long, title: String = "ضبط $id", at: Long = 1_000_000L * id, ms: Long? = 60_000, text: FileStatus = FileStatus.NONE) =
        LocalItem("media:$id", "recording", title, at, ms, text)

    // ---- libraries ---------------------------------------------------------------------------------------

    @Test fun `the library an entry lives in comes from the account and later sends do not undo it`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.sync.run()
        val id = rig.store.rowByKey("media:1")!!.serverId!!
        rig.account.change(id) { it.copy(libraryId = "lib-work") }
        rig.sync.run()
        assertEquals("lib-work", rig.store.rowByKey("media:1")!!.libraryId)
        // A later send (the title changed on the phone) carries no library: the move stays.
        rig.local.items[0] = recording(1, title = "عنوان تازه")
        rig.sync.run()
        assertEquals("lib-work", rig.store.rowByKey("media:1")!!.libraryId)
        assertTrue(rig.account.puts.all { it.second.toJson().optString("library_id", "").isEmpty() })
    }

    @Test fun `an entry only in the account carries its library from the first pull`() {
        val rig = Rig()
        val r = rig.account.seed(null, "ویس تلگرام", 5_000_000L, kind = "voice", origin = "telegram")
        rig.account.change(r.id) { it.copy(libraryId = "lib-work") }
        rig.sync.run()
        assertEquals("lib-work", rig.store.rows().single { it.serverId == r.id }.libraryId)
    }

    @Test fun `the account's library id is read from a source`() {
        val remote = Remote.fromJson(JSONObject("""{"id":"s1","client_ref":null,"kind":"link","origin":"web","title":"t","state":"text_ready","library_id":"lib-9","task_refs":[],"created_at":"2026-11-08T10:00:00Z","deleted":false}"""))
        assertEquals("lib-9", remote.libraryId)
        assertNull(Remote.fromJson(JSONObject("""{"id":"s2","kind":"link","title":"t","library_id":null,"created_at":"2026-11-08T10:00:00Z"}""")).libraryId)
    }

    // ---- the first send ---------------------------------------------------------------------------------

    @Test fun `a new recording is sent once and never again`() {
        val rig = Rig()
        rig.local.items += recording(1)
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        assertEquals(1, rig.account.puts.size)
        assertEquals(1, rig.account.alive().size)
        val row = rig.store.rowByKey("media:1")!!
        assertNotNull(row.serverId)
        // Nothing changed: the next runs send nothing.
        rig.sync.run(); rig.sync.run()
        assertEquals(1, rig.account.puts.size)
    }

    @Test fun `without internet nothing is lost and the next run sends it`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.local.items += recording(2)
        rig.account.offline = true
        assertEquals(LibrarySync.Outcome.LATER, rig.sync.run())
        assertEquals(0, rig.account.puts.size)
        // Back online, in a new process (same stored rows): both go, once each.
        rig.account.offline = false
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        assertEquals(2, rig.account.alive().size)
    }

    @Test fun `a lost answer does not make a second copy`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.account.loseResponses = 1
        assertEquals(LibrarySync.Outcome.LATER, rig.sync.run())
        // The account has it; the phone never heard. Sending again uses the same fixed id.
        assertEquals(1, rig.account.alive().size)
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        assertEquals(1, rig.account.alive().size)
        assertNotNull(rig.store.rowByKey("media:1")!!.serverId)
    }

    @Test fun `a sent file is marked as possibly known so a removal reaches the account`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.account.loseResponses = 1
        rig.sync.run()
        val row = rig.store.rowByKey("media:1")!!
        assertNull(row.serverId)
        assertTrue(row.usedOnServer)
    }

    @Test fun `a rename is sent and an unchanged file is not`() {
        val rig = Rig()
        rig.local.items += recording(1, title = "قدیمی")
        rig.sync.run()
        rig.local.items[0] = recording(1, title = "جدید")
        rig.sync.run()
        assertEquals(2, rig.account.puts.size)
        assertEquals("جدید", rig.account.alive().single().title)
        rig.sync.run()
        assertEquals(2, rig.account.puts.size)
    }

    @Test fun `the text states are sent as the text moves`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.sync.run()
        assertEquals(SyncState.SYNCED, rig.account.puts.last().second.state)
        rig.local.items[0] = recording(1, text = FileStatus.WORKING)
        rig.sync.run()
        assertEquals(SyncState.TEXT_PENDING, rig.account.puts.last().second.state)
        rig.local.items[0] = (rig.local.items[0]).copy(uploading = true)
        rig.sync.run()
        assertEquals(SyncState.UPLOADING, rig.account.puts.last().second.state)
        rig.local.items[0] = recording(1, text = FileStatus.READY)
        rig.sync.run()
        assertEquals(SyncState.TEXT_READY, rig.account.puts.last().second.state)
        rig.local.items[0] = recording(1, text = FileStatus.FAILED)
        rig.sync.run()
        assertEquals(SyncState.FAILED, rig.account.puts.last().second.state)
    }

    @Test fun `a file with no text here keeps the text state the account already has`() {
        val rig = Rig()
        val seeded = rig.account.seed("ref-x", "ضبط ۱", 1_000_000, 60_000, state = SyncState.TEXT_READY)
        rig.local.items += recording(1, title = "ضبط ۱", at = 1_000_000)
        rig.sync.run()
        // It matched the account's entry; nothing may set it back to «synced».
        assertEquals(SyncState.TEXT_READY, rig.account.sources.getValue(seeded.id).state)
        assertTrue(rig.account.puts.all { it.second.state == null })
    }

    // ---- a reinstall and a new phone --------------------------------------------------------------------------

    @Test fun `after a reinstall the files take the entries the account already has`() {
        val rig = Rig()
        rig.account.seed("old-ref-1", "ضبط ۱", 1_000_000, 61_000)
        rig.account.seed("old-ref-2", "جلسه کاری", 5_000_000, 120_000)
        // The app forgot everything; the same two files are on the phone.
        rig.local.items += recording(7, title = "ضبط ۱", at = 1_000_500, ms = 60_500)
        rig.local.items += recording(8, title = "جلسه کاری", at = 5_000_000, ms = 120_000)
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        assertEquals(2, rig.account.alive().size)
        assertEquals("old-ref-1", rig.store.rowByKey("media:7")!!.clientRef)
        assertEquals("old-ref-2", rig.store.rowByKey("media:8")!!.clientRef)
        assertEquals(2, rig.store.rows().size)
    }

    @Test fun `entries without a file here are server only, and come back when the file does`() {
        val rig = Rig()
        rig.account.seed("old-ref-1", "ضبط ۱", 1_000_000)
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        val row = rig.store.rows().single()
        assertNull(row.localKey)
        assertEquals("old-ref-1", row.clientRef)
        assertEquals("ضبط ۱", row.title)
        assertTrue(rig.events.any { it.first == "library_rebuilt" })
        // The permission is given later and the file appears: it takes the entry, no second one is made.
        rig.local.items += recording(3, title = "ضبط ۱", at = 1_000_000)
        rig.sync.run()
        assertEquals(1, rig.store.rows().size)
        assertEquals("media:3", rig.store.rows().single().localKey)
        assertEquals(1, rig.account.alive().size)
    }

    @Test fun `an uncertain match is not taken, nothing is lost`() {
        val rig = Rig()
        rig.account.seed("a", "ضبط", 1_000_000)
        rig.account.seed("b", "ضبط", 1_000_100)
        rig.local.items += recording(1, title = "ضبط", at = 1_000_050)
        rig.sync.run()
        // Two equally good entries: the file gets its own, and both of the account's stay.
        assertEquals(3, rig.account.alive().size)
        assertEquals(3, rig.store.rows().size)
    }

    @Test fun `nothing is sent before the account was read`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.account.failChanges = IOException("down")
        assertEquals(LibrarySync.Outcome.LATER, rig.sync.run())
        assertTrue(rig.account.puts.isEmpty())
        assertFalse(rig.store.pulledOnce)
        rig.account.failChanges = null
        rig.sync.run()
        assertEquals(1, rig.account.puts.size)
        assertTrue(rig.store.pulledOnce)
    }

    // ---- the feed ----------------------------------------------------------------------------------------

    @Test fun `pages are read in order, the cursor is kept and repeats change nothing`() {
        val rig = Rig()
        rig.account.pageSize = 2
        repeat(5) { rig.account.seed("r$it", "ضبط $it", 1_000_000L * it) }
        rig.sync.run()
        assertEquals(5, rig.store.rows().size)
        assertEquals("5", rig.store.cursor)
        // The same change comes again (the feed may repeat): still five rows.
        rig.account.markDeleted("srv-1"); rig.account.sources["srv-1"] = rig.account.sources.getValue("srv-1").copy(deleted = false)
        rig.sync.run()
        assertEquals(5, rig.store.rows().size)
    }

    @Test fun `another device taking an entry out removes only the pointer`() {
        val rig = Rig()
        val gone = rig.account.seed("g", "فقط سرور", 1_000_000)
        val kept = rig.account.seed("k", "روی گوشی", 2_000_000)
        rig.local.items += recording(1, title = "روی گوشی", at = 2_000_000)
        rig.sync.run()
        assertEquals(2, rig.store.rows().size)
        rig.account.markDeleted(gone.id)
        rig.account.markDeleted(kept.id)
        rig.sync.run()
        // The pointer without a file is gone; the file on this phone stays and is not sent again.
        val row = rig.store.rows().single()
        assertEquals("media:1", row.localKey)
        assertTrue(row.remoteDeleted)
        val before = rig.account.puts.size
        rig.local.items[0] = recording(1, title = "روی گوشی", at = 2_000_000, text = FileStatus.READY)
        rig.sync.run()
        assertEquals(before, rig.account.puts.size)
    }

    // ---- removing from the library ---------------------------------------------------------------------------

    @Test fun `removing a file tells the account once and then forgets the row`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.sync.run()
        val row = rig.store.rowByKey("media:1")!!
        // The user deletes it in the app.
        rig.store.save(row.copy(localKey = null, tombstone = true))
        rig.local.items.clear()
        rig.sync.run()
        assertEquals(listOf(row.serverId), rig.account.deletes)
        assertTrue(rig.store.rows().isEmpty())
        rig.sync.run()
        assertEquals(1, rig.account.deletes.size)
    }

    @Test fun `a removal made offline is told when the connection is back`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.sync.run()
        val row = rig.store.rowByKey("media:1")!!
        rig.store.save(row.copy(localKey = null, tombstone = true))
        rig.local.items.clear()
        rig.account.offline = true
        assertEquals(LibrarySync.Outcome.LATER, rig.sync.run())
        assertEquals(1, rig.store.rows().size)
        rig.account.offline = false
        rig.sync.run()
        assertTrue(rig.store.rows().isEmpty())
        assertTrue(rig.account.sources.getValue(row.serverId!!).deleted)
    }

    @Test fun `a file removed after a text task was started is found and removed in the account`() {
        val rig = Rig()
        // A text task carried this id, so the account may have an entry the phone never heard about.
        rig.store.save(SyncRow(uid = "u1", clientRef = "ref-task", localKey = null, tombstone = true, usedOnServer = true, kind = "recording"))
        rig.sync.run()
        assertEquals(1, rig.account.deletes.size)
        assertTrue(rig.store.rows().isEmpty())
    }

    @Test fun `a removal the account never knew leaves nothing to send`() {
        val rig = Rig()
        rig.store.save(SyncRow(uid = "u1", clientRef = "ref-x", localKey = null, tombstone = true))
        rig.sync.run()
        assertTrue(rig.account.deletes.isEmpty())
        assertTrue(rig.account.puts.isEmpty())
        assertTrue(rig.store.rows().isEmpty())
    }

    @Test fun `an entry already gone in the account is not an error`() {
        val rig = Rig()
        rig.store.save(SyncRow(uid = "u1", clientRef = "r", localKey = null, serverId = "srv-404", tombstone = true))
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        assertTrue(rig.store.rows().isEmpty())
    }

    // ---- who may sync, and failures -----------------------------------------------------------------------------

    @Test fun `with syncing off nothing is sent or read`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.local.enabled = false
        assertEquals(LibrarySync.Outcome.OFF, rig.sync.run())
        assertTrue(rig.account.traces.isEmpty())
        assertTrue(rig.store.rows().isEmpty())
    }

    @Test fun `signed out nothing is tried`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.local.signedIn = false
        assertEquals(LibrarySync.Outcome.SIGNED_OUT, rig.sync.run())
        assertTrue(rig.account.traces.isEmpty())
    }

    @Test fun `an expired sign-in stops the run and keeps the rows`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.account.failPut = { ApiException(401, "no") }
        assertEquals(LibrarySync.Outcome.SIGNED_OUT, rig.sync.run())
        rig.account.failPut = null
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        assertEquals(1, rig.account.alive().size)
    }

    @Test fun `a busy server stops the run with everything kept`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.account.failPut = { ApiException(503, "busy") }
        assertEquals(LibrarySync.Outcome.LATER, rig.sync.run())
        rig.account.failPut = null
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        assertEquals(1, rig.account.alive().size)
    }

    @Test fun `a refused file does not hold the others back and is not retried until it changes`() {
        val rig = Rig()
        rig.local.items += recording(1, title = "بد")
        rig.local.items += recording(2, title = "خوب")
        // The first file's fixed id is the engine's second made id (the first is the row's own).
        rig.account.failPut = { if (it == "ref-0002") ApiException(422, "bad") else null }
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        // Which file got which fixed id is the run's order; one of the two was refused and the other went through.
        assertEquals(1, rig.account.alive().size)
        val calls = rig.account.puts.size
        rig.sync.run()
        assertEquals(calls, rig.account.puts.size)
    }

    @Test fun `a file for processing only is never listed`() {
        val rig = Rig()
        rig.local.items += recording(1).copy(processOnly = true)
        rig.sync.run()
        assertTrue(rig.account.puts.isEmpty())
    }

    @Test fun `every call of a run carries the run's trace id`() {
        val rig = Rig()
        rig.local.items += recording(1)
        rig.sync.run()
        assertTrue(rig.account.traces.isNotEmpty())
        assertEquals(1, rig.account.traces.toSet().size)
        assertTrue(rig.events.map { it.first }.containsAll(listOf("library_sync_started", "library_sync_done")))
        assertTrue(rig.events.all { it.second["trace"] == rig.account.traces.first() })
    }

    @Test fun `a failed run is logged with its reason`() {
        val rig = Rig()
        rig.account.offline = true
        rig.sync.run()
        val failed = rig.events.single { it.first == "library_sync_failed" }
        assertEquals("network", failed.second["reason"])
    }

    // ---- the plain rules -----------------------------------------------------------------------------------

    @Test fun `what a file shows`() {
        val synced = SyncRow("u", "r", "media:1", serverId = "s", pushedSig = "x")
        assertEquals(SyncState.SERVER_ONLY, SyncRules.display(synced, FileStatus.NONE, false, fileHere = false))
        assertEquals(SyncState.FAILED, SyncRules.display(synced, FileStatus.FAILED, false, true))
        assertEquals(SyncState.UPLOADING, SyncRules.display(synced, FileStatus.WORKING, true, true))
        assertEquals(SyncState.TEXT_PENDING, SyncRules.display(synced, FileStatus.WORKING, false, true))
        assertEquals(SyncState.TEXT_READY, SyncRules.display(synced, FileStatus.READY, false, true))
        assertEquals(SyncState.SYNCED, SyncRules.display(synced, FileStatus.NONE, false, true))
        assertEquals(SyncState.LOCAL_ONLY, SyncRules.display(null, FileStatus.NONE, false, true))
        assertEquals(SyncState.LOCAL_ONLY, SyncRules.display(synced.copy(serverId = null), FileStatus.NONE, false, true))
    }

    @Test fun `names that differ only in spelling are the same name`() {
        val c = SyncRow("u", "r", null, serverId = "s", title = "جلسه ي كاري", createdMs = 1000, durationMs = 5000)
        val item = LocalItem("media:1", "recording", "جلسه‌ی  کاری", 1000, 5000, FileStatus.NONE)
        assertNull(SyncRules.match(item, listOf(c.copy(title = "چیز دیگر"))))
        assertEquals(c, SyncRules.match(item.copy(title = "جلسه ی کاری"), listOf(c)))
    }

    @Test fun `an entry from the bot cannot be taken by a file`() {
        val bot = SyncRow("u", null, null, serverId = "s", title = "ویس", createdMs = 1000, durationMs = 5000)
        assertNull(SyncRules.match(LocalItem("media:1", "recording", "ویس", 1000, 5000, FileStatus.NONE), listOf(bot)))
    }

    @Test fun `the account's times are read with or without a zone`() {
        val z = Remote.parseTime("2026-11-07T10:00:00.123Z")
        assertEquals(z, Remote.parseTime("2026-11-07T10:00:00.123+00:00"))
        assertEquals(z, Remote.parseTime("2026-11-07T10:00:00.123000"))
        assertEquals(0, Remote.parseTime("nonsense"))
        assertEquals(0, Remote.parseTime(""))
    }

    @Test fun `a source and a page are read from the account's answer`() {
        val page = ChangesPage.fromJson(JSONObject("""{"items":[{"id":"1","client_ref":"abc12345","library_id":"L","kind":"voice","origin":"telegram","title":"سلام","state":"text_ready","duration_ms":4000,"language":null,"media_ref":"https://x/f/1","task_refs":[{"kind":"transcribe","uid":"t1"}],"created_at":"2026-11-07T10:00:00Z","updated_at":"2026-11-07T10:00:01Z","deleted":false}],"next_cursor":"c1","has_more":true}"""))
        val r = page.items.single()
        assertEquals("abc12345", r.clientRef)
        assertEquals(SyncState.TEXT_READY, r.state)
        assertEquals(listOf("transcribe:t1"), r.taskRefs)
        assertEquals(4000L, r.durationMs)
        assertTrue(page.hasMore)
        assertEquals("c1", page.nextCursor)
        assertEquals(FileKind.RECORDING, SyncRules.listKind(r.kind))
        assertEquals(FileKind.DOCUMENT, SyncRules.listKind("file"))
        assertEquals(FileKind.LINK, SyncRules.listKind("link"))
    }

    @Test fun `an entry made in the bot has no fixed id and no addresses`() {
        val page = ChangesPage.fromJson(JSONObject("""{"items":[{"id":"9","client_ref":null,"library_id":"L","kind":"voice","origin":"telegram","title":"ویس","state":"text_ready","duration_ms":null,"language":null,"media_ref":null,"task_refs":[],"created_at":"2026-11-07T10:00:00","updated_at":"2026-11-07T10:00:01","deleted":false}],"next_cursor":null,"has_more":false}"""))
        val r = page.items.single()
        assertNull(r.clientRef)
        assertNull(r.mediaRef)
        assertNull(r.durationMs)
        assertNull(page.nextCursor)
        assertEquals("telegram", r.origin)
        assertTrue(r.createdMs > 0)
    }

    private fun entry(sync: SyncState?, kind: FileKind = FileKind.RECORDING) = FileEntry(kind, "x", 0, sync = sync)

    @Test fun `home says what the library holds and where it stands`() {
        val items = listOf(entry(SyncState.SYNCED), entry(SyncState.TEXT_READY), entry(SyncState.SERVER_ONLY))
        val dictation = entry(null, FileKind.DICTATION)
        assertNull(LibrarySummary.line(emptyList(), signedIn = true, syncOn = true))
        assertNull(LibrarySummary.line(listOf(dictation), signedIn = true, syncOn = true))
        val line = { signedIn: Boolean, on: Boolean, list: List<FileEntry> -> LibrarySummary.line(list, signedIn, on)!! }
        assertTrue(line(false, true, items).endsWith("فقط روی گوشی"))
        assertTrue(line(true, false, items).endsWith("همگام‌سازی خاموش"))
        assertTrue(line(true, true, items).endsWith("همگام‌شده"))
        assertTrue(line(true, true, items + entry(SyncState.LOCAL_ONLY)).endsWith("۱ پرونده منتظر ارسال"))
        // Keyboard dictations are not library files and are not counted.
        assertTrue(line(true, true, items + dictation).contains("۳ پرونده"))
    }

    @Test fun `the payload carries only what is known`() {
        val json = Payload("recording", "", 1_000, null, null).toJson()
        assertFalse(json.has("title"))
        assertFalse(json.has("state"))
        assertFalse(json.has("duration_ms"))
        assertEquals("1970-01-01T00:00:01Z", json.getString("created_at"))
        assertEquals(200, Payload("recording", "x".repeat(500), 0, 1, SyncState.SYNCED).toJson().getString("title").length)
    }
}
