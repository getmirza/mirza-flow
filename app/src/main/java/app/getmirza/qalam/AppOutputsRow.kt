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

    override val view: View get() = panel.view

    init {
        outputs.addListener(listener)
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
        io.shutdown()
    }
}
