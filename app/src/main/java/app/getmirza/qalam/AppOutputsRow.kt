package app.getmirza.qalam

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.view.View
import app.getmirza.library.OutputsRow
import app.getmirza.library.SummaryAsk
import java.io.File
import java.util.concurrent.Executors

/**
 * The outputs row on the library's file page: the same [OutputsPanel] the recording and source pages use (minutes,
 * study notes, translations, «+ پردازش»), for recording or source [id]. The ready summary has its own tab there, so
 * its chip shows only while one is being made. [changed] runs when an output arrives, so the page reads the file
 * again.
 */
class AppOutputsRow(private val activity: Activity, private val id: Long, private val changed: () -> Unit) : OutputsRow {
    private val outputs = FileOutputs.get(activity)
    private val reviews = ReviewStore(File(activity.filesDir, "review"))
    private val panel = OutputsPanel(activity, readySummaryChip = false)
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
            val now = if (item == null || job == null) listOf(source?.done, source?.queued, source?.error, source?.title).toString() else listOf(job.done, job.queued, job.error, job.renamedFrom, texts.isWorking(item), texts.isLookedFor(id), texts.lookFailed(id), texts.uploadPercent(item), texts.phonePercent(id),
                if (job.done) null else ModelDownloads.state?.let { d -> d.fraction?.let { (it * 100).toInt() } ?: -1 }).toString()
            val moved = seen != null && seen != now
            seen = now
            if (moved) main.post { if (!activity.isDestroyed) changed() }
        }
    }

    override fun menuItems(gone: () -> Unit): List<SheetItem> {
        if (RemoteDocs.isRemote(id)) return emptyList()
        val item = RecordingLibrary(activity).get(id) ?: return emptyList()
        return listOf(
            SheetItem(Icon.RENAME, tr("تغییر نام", "Rename")) { actions.askRename(item) { if (it != null) changed() } },
            SheetItem(Icon.TRASH, tr("حذف ضبط", "Delete recording"), danger = true) { actions.confirmDelete(item) { gone() } },
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int) = actions.onActivityResult(requestCode, resultCode)

    override val view: View get() = panel.view

    init {
        outputs.addListener(listener)
        texts.addListener(textListener)
        sources.addListener(textListener)
        ModelDownloads.listen(modelListener)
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
            val markdown = outputs.textUri(id)?.let { TextFiles.read(activity, it) }
            val withNotes = !reviews.load(id).isEmpty()
            main.post { if (!activity.isDestroyed) panel.update(id, markdown, withNotes = withNotes) }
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
        val job = panel.summaryJob() ?: return SummaryAsk()
        return SummaryAsk(making = job.error == null, error = job.error)
    }

    override fun makeSummary() = panel.makeSummary()

    override fun release() {
        outputs.removeListener(listener)
        texts.removeListener(textListener)
        sources.removeListener(textListener)
        ModelDownloads.unlisten(modelListener)
        io.shutdown()
    }

    private companion object {
        const val LOOK_MS = 1_000L
    }
}
