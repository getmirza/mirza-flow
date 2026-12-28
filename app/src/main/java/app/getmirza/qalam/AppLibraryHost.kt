package app.getmirza.qalam

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import app.getmirza.library.DownloadResult
import app.getmirza.library.FileInfo
import app.getmirza.library.FileNotice
import app.getmirza.library.FileState
import app.getmirza.library.LibraryHost
import app.getmirza.library.OutputsRow
import app.getmirza.library.SourceText
import app.getmirza.library.TextLogic
import app.getmirza.library.TextSegment
import app.getmirza.library.TextState

/**
 * The full app's side of the library pages (`:library`): which files exist, where their audio and text are, what
 * "open the editor" means. Keys are `media:<id>` (a recording), `source:<id>` (a link or document) and
 * `remote:<uid>` (an entry that is only in the account).
 */
class AppLibraryHost(context: Context) : LibraryHost {
    private val app = context.applicationContext
    private val prefs = Prefs(app)
    private val db get() = LibraryDb.get(app)
    private val api = MirzaApi(prefs)

    override fun api() = api

    override fun jalali() = prefs.usesJalali()

    override fun info(key: String): FileInfo? = when {
        key.startsWith("media:") -> recording(key)
        key.startsWith("source:") -> source(key)
        key.startsWith("remote:") -> remote(key.removePrefix("remote:"))
        else -> null
    }

    private fun waiting() = api.auth.isSignedIn && prefs.librarySync

    private fun recording(key: String): FileInfo? {
        val id = key.removePrefix("media:").toLongOrNull() ?: return null
        val library = RecordingLibrary(app)
        val item = library.get(id) ?: return null
        val texts = LibraryTranscriber.get(app)
        val job = texts.job(item)
        val read = if (job.done) RecordingTexts.get(app).read(item) else RecordingTexts.Result.None
        val markdown = (read as? RecordingTexts.Result.Found)?.markdown
        val status = FileStates.recording(read, texts.isRunning(item), job.error)
        val row = db.syncRowByKey(key)
        val duration = library.durationMs(item)
        val body = markdown?.let { TranscriptDoc.body(it) }.orEmpty()
        return FileInfo(
            key = key,
            title = FileMeta.title(item.name, jalali(), madeSec = item.createdSec),
            icon = Icon.AUDIO_FILE,
            whenSec = FileMeta.madeSec(item.name, item.createdSec),
            durationMs = duration,
            state = LibraryStates.of(SyncRules.display(row, status, texts.uploadPercent(item) != null, fileHere = true), status, texts.uploadPercent(item) != null, waiting()),
            serverId = row?.serverId,
            clientRef = row?.clientRef,
            libraryId = row?.libraryId.orEmpty(),
            audio = item.uri,
            // The user's own text (it may be edited): its sentences get estimated times, as the recording page does.
            localText = body.takeIf { it.isNotBlank() }?.let { estimated(it, duration) },
            meta = meta(FileMeta.whenLabel(FileMeta.madeSec(item.name, item.createdSec), jalali()), Dates.duration(duration)),
            toolLabel = tr("موج صدا و نشانه‌ها", "Waveform and marks"),
            // Not while the online text is on its way to replace this one, and only when the text file itself can be read.
            canEdit = body.isNotBlank() && !job.redo && job.mdUri?.let { TextFiles.read(app, Uri.parse(it)) } != null,
            notices = notices(job),
            summary = markdown?.let { TranscriptDoc.summary(it) },
            original = OriginalFile.recordingLabel(item),
            textAsk = if (body.isNotBlank()) null else textPlan(item, read)?.ask,
            textInAccount = row?.remoteState == SyncState.TEXT_READY,
        )
    }

    private fun meta(vararg parts: String) = isolateDigits(parts.filter { it.isNotBlank() }.joinToString(Dates.SEPARATOR))

    /** What happened to the recording that the user may want otherwise: a title taken from the text, a text the phone wrote. */
    private fun notices(job: TextJob): List<FileNotice> {
        val title = job.renamedFrom?.let { FileNotice(NOTICE_TITLE, tr("عنوان از متن گذاشته شد", "Title taken from the text"), tr("بازگردانی", "Restore"), closable = true) }
        val phone = PhoneText.row(job, api.auth.isSignedIn, OfflineEngine.isOnline(app))?.let { FileNotice(NOTICE_PHONE, it.label, it.action, error = it.failed) }
        return listOfNotNull(title, phone)
    }

    override fun answerNotice(activity: Activity, key: String, notice: FileNotice, closed: Boolean, changed: () -> Unit) {
        fun run(what: (LibraryTranscriber, LibraryItem) -> Unit) = Thread({
            recordingOf(key)?.let { what(LibraryTranscriber.get(app), it) }
            activity.runOnUiThread { changed() }
        }, "mirza-notice").start()
        when {
            notice.id == NOTICE_TITLE -> run { texts, item -> if (closed) texts.keepTitle(item) else texts.undoTitle(item) }
            // Said first, because the text on the page is replaced and the account pays for it.
            notice.id == NOTICE_PHONE -> MirzaDialog.show(
                activity, tr("دوباره با مدل آنلاین", "Again with the online model"),
                tr("متن دقیق‌تر آنلاین جای متن فعلی را می‌گیرد و مثل هر متن دیگر از اعتبار حساب شما کم می‌شود. تا آماده شدنش، متن فعلی می‌ماند.", "The more accurate online text takes the place of this one, and uses your account's credit like any other text. Until it is ready, this text stays."),
                listOf(DialogButton(tr("بماند", "Keep this")), DialogButton(tr("دوباره بنویس", "Write it again")) {
                    Monitoring.event("text_asked", mapOf("from" to "file", "redo_online" to true))
                    run { texts, item -> texts.redoOnline(item) }
                }),
            )
        }
    }

    private fun textPlan(item: LibraryItem, read: RecordingTexts.Result): TextAsks.Plan? {
        val texts = LibraryTranscriber.get(app)
        val download = ModelDownloads.state
        return TextAsks.of(TextAsks.Now(
            job = texts.job(item),
            running = texts.isRunning(item),
            working = texts.isWorking(item),
            uploadPercent = texts.uploadPercent(item),
            phonePercent = texts.phonePercent(item.id),
            waitsForPhone = texts.waitsForPhone(item),
            lookedFor = texts.isLookedFor(item.id),
            lookFailed = texts.lookFailed(item.id),
            lost = read == RecordingTexts.Result.Lost,
            signedIn = api.auth.isSignedIn,
            phoneReady = texts.phoneReady(),
            modelMb = if (OfflineSetup.isSupported()) OfflineModels.downloadMb(app, OfflineModels.current(app)) else null,
            downloading = download != null,
            downloadPercent = download?.fraction?.let { (it * 100).toInt() },
            downloadError = ModelDownloads.errors[OfflineModels.current(app).id],
        ))
    }

    private fun sourcePlan(item: SourceItem): TextAsks.Plan? {
        val sources = Sources.get(app)
        val phone = sources.isPhoneReadable(item)
        return TextAsks.ofSource(
            item.done, item.error, api.auth.isSignedIn, phoneReads = phone && OcrModel.isReady(app), phoneCanRead = phone && OcrModel.isSupported(),
            working = sources.isWorking(item.id), page = sources.phoneReading(item.id), modelMb = OcrModel.megabytes,
            downloadPercent = OcrModel.state?.let { (it.fraction * 100).toInt() }, downloadError = OcrModel.error,
        )
    }

    /** The page's «گرفتن متن»: the tap is the user's yes to the credit it costs, as on a row of the library. */
    override fun getText(activity: Activity, key: String, second: Boolean, changed: () -> Unit) {
        Thread({
            val item = recordingOf(key)
            val source = sourceOf(key)
            val plan = item?.let { textPlan(it, readText(it)) } ?: source?.let { sourcePlan(it) }
            val todo = if (second) plan?.secondary else plan?.primary
            val error = item?.let { LibraryTranscriber.get(app).job(it).error } ?: source?.error
            Monitoring.event("text_asked", mapOf("from" to "file", "action" to (todo?.name?.lowercase() ?: "none"), "retry" to (error != null)))
            when (todo) {
                TextAsks.Do.START -> startText(key)
                TextAsks.Do.PHONE_MODEL -> if (item == null) OcrModel.download(app) else item.let {
                    val model = OfflineModels.current(app)
                    // The one already on its way serves this recording too.
                    if (ModelDownloads.start(app, model) || ModelDownloads.state?.modelId == model.id) LibraryTranscriber.get(app).awaitModel(it)
                    else activity.runOnUiThread { if (!activity.isDestroyed) Snack.show(activity, tr("یک دانلود دیگر در جریان است.", "Another download is in progress.")) }
                }
                else -> Unit
            }
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                when (todo) {
                    TextAsks.Do.SIGN_IN -> {
                        askedAt(app).edit().clear().putString("key", key).putLong("at", System.currentTimeMillis()).apply()
                        SignIn.start(activity, api, onClosed = { askedAt(app).edit().clear().apply() }) {
                            askedAt(app).edit().clear().apply()
                            afterSignIn(activity, key, tasks = { SignIn.signedInTasks(activity) }, changed)
                        }
                    }
                    TextAsks.Do.RESTORE -> item?.let { restore(activity, it, changed) }
                    else -> changed()
                }
            }
        }, "mirza-get-text").start()
    }

    private fun recordingOf(key: String) = key.removePrefix("media:").toLongOrNull()?.let { RecordingLibrary(app).get(it) }
    private fun sourceOf(key: String) = key.removePrefix("source:").toLongOrNull()?.let { Sources.get(app).get(it) }
    private fun readText(item: LibraryItem) = if (LibraryTranscriber.get(app).job(item).done) RecordingTexts.get(app).read(item) else RecordingTexts.Result.None

    private fun startText(key: String) {
        recordingOf(key)?.let { LibraryTranscriber.get(app).start(it) }
        sourceOf(key)?.let { Sources.get(app).start(it.id) }
    }

    /**
     * The text that was asked for by signing in. A lost text, and an older recording (after a reinstall its text may
     * well be in the account), is only looked for there: a look can miss (another name, too far back), so a text that
     * costs credit is made by the user's next tap, never by itself. [tasks]: what every sign-in starts; it begins
     * once the recording is held, so it cannot pay for the same text meanwhile.
     */
    private fun afterSignIn(activity: Activity, key: String, tasks: () -> Unit, changed: () -> Unit) {
        val texts = LibraryTranscriber.get(app)
        val held = key.removePrefix("media:").toLongOrNull()
        held?.let(texts::lookBegins)
        tasks()
        Thread({
            val look = recordingOf(key)?.takeIf { readText(it) == RecordingTexts.Result.Lost || it.createdSec < prefs.autoTextSinceSec }
            if (look == null) { held?.let { texts.lookEnds(it) }; startText(key) }
            activity.runOnUiThread { changed() }
            if (look != null) restore(activity, look, changed)
        }, "mirza-text-after-sign-in").start()
    }

    /** A text comes back from the account at no cost; only the account's own «not here» lets it be made again. Any thread. */
    private fun restore(activity: Activity, item: LibraryItem, changed: () -> Unit) {
        val texts = LibraryTranscriber.get(app)
        fun say(words: String, long: Boolean = false) = activity.runOnUiThread { if (!activity.isDestroyed) Snack.show(activity, words, long = long) }
        texts.lookBegins(item.id)
        say(tr("در حال برگرداندن متن از حساب شما…", "Bringing the text back from your account…"))
        TextRecovery.runInBackground(app, force = true) { outcome ->
            val back = RecordingTexts.get(app).read(item) is RecordingTexts.Result.Found
            if (!back && outcome != null) texts.forgetLostText(item)
            texts.lookEnds(item.id, reached = back || outcome != null)
            Monitoring.event("text_look", mapOf("result" to if (back) "found" else if (outcome != null) "not_there" else "unreachable"))
            if (!back) say(if (outcome != null) tr("متن این ضبط در حساب شما پیدا نشد. با «گرفتن متن» ساخته می‌شود.", "This recording's text was not found in your account. «Get text» makes it.")
                else tr("حساب شما در دسترس نبود. کمی بعد دوباره امتحان کنید.", "Your account couldn't be reached. Try again a little later."), long = true)
            activity.runOnUiThread { if (!activity.isDestroyed) changed() }
        }
    }

    private fun source(key: String): FileInfo? {
        val id = key.removePrefix("source:").toLongOrNull() ?: return null
        val item = Sources.get(app).get(id) ?: return null
        val row = db.syncRowByKey(key)
        val markdown = item.mdUri?.let { TextFiles.read(app, Uri.parse(it)) }
        val status = FileStates.source(item)
        val body = markdown?.let { TranscriptDoc.body(it) }.orEmpty()
        return FileInfo(
            key = key,
            title = item.title,
            icon = item.accountKind?.let { SyncRules.listKind(it).icon } ?: if (item.kind == SourceKind.LINK) Icon.GLOBE else Icon.TEXT,
            whenSec = item.createdSec,
            // A downloaded meeting still says how long it is (the account's entry knows).
            durationMs = row?.durationMs?.takeIf { item.accountKind != null } ?: 0,
            state = LibraryStates.of(SyncRules.display(row, status, uploading = false, fileHere = true), status, false, waiting(), downloaded = item.accountKind != null),
            serverId = row?.serverId,
            clientRef = row?.clientRef,
            libraryId = row?.libraryId.orEmpty(),
            localText = body.takeIf { it.isNotBlank() }?.let { SourceText(TextState.READY, null, TextLogic.fromPlain(it)) },
            meta = meta(FileMeta.whenLabel(item.createdSec, jalali()), item.url?.let { SourceLinks.host(it) }.orEmpty()),
            canEdit = body.isNotBlank(),
            summary = markdown?.let { TranscriptDoc.summary(it) },
            original = OriginalFile.sourceLabel(item),
            textAsk = if (body.isNotBlank()) null else sourcePlan(item)?.ask,
            textInAccount = row?.remoteState == SyncState.TEXT_READY,
        )
    }

    private fun remote(uid: String): FileInfo? {
        val row = db.syncRows().firstOrNull { it.uid == uid && !it.tombstone } ?: return null
        val kind = SyncRules.listKind(row.kind)
        val status = when (row.remoteState) {
            SyncState.TEXT_READY -> FileStatus.READY
            SyncState.FAILED -> FileStatus.FAILED
            SyncState.TEXT_PENDING, SyncState.UPLOADING -> FileStatus.WORKING
            else -> FileStatus.NONE
        }
        return FileInfo(
            key = "remote:$uid",
            title = shownTitle(app, row),
            icon = kind.icon,
            whenSec = row.createdMs / 1000,
            durationMs = row.durationMs ?: 0,
            state = LibraryStates.of(SyncState.SERVER_ONLY, status, false, false),
            serverId = row.serverId,
            clientRef = row.clientRef,
            libraryId = row.libraryId.orEmpty(),
            meta = meta(FileMeta.whenLabel(row.createdMs / 1000, jalali()), row.durationMs?.takeIf { it > 0 }?.let { Dates.duration(it) }.orEmpty()),
            canRemove = true,
            canDownload = true,
            summary = RemoteDocs.read(app, RemoteDocs.id(uid))?.let { TranscriptDoc.summary(it) },
        )
    }

    /** Sentences of a saved text with estimated start times (the recording page's own estimate). */
    private fun estimated(body: String, durationMs: Long): SourceText {
        val sentences = TranscriptSync.sentences(body)
        if (sentences.isEmpty()) return SourceText(TextState.READY, null, emptyList())
        val starts = TranscriptSync.starts(sentences, durationMs, null)
        return SourceText(TextState.READY, null, sentences.mapIndexed { i, s -> TextSegment(starts[i], null, s) })
    }

    override fun openTool(activity: Activity, key: String, atMs: Long) {
        key.removePrefix("media:").toLongOrNull()?.let { activity.startActivity(RecordingReviewActivity.intent(activity, it, atMs)) }
    }

    override fun editText(activity: Activity, key: String, summary: Boolean) {
        docId(key)?.let { activity.startActivity(OutputActivity.editIntent(activity, it, if (summary) OutputKind.SUMMARY.id else OutputActivity.TEXT)) }
    }

    /** Every file has outputs; one only in the account gets its text file from the page ([RemoteDocs]). */
    override fun outputsRow(activity: Activity, key: String, changed: () -> Unit): OutputsRow? =
        docId(key)?.let { id -> AppOutputsRow(activity, id, key.takeIf { it.startsWith("remote:") }?.removePrefix("remote:"), changed) }

    /** The id the outputs and the text file of any file are kept under. */
    private fun docId(key: String): Long? = if (key.startsWith("remote:")) RemoteDocs.id(key.removePrefix("remote:")) else localId(key)

    /** The file on this phone when there is one (its own page, with the sound here), else the account-only entry. */
    override fun keyForServerId(serverId: String): String? =
        db.syncRows().firstOrNull { it.serverId == serverId && !it.tombstone }?.let { row -> row.localKey ?: "remote:${row.uid}" }

    override fun openMade(activity: Activity, file: java.io.File, share: Boolean) {
        val uri = androidx.core.content.FileProvider.getUriForFile(activity, "${activity.packageName}.recordings", file)
        val mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
        if (share) OriginalFile.share(activity, listOf(uri), mime, file.nameWithoutExtension) else OriginalFile.open(activity, uri, mime)
    }

    override fun moved(key: String, libraryId: String) {
        val row = if (key.startsWith("remote:")) db.syncRows().firstOrNull { it.uid == key.removePrefix("remote:") } else db.syncRowByKey(key)
        if (row != null) db.setServerLibrary(row.uid, libraryId)
    }

    override fun download(key: String): DownloadResult =
        if (key.startsWith("remote:")) RemoteDownloads.get(app).download(key.removePrefix("remote:"), api) else DownloadResult.Failed

    override fun removeFromLibrary(key: String) {
        // Only entries that are in the account alone can leave the library without deleting a file; a file on the phone is listed by the phone.
        if (!key.startsWith("remote:")) return
        db.tombstoneRow(key.removePrefix("remote:"))
        val id = RemoteDocs.id(key.removePrefix("remote:"))
        FileOutputs.get(app).forget(id)
        RemoteDocs.delete(app, id)
        LibrarySyncing.kick(app)
    }

    /** The original file's open and share rows (blocking: it reads the file's record). */
    private fun originalItems(activity: Activity, key: String): List<SheetItem> {
        val id = localId(key) ?: return emptyList()
        return when {
            key.startsWith("media:") -> RecordingLibrary(app).get(id)?.let { item ->
                OriginalFile.recordingItems(activity, item) { OriginalFile.share(activity, listOf(item.uri), item.mime, item.name) }
            }
            key.startsWith("source:") -> Sources.get(app).get(id)?.let { OriginalFile.sourceItems(activity, it) }
            else -> null
        }.orEmpty()
    }

    override fun originalCard(activity: Activity, key: String) = OriginalView.card(activity, key)

    override fun showOriginal(activity: Activity, key: String) {
        Thread {
            val items = originalItems(activity, key)
            activity.runOnUiThread { if (!activity.isDestroyed && items.isNotEmpty()) MirzaSheet.show(activity, tr("فایل اصلی", "Original file"), items) }
        }.start()
    }

    /** «خروجی»: PDF, picture, audio, a text file, then the original file ([TextExport]). */
    override fun showMarkdown(view: android.widget.TextView, markdown: String) {
        ReadingMarkdown.show(view, markdown)
    }

    override fun export(activity: Activity, key: String, title: String, text: String) {
        Thread {
            val original = originalItems(activity, key)
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                val textFile = SheetItem(Icon.NOTE, tr("فایل متنی", "Text file"), tr("در پوشه‌ی Documents هم ذخیره می‌شود", "Also saved in the Documents folder")) { exportText(activity, title, text) }
                // A recording is its own audio: no read-aloud there.
                TextExport(activity).sheet(title, text, listOf(textFile) + original, withAudio = !key.startsWith("media:"))
            }
        }.start()
    }

    override fun exportText(activity: Activity, title: String, text: String) {
        val base = TranscriptDoc.safeName(title).ifBlank { tr("متن", "Text") }
        runCatching {
            val (uri, name) = TextFiles.create(activity, base, text)
            val send = Intent(Intent.ACTION_SEND).setType("text/markdown").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, base)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            activity.startActivity(Intent.createChooser(send, tr("خروجی متن", "Export text")))
            Snack.show(activity, tr("«$name» در پوشه‌ی Documents ذخیره شد.", "“$name” was saved in the Documents folder."))
        }.onFailure { Snack.show(activity, tr("خروجی ساخته نشد.", "The export could not be made."), long = true) }
    }

    companion object {
        private const val ASKED_MS = 15 * 60_000L
        private const val NOTICE_TITLE = "title"
        private const val NOTICE_PHONE = "phone_text"

        /** The page whose text waits for a sign-in; the browser's answer comes to [MainActivity], after that page is gone. */
        private fun askedAt(context: Context) = context.getSharedPreferences("text_after_sign_in", Context.MODE_PRIVATE)

        /** [tasks]: what every sign-in starts; it always runs, after the waiting recording is held (see [afterSignIn]). */
        fun continueAsked(activity: Activity, tasks: () -> Unit) {
            val asked = askedAt(activity)
            val key = asked.getString("key", null) ?: return tasks()
            val fresh = System.currentTimeMillis() - asked.getLong("at", 0) in 0..ASKED_MS
            asked.edit().clear().apply()
            val host = LibraryHost.get() as? AppLibraryHost
            if (!fresh || host == null) return tasks()
            host.afterSignIn(activity, key, tasks) {}
            activity.startActivity(app.getmirza.library.LibraryFileActivity.intent(activity, key))
        }

        /** A recording's page: the same one after recording, from a shared file and from the library. */
        fun recordingPage(context: Context, id: Long, from: String): Intent {
            Monitoring.event("file_open", mapOf("kind" to "meeting", "from" to from))
            return app.getmirza.library.LibraryFileActivity.intent(context, "media:$id")
        }

        /** The key the library page opens a file by. */
        fun key(entry: FileEntry): String? = entry.recording?.let { "media:${it.id}" } ?: entry.source?.let { "source:${it.id}" } ?: entry.remote?.let { "remote:${it.uid}" }

        /** The title an entry that is only in the account is shown with; a downloaded file keeps it. */
        fun remoteTitle(row: SyncRow, jalali: Boolean): String =
            if (row.kind == "recording" || row.kind == "voice") FileMeta.title(row.title, jalali, madeSec = row.createdMs / 1000) else row.title.ifBlank { tr("بدون عنوان", "Untitled") }

        /** [remoteTitle], or how its text begins when nobody named it: the list, the file's page and a download say the same. */
        fun shownTitle(context: Context, row: SyncRow): String =
            TextIndexRules.title(row, row.serverId?.let { TextIndex.get(context).opening(it) }, Prefs(context).usesJalali())

        /** The phone's own id behind a page key (a recording or a link/document); null for an entry only in the account. */
        fun localId(key: String): Long? = when {
            key.startsWith("media:") -> key.removePrefix("media:").toLongOrNull()
            key.startsWith("source:") -> key.removePrefix("source:").toLongOrNull()
            else -> null
        }
    }
}
