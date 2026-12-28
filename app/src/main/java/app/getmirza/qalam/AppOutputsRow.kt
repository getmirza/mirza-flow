package app.getmirza.qalam

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import app.getmirza.library.OutputsRow
import app.getmirza.library.SummaryAsk
import java.io.File
import java.util.concurrent.Executors

/**
 * The outputs row on the file's page: [OutputsPanel] (minutes, study notes, translations, «+ پردازش») for the recording,
 * source or account-only entry ([remoteUid]) with document id [id]. The ready summary has its own tab there, so
 * its chip shows only while one is being made. [changed] runs when an output arrives, so the page reads the file
 * again.
 */
class AppOutputsRow(private val activity: Activity, private val id: Long, private val remoteUid: String?, private val changed: () -> Unit) : OutputsRow {
    private val outputs = FileOutputs.get(activity)
    private val reviews = ReviewStore(File(activity.filesDir, "review"))
    private val panel = OutputsPanel(activity)
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val listener: () -> Unit = { main.post { if (!activity.isDestroyed) changed() } }

    /** The recording's text moved (sent, being written, here): the page reads the file again, at most once a second. */
    private val texts = LibraryTranscriber.get(activity)
    private val sources = Sources.get(activity)
    private val actions by lazy { RecordingActions(activity, io) }
    private var seen: String? = null
    private var looking = false
    private val textListener: () -> Unit = { main.post { if (!looking) { looking = true; main.postDelayed({ looking = false; look() }, LOOK_MS) } } }
    private val modelListener = ModelDownloads.Listener { textListener() }

    /** Only what this page shows counts: another recording's progress must not redraw it. */
    private fun look() {
        if (io.isShutdown || activity.isDestroyed) return
        io.execute {
            val source = sources.get(id)
            val item = RecordingLibrary(activity).get(id)
            if (source == null && item == null) return@execute
            val job = item?.let { texts.job(it) }
            val now = if (item == null || job == null) listOf(source?.done, source?.queued, source?.error, source?.title, sources.isWorking(id), sources.phoneReading(id), OcrModel.error, OcrModel.state?.let { (it.fraction * 100).toInt() }).toString() else listOf(job.done, job.queued, job.error, job.renamedFrom, job.extrasPending, texts.isWorking(item), texts.isLookedFor(id), texts.lookFailed(id), texts.uploadPercent(item), texts.phonePercent(id),
                if (job.done) null else ModelDownloads.state?.let { d -> d.fraction?.let { (it * 100).toInt() } ?: -1 }).toString()
            val moved = seen != null && seen != now
            seen = now
            if (moved) main.post { if (!activity.isDestroyed) changed() }
        }
    }

    /** What the page's name and «⋯» act on, read with the page (never on the main thread, which a running sync could hold). */
    private class Kept(val recording: LibraryItem?, val source: SourceItem?, val row: SyncRow?)
    @Volatile private var kept: Kept? = null

    private fun keep() {
        val recording = if (remoteUid == null) RecordingLibrary(activity).get(id) else null
        kept = Kept(
            recording, if (remoteUid == null && recording == null) sources.get(id) else null,
            remoteUid?.let { uid -> LibraryDb.get(activity).syncRows().firstOrNull { it.uid == uid } },
        )
    }

    override fun menuItems(gone: () -> Unit): List<SheetItem> {
        kept?.recording?.let { item -> return listOf(SheetItem(Icon.TRASH, tr("حذف", "Delete"), danger = true) { actions.confirmDelete(item) { gone() } }) }
        val source = kept?.source ?: return emptyList()
        return listOfNotNull(
            source.url?.let { link -> SheetItem(Icon.LINK_OUT, tr("باز کردن لینک", "Open link")) { runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } } },
            source.url?.let { link -> SheetItem(Icon.SHARE, tr("اشتراک لینک", "Share link")) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                runCatching { activity.startActivity(Intent.createChooser(send, tr("اشتراک لینک", "Share link"))) }
            } },
            SheetItem(Icon.TRASH, tr("حذف", "Delete"), danger = true) { FileActions.confirmDelete(activity, io, source, gone) },
        )
    }

    override fun rename() {
        val file = kept ?: return
        file.recording?.let { item -> actions.askRename(item) { if (it != null) changed() } }
        file.source?.let { FileActions.askRename(activity, io, it, changed) }
        file.row?.let { FileActions.askRename(activity, io, MirzaApi(Prefs(activity)), it, changed) }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int) = actions.onActivityResult(requestCode, resultCode)

    override val view: View get() = panel.view

    init {
        outputs.addListener(listener)
        texts.addListener(textListener)
        sources.addListener(textListener)
        ModelDownloads.listen(modelListener)
        OcrModel.listen(textListener)
        look()
        // An entry only in the account has no file name here to change.
        if (!RemoteDocs.isRemote(id)) panel.onNewTitle = ::rename
    }

    /** «عنوان تازه»: renames the recording or source, then the page reads its name again. */
    private fun rename(name: String) {
        if (io.isShutdown) return
        val recording = RecordingLibrary(activity).get(id)
        if (recording != null) {
            RecordingActions(activity, io).rename(recording, name) { if (it != null) changed() }
        } else {
            io.execute { Sources.get(activity).rename(id, name); listener() }
        }
    }

    override fun refresh() {
        if (io.isShutdown) return
        io.execute {
            keep()
            val markdown = outputs.textUri(id)?.let { TextFiles.read(activity, it) }
            val withNotes = !reviews.load(id).isEmpty()
            // The automatic summary after a long enough text: said, so nobody pays for a second one.
            val coming = remoteUid == null && markdown != null && TranscriptDoc.summary(markdown) == null && TranscriptDoc.body(markdown).length >= LibraryTranscriber.SUMMARY_MIN_CHARS &&
                RecordingLibrary(activity).get(id)?.let { texts.job(it).extrasPending } == true
            main.post { if (!activity.isDestroyed) panel.update(id, markdown, withNotes = withNotes, summaryComing = coming) }
        }
    }

    override fun text(title: String, text: String) {
        if (!RemoteDocs.isRemote(id) || io.isShutdown) return
        io.execute {
            runCatching { RemoteDocs.keep(activity, id, title, text) }
                .onFailure { Report.problem("remote_text_not_kept", it.message ?: it::class.java.simpleName, it) }
            outputs.textArrived(id)
            main.post { if (!activity.isDestroyed) refresh() }
        }
    }

    override fun summaryAsk(): SummaryAsk {
        val job = panel.summaryJob() ?: return SummaryAsk(making = panel.summaryOnItsWay)
        return SummaryAsk(making = job.error == null, error = job.error)
    }

    override fun makeSummary() = panel.makeSummary()

    override fun release() {
        outputs.removeListener(listener)
        texts.removeListener(textListener)
        sources.removeListener(textListener)
        ModelDownloads.unlisten(modelListener)
        OcrModel.unlisten(textListener)
        // Why the online text did not come was on the page; it is not shown again the next time.
        if (remoteUid == null) runCatching { io.execute { RecordingLibrary(activity).get(id)?.let(texts::seenRedoError) } }
        io.shutdown()
    }

    private companion object {
        const val LOOK_MS = 1_000L
    }
}
