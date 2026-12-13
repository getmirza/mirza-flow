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
    /** The phone's files; a released text copy stays as a text of its own that is not sent (what the app does). */
    private class Local : LocalLibrary {
        override val signedIn = true
        override val enabled = true
        val items = ArrayList<LocalItem>()
        val released = ArrayList<String>()
        override fun snapshot() = items.toList()
        override fun released(key: String) {
            released += key
            items.replaceAll { if (it.key == key) it.copy(kind = "text", processOnly = true, downloaded = false) else it }
        }
    }

    private class Rig {
        val store = LibrarySyncTest.MemoryStore()
        val account = LibrarySyncTest.FakeAccount()
        val local = Local()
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

    @Test fun `a recording that shows up after its text was downloaded takes its entry back, and no second entry is made`() {
        // After a reinstall the recordings are on the phone but hidden until audio access is given: their entries
        // look «فقط روی سرور», and «دانلود همه» makes a text copy of each.
        val rig = Rig()
        val remote = rig.account.seed("ref-a", "ضبط 2026-10-31 15.10", 1_700_000_100_000, durationMs = 60_000, kind = "recording")
        rig.sync.run()
        rig.download(rig.onlyInAccount().single(), id = 50, title = "ضبط ۹ آبان، ۱۵:۱۰")
        rig.sync.run()

        // Audio access is given: the recording itself is seen.
        rig.local.items += LocalItem("media:7", "recording", "ضبط 2026-10-31 15.10", 1_700_000_100_000, 60_000, FileStatus.NONE)
        rig.sync.run()
        rig.sync.run()

        assertEquals("the account still has one entry", listOf(remote.id), rig.account.alive().map { it.id })
        assertEquals(setOf("ref-a"), rig.account.puts.map { it.first }.toSet())
        val row = rig.store.rows().single { it.serverId == remote.id }
        assertEquals("media:7", row.localKey)
        assertEquals("ref-a", row.clientRef)
        // The text copy stays on the phone as a text of its own and is never sent.
        assertEquals(listOf("source:50"), rig.local.released)
        assertTrue(rig.account.puts.none { it.second.kind == "text" })
        assertTrue(rig.onlyInAccount().isEmpty())
    }

    @Test fun `the same holds when the phone lists the recording before its text copy`() {
        val rig = Rig()
        val remote = rig.account.seed("ref-a", "ضبط 2026-10-31 15.10", 1_700_000_100_000, durationMs = 60_000)
        rig.sync.run()
        rig.download(rig.onlyInAccount().single(), id = 50, title = "ضبط ۹ آبان، ۱۵:۱۰")
        rig.local.items.add(0, LocalItem("media:7", "recording", "ضبط 2026-10-31 15.10", 1_700_000_100_000, 60_000, FileStatus.NONE))
        rig.sync.run()
        rig.sync.run()
        assertEquals(listOf(remote.id), rig.account.alive().map { it.id })
        assertEquals("media:7", rig.store.rows().single { it.serverId == remote.id }.localKey)
        assertTrue(rig.account.puts.none { it.second.kind == "text" })
    }

    @Test fun `a recording the app already made a row for still takes its entry back`() {
        // Reading a recording's text makes its row at once, before the sync runs: a row the account has never heard of.
        val rig = Rig()
        val remote = rig.account.seed("ref-a", "ضبط 2026-10-31 15.10", 1_700_000_100_000, durationMs = 60_000)
        rig.sync.run()
        rig.download(rig.onlyInAccount().single(), id = 50, title = "ضبط ۹ آبان، ۱۵:۱۰")
        rig.sync.run()

        rig.local.items += LocalItem("media:7", "recording", "ضبط 2026-10-31 15.10", 1_700_000_100_000, 60_000, FileStatus.NONE)
        rig.store.save(SyncRow(uid = "made-by-app", clientRef = "made-by-app", localKey = "media:7"))
        rig.sync.run()
        rig.sync.run()

        assertEquals("the account still has one entry", listOf(remote.id), rig.account.alive().map { it.id })
        assertEquals(setOf("ref-a"), rig.account.puts.map { it.first }.toSet())
        // The app's row is still the recording's row (its texts hang on it); it now carries the entry's ids.
        val row = rig.store.rowByKey("media:7")!!
        assertEquals("made-by-app", row.uid)
        assertEquals("ref-a", row.clientRef)
        assertEquals(remote.id, row.serverId)
        assertEquals("one fixed id is one row", 1, rig.store.rows().count { it.clientRef == "ref-a" })
        assertEquals(listOf("source:50"), rig.local.released)
        assertTrue(rig.account.puts.none { it.second.kind == "text" })
    }

    @Test fun `a row the account already knows is never merged into another entry`() {
        val rig = Rig()
        rig.local.items += LocalItem("media:7", "recording", "ضبط 2026-10-31 15.10", 1_700_000_100_000, 60_000, FileStatus.NONE)
        rig.sync.run()
        val own = rig.store.rowByKey("media:7")!!
        // The same name and time arrive as another entry (made on another phone) and its text is downloaded.
        val other = rig.account.seed("ref-b", "ضبط 2026-10-31 15.10", 1_700_000_100_000, durationMs = 60_000)
        rig.sync.run()
        rig.download(rig.onlyInAccount().single(), id = 50)
        rig.sync.run()
        assertEquals(own.clientRef, rig.store.rowByKey("media:7")!!.clientRef)
        assertEquals("source:50", rig.store.rows().single { it.serverId == other.id }.localKey)
        assertTrue(rig.local.released.isEmpty())
    }

    @Test fun `a text copy without its entry is never sent as an entry of its own`() {
        val rig = Rig()
        rig.sync.run()
        rig.local.items += SyncRules.local(RemoteDownload.source(50, remoteRow(), "جلسه", "content://t/50"))
        rig.sync.run()
        assertTrue(rig.account.puts.isEmpty())
        assertTrue(rig.account.alive().isEmpty())
    }

    @Test fun `the entry of a downloaded file keeps the account's own title and time`() {
        val rig = Rig()
        rig.account.seed("ref-a", "ضبط 2026-10-31 15.10", 1_700_000_123_456)
        rig.sync.run()
        rig.download(rig.onlyInAccount().single(), id = 50, title = "ضبط ۹ آبان، ۱۵:۱۰")
        rig.sync.run()
        val row = rig.store.rows().single()
        assertEquals("ضبط 2026-10-31 15.10", row.title)
        assertEquals(1_700_000_123_456, row.createdMs)
        // Another device renames it: the row follows the account, the file on the phone keeps its name.
        rig.account.change(row.serverId!!) { it.copy(title = "جلسه‌ی بودجه") }
        rig.sync.run()
        assertEquals("جلسه‌ی بودجه", rig.store.rows().single().title)
        assertTrue(rig.account.puts.isEmpty())
    }

    @Test fun `after another account signs in, a file downloaded from the old account is not sent to the new one`() {
        val old = Rig()
        old.account.seed("ref-a", "جلسه‌ی محرمانه", 1_000_000)
        old.sync.run()
        val item = old.download(old.onlyInAccount().single(), id = 50)
        // The change of account: the file is kept off the account (a plain text, «فقط پردازش»), the rows forget the old account.
        val next = Rig()
        next.local.items += SyncRules.local(item.copy(accountKind = null), processOnly = true)
        next.local.items += LocalItem("media:1", "recording", "ضبط خودم", 9_000_000, 60_000, FileStatus.NONE)
        old.store.rows().forEach { next.store.save(it.copy(serverId = null, remoteState = null, pushedSig = null)) }
        next.sync.run()
        next.sync.run()
        assertEquals(listOf("ضبط خودم"), next.account.puts.map { it.second.title })
        assertEquals(listOf("ضبط خودم"), next.account.alive().map { it.title })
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
        assertEquals(RemoteDownload.BulkResult(done = 2, total = 5), result)
    }

    @Test fun `one file that cannot be downloaded does not keep the files after it from being downloaded`() {
        val rows = (1..5).map { remoteRow(uid = "u$it") }
        val answers = mapOf("u1" to DownloadResult.Failed, "u2" to DownloadResult.Done("source:2"), "u3" to DownloadResult.Unreachable, "u4" to DownloadResult.NoText)
        val asked = ArrayList<String>()
        val result = RemoteDownload.bulk(rows, emptySet()) { asked += it.uid; answers[it.uid] ?: DownloadResult.Done("source:9") }
        assertEquals(listOf("u1", "u2", "u3", "u4", "u5"), asked)
        assertEquals(RemoteDownload.BulkResult(done = 2, total = 5, failed = 2), result)
    }

    @Test fun `download all ends after three failures in a row and says whether it was the account or the phone`() {
        val rows = (1..8).map { remoteRow(uid = "u$it") }
        val asked = ArrayList<String>()
        val offline = RemoteDownload.bulk(rows, emptySet()) { asked += it.uid; if (it.uid == "u1") DownloadResult.Done("source:1") else DownloadResult.Unreachable }
        assertEquals("the rest would fail the same way, so they are not tried", listOf("u1", "u2", "u3", "u4"), asked)
        assertEquals(RemoteDownload.BulkResult(done = 1, total = 8, failed = 3, stop = RemoteDownload.Stop.UNREACHABLE), offline)

        val full = RemoteDownload.bulk(rows, emptySet()) { DownloadResult.Failed }
        assertEquals(RemoteDownload.BulkResult(done = 0, total = 8, failed = 3, stop = RemoteDownload.Stop.NOT_SAVED), full)
        // Failures with a success between them are single files, not a reason to end.
        var n = 0
        val mixed = RemoteDownload.bulk(rows, emptySet()) { if (n++ % 3 == 2) DownloadResult.Done("source:$n") else DownloadResult.Unreachable }
        assertNull(mixed.stop)
        assertEquals(2, mixed.done)
    }

    @Test fun `files that failed last time are tried last, so they cannot end the next run before the others`() {
        val rows = (1..6).map { remoteRow(uid = "u$it") }
        val broken = setOf("u1", "u2", "u3")
        val failed = HashSet<String>()
        fun answer(row: SyncRow) = if (row.uid in broken) DownloadResult.Unreachable.also { failed += row.uid } else DownloadResult.Done("source:${row.uid}")
        val first = RemoteDownload.bulk(rows, emptySet(), download = ::answer)
        assertEquals(RemoteDownload.BulkResult(done = 0, total = 6, failed = 3, stop = RemoteDownload.Stop.UNREACHABLE), first)
        val asked = ArrayList<String>()
        val second = RemoteDownload.bulk(rows, emptySet(), later = failed) { asked += it.uid; answer(it) }
        assertEquals(listOf("u4", "u5", "u6", "u1", "u2", "u3"), asked)
        assertEquals(3, second.done)
    }

    @Test fun `download all ends at once when the account is signed out`() {
        val asked = ArrayList<String>()
        val result = RemoteDownload.bulk((1..4).map { remoteRow(uid = "u$it") }, emptySet()) { asked += it.uid; DownloadResult.SignedOut }
        assertEquals(listOf("u1"), asked)
        assertEquals(RemoteDownload.Stop.SIGNED_OUT, result.stop)
    }

    @Test fun `asking for download all again goes on with what is left`() {
        val rig = Rig()
        (1..5).forEach { rig.account.seed("ref-$it", "جلسه $it", 1_000_000L * it) }
        rig.sync.run()
        var online = false
        var nextId = 100L
        fun run() = RemoteDownload.bulk(rig.store.rows(), rig.here()) { row ->
            if (!online && nextId > 100) DownloadResult.Unreachable else DownloadResult.Done("source:${rig.download(row, nextId++).id}")
        }
        assertEquals(RemoteDownload.BulkResult(1, 5, failed = 3, stop = RemoteDownload.Stop.UNREACHABLE), run())
        online = true
        assertEquals(RemoteDownload.BulkResult(4, 4), run())
        assertEquals(RemoteDownload.BulkResult(0, 0), run())
        assertEquals(5, rig.store.rows().mapNotNull { it.localKey }.toSet().size)
    }

    // ---- asks that were waiting for the entry -----------------------------------------------------------------

    @Test fun `what was asked for the entry and not made yet is asked for the downloaded file`() {
        val store = OutputJobStore(java.io.File(java.nio.file.Files.createTempDirectory("outputs").toFile(), "outputs"))
        store.put(900, PendingOutput("minutes", asked = 5))
        store.put(900, PendingOutput("summary", error = "اعتبار کافی نیست", asked = 6))
        store.put(7, PendingOutput("minutes", asked = 9))
        val moved = store.move(900, 7)
        assertEquals(setOf("minutes", "summary"), moved.map { it.key }.toSet())
        assertTrue(store.load(900).isEmpty())
        // The file's own ask stays; the stopped one keeps its reason, so the page still offers the retry.
        assertEquals(mapOf("minutes" to 9L, "summary" to 6L), store.load(7).associate { it.key to it.asked })
        assertEquals("اعتبار کافی نیست", store.load(7).single { it.key == "summary" }.error)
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
