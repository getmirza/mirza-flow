package app.getmirza.qalam

import app.getmirza.library.DownloadResult
import app.getmirza.library.FileState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** «دانلود روی گوشی»: what is downloaded, that it happens once, and that the account's entry stays one entry and unchanged. */
class RemoteDownloadTest {
    private class Rig {
        val store = LibrarySyncTest.MemoryStore()
        val account = LibrarySyncTest.FakeAccount()
        val local = LibrarySyncTest.FakeLocal()
        private var refs = 0
        val sync = LibrarySync(store, account, local, { _, _, _ -> }, { "ref-%04d".format(++refs) }, { "trace" })

        fun here() = local.items.mapTo(HashSet()) { it.key }
        fun onlyInAccount() = RemoteDownload.onlyInAccount(store.rows(), here())

        /** What the download does to the phone's record once the text file is written: the file, and its entry's link to it. */
        fun download(row: SyncRow, id: Long, title: String = row.title): SourceItem {
            val item = RemoteDownload.source(id, row, title, "content://text/$id")
            store.save(row.copy(localKey = "source:$id", pushedSig = RemoteDownload.sentSignature(row, item)))
            local.items += SyncRules.local(item)
            return item
        }
    }

    private fun remoteRow(state: SyncState? = SyncState.TEXT_READY, uid: String = "u1", key: String? = null) =
        SyncRow(uid, "ref-$uid", key, serverId = "srv-$uid", kind = "recording", title = "جلسه", createdMs = 1_000, remoteState = state)

    // ---- once only ----------------------------------------------------------------------------------------

    @Test fun `an entry only in the account is fetched, and one already on the phone is not fetched again`() {
        val row = remoteRow()
        assertEquals(RemoteDownload.Plan.Fetch("srv-u1"), RemoteDownload.plan(row, here = { false }))
        // The second tap: the entry already has its file here.
        val downloaded = row.copy(localKey = "source:7")
        assertEquals(RemoteDownload.Plan.Already("source:7"), RemoteDownload.plan(downloaded, here = { it == "source:7" }))
        // Its file was deleted from the phone since: it can be downloaded again.
        assertEquals(RemoteDownload.Plan.Fetch("srv-u1"), RemoteDownload.plan(downloaded, here = { false }))
    }

    @Test fun `an entry that left the library is not downloaded`() {
        assertEquals(RemoteDownload.Plan.Gone, RemoteDownload.plan(null, here = { false }))
        assertEquals(RemoteDownload.Plan.Gone, RemoteDownload.plan(remoteRow().copy(tombstone = true), here = { false }))
        assertEquals(RemoteDownload.Plan.Gone, RemoteDownload.plan(remoteRow().copy(remoteDeleted = true), here = { false }))
    }

    // ---- one entry, before and after, on the phone and in the account ------------------------------------------

    @Test fun `a downloaded entry is listed once and the account is sent nothing`() {
        val rig = Rig()
        val remote = rig.account.seed("ref-a", "ضبط 2026-10-31 15.10", 1_700_000_123_456, kind = "recording")
        rig.sync.run()
        val row = rig.onlyInAccount().single()

        rig.download(row, id = 50, title = "ضبط ۹ آبان، ۱۵:۱۰")
        rig.sync.run()
        rig.sync.run()

        assertTrue("it is no longer «فقط روی سرور»", rig.onlyInAccount().isEmpty())
        val linked = rig.store.rows().single()
        assertEquals("source:50", linked.localKey)
        assertEquals(remote.id, linked.serverId)
        assertEquals("ref-a", linked.clientRef)
        // The account still has the one entry, exactly as it was (a recording, its own title and time).
        assertTrue(rig.account.puts.isEmpty())
        assertEquals(listOf(remote), rig.account.alive())
        assertTrue(rig.account.deletes.isEmpty())
    }

    @Test fun `renaming a downloaded file tells the account the new name and nothing else about what it is`() {
        val rig = Rig()
        rig.account.seed("ref-a", "جلسه", 1_000_000, kind = "recording")
        rig.sync.run()
        val item = rig.download(rig.onlyInAccount().single(), id = 50)
        rig.sync.run()

        rig.local.items[0] = SyncRules.local(item.copy(title = "جلسه‌ی بودجه", userTitle = true))
        rig.sync.run()

        val (ref, sent) = rig.account.puts.single()
        assertEquals("ref-a", ref)
        assertEquals("جلسه‌ی بودجه", sent.title)
        assertEquals("the account's entry stays a recording", "recording", sent.kind)
        assertEquals(1, rig.account.alive().size)
    }

    @Test fun `a file the bot made has no fixed id, so its downloaded copy is never sent and makes no second entry`() {
        val rig = Rig()
        val voice = rig.account.seed(null, "ویس تلگرام", 5_000_000, kind = "voice", origin = "telegram")
        rig.sync.run()
        val item = rig.download(rig.onlyInAccount().single(), id = 60)
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())
        // Even a change on the phone cannot be sent by id; the sync must go on for the other files.
        rig.local.items[0] = SyncRules.local(item.copy(title = "نام تازه"))
        rig.local.items += LocalItem("media:1", "recording", "ضبط تازه", 9_000_000, 60_000, FileStatus.NONE)
        assertEquals(LibrarySync.Outcome.DONE, rig.sync.run())

        assertEquals(listOf("ضبط تازه"), rig.account.puts.map { it.second.title })
        assertEquals(voice, rig.account.sources.getValue(voice.id))
        assertEquals(2, rig.account.alive().size)
        assertTrue(rig.onlyInAccount().isEmpty())
    }

    @Test fun `another device taking the entry out of the library leaves the downloaded file on the phone`() {
        val rig = Rig()
        val remote = rig.account.seed("ref-a", "جلسه", 1_000_000)
        rig.sync.run()
        rig.download(rig.onlyInAccount().single(), id = 50)
        rig.account.markDeleted(remote.id)
        rig.sync.run()
        assertEquals("source:50", rig.store.rows().single().localKey)
        assertTrue(rig.account.puts.isEmpty())
    }

    @Test fun `the sync calls a downloaded file what the account calls it, and any other text a text`() {
        val row = remoteRow().copy(kind = "voice")
        assertEquals("voice", SyncRules.local(RemoteDownload.source(1, row, "ویس", "content://t/1")).kind)
        assertEquals("text", SyncRules.local(SourceItem(2, SourceKind.TEXT, "یادداشت", 10, mdUri = "content://t/2")).kind)
        // After another account signs in the file is a plain text of the phone.
        assertEquals("text", SyncRules.local(RemoteDownload.source(1, row, "ویس", "content://t/1").copy(accountKind = null)).kind)
    }

    @Test fun `a downloaded file is remembered as one after the app restarts`() {
        val item = RemoteDownload.source(9, remoteRow(), "جلسه", "content://t/9")
        val back = SourceItem.fromJson(JSONObject(item.toJson().toString()))
        assertEquals(item, back)
        assertTrue(back.done)
        assertNull(SourceItem.fromJson(SourceItem(3, SourceKind.TEXT, "متن", 10).toJson()).accountKind)
    }

    // ---- the file ----------------------------------------------------------------------------------------------

    @Test fun `the file has the title and the text, and reads back as the same text`() {
        val doc = RemoteDownload.markdown("جلسه‌ی بودجه", "  سلام.\nخداحافظ.  ", kept = null)!!
        assertTrue(doc.startsWith("# جلسه‌ی بودجه\n"))
        assertEquals("سلام.\nخداحافظ.", TranscriptDoc.body(doc))
    }

    @Test fun `the summary and the outputs made while it was only in the account stay in the downloaded file`() {
        var kept = RemoteDownload.fresh("نام قدیمی", "متن قدیمی")
        kept = TranscriptDoc.withSummary(kept, "خلاصه‌ی جلسه")
        kept = TranscriptDoc.withOutput(kept, "minutes", "صورت‌جلسه", "بند یک")
        val doc = RemoteDownload.markdown("نام", "متن تازه", kept)!!
        assertTrue(doc.startsWith("# نام\n"))
        assertEquals("متن تازه", TranscriptDoc.body(doc))
        assertEquals("خلاصه‌ی جلسه", TranscriptDoc.summary(doc))
        assertEquals(listOf("minutes"), TranscriptDoc.outputs(doc).map { it.key })
    }

    @Test fun `a text that starts with a quote stays text, and an empty text makes no file`() {
        val doc = RemoteDownload.markdown("نام", "> نقل قول\nادامه", kept = null)!!
        assertTrue(TranscriptDoc.body(doc).endsWith("> نقل قول\nادامه"))
        assertNull(RemoteDownload.markdown("نام", "  \n ", kept = null))
    }

    // ---- «دانلود همه» ------------------------------------------------------------------------------------------

    @Test fun `download all takes only what is only in the account and skips texts that are not ready`() {
        val rows = listOf(
            remoteRow(uid = "ready1"), remoteRow(uid = "ready2"),
            remoteRow(SyncState.TEXT_PENDING, uid = "pending"), remoteRow(SyncState.FAILED, uid = "failed"), remoteRow(null, uid = "unknown"),
            remoteRow(uid = "here", key = "media:1"),
            remoteRow(uid = "removed").copy(tombstone = true),
        )
        val asked = ArrayList<String>()
        val result = RemoteDownload.bulk(rows, here = setOf("media:1")) { asked += it.uid; DownloadResult.Done("source:${asked.size}") }
        assertEquals(listOf("ready1", "ready2"), asked)
        // «۲ از ۵ دانلود شد»: five are only on the server, three of them have no text yet.
        assertEquals(RemoteDownload.BulkResult(done = 2, total = 5, stopped = false), result)
    }

    @Test fun `download all goes past a file with no text and stops when the account cannot be reached`() {
        val rows = (1..4).map { remoteRow(uid = "u$it") }
        val answers = mapOf("u1" to DownloadResult.Done("source:1"), "u2" to DownloadResult.NoText, "u3" to DownloadResult.Failed)
        val asked = ArrayList<String>()
        val result = RemoteDownload.bulk(rows, emptySet()) { asked += it.uid; answers.getValue(it.uid) }
        assertEquals(listOf("u1", "u2", "u3"), asked)
        assertEquals(RemoteDownload.BulkResult(done = 1, total = 4, stopped = true), result)
    }

    @Test fun `asking for download all again goes on with what is left`() {
        val rig = Rig()
        (1..3).forEach { rig.account.seed("ref-$it", "جلسه $it", 1_000_000L * it) }
        rig.sync.run()
        var online = false
        var nextId = 100L
        fun run() = RemoteDownload.bulk(rig.store.rows(), rig.here()) { row ->
            if (!online && nextId > 100) DownloadResult.Failed else DownloadResult.Done("source:${rig.download(row, nextId++).id}")
        }
        assertEquals(RemoteDownload.BulkResult(1, 3, stopped = true), run())
        online = true
        assertEquals(RemoteDownload.BulkResult(2, 2, stopped = false), run())
        assertEquals(RemoteDownload.BulkResult(0, 0, stopped = false), run())
        assertEquals(3, rig.store.rows().mapNotNull { it.localKey }.toSet().size)
    }

    // ---- the word next to the file -----------------------------------------------------------------------------

    @Test fun `the word is only on server before the download and on phone after it`() {
        val before = FileEntry(FileKind.RECORDING, "جلسه", 1, status = FileStatus.READY, remote = remoteRow(), sync = SyncState.SERVER_ONLY)
        assertEquals(FileState.ONLY_SERVER, LibraryStates.of(before, waiting = true))
        val item = RemoteDownload.source(5, remoteRow(), "جلسه", "content://t/5")
        val after = FileEntry(FileKind.RECORDING, "جلسه", 1, status = FileStates.source(item), source = item, sync = SyncState.TEXT_READY)
        assertEquals(FileState.ON_PHONE, LibraryStates.of(after, waiting = true))
        // A text of the phone's own is not a download.
        val own = SourceItem(6, SourceKind.TEXT, "یادداشت", 1, mdUri = "content://t/6")
        assertEquals(FileState.READY, LibraryStates.of(after.copy(source = own), waiting = true))
    }
}
