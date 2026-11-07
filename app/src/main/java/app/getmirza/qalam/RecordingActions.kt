package app.getmirza.qalam

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executor

/**
 * What can be done to a recording from anywhere: rename, move, share, delete. The file page («⋯») and the menu that
 * opens when a row in «فایل‌ها» is held both use these, so they behave the same. Work on files runs on [io]; the
 * answers come back on the main thread.
 */
class RecordingActions(private val activity: Activity, private val io: Executor) {
    private val main = Handler(Looper.getMainLooper())
    private val library = RecordingLibrary(activity)
    private val texts = LibraryTranscriber.get(activity)
    private val jalali get() = Prefs(activity).usesJalali()

    fun title(item: LibraryItem) = FileMeta.title(item.name, jalali, madeSec = item.createdSec)

    /** Asks for a new name. [onDone] gets the renamed recording (null when the rename failed). */
    fun askRename(item: LibraryItem, onDone: (LibraryItem?) -> Unit) {
        MirzaDialog.askText(activity, tr("تغییر نام", "Rename"), title(item), tr("ذخیره", "Save")) { name -> rename(item, name, onDone) }
    }

    fun rename(item: LibraryItem, newName: String, onDone: (LibraryItem?) -> Unit) {
        io.execute {
            val error = runCatching { library.rename(item, newName) }.exceptionOrNull()
            // A name the user typed is theirs: the app never replaces it with a title from the text.
            if (error == null) texts.userRenamed(item)
            val updated = library.get(item.id)
            main.post {
                if (activity.isDestroyed) return@post
                if (error != null && askWriteAccess(item, error) { rename(item, newName, onDone) }) return@post
                if (error != null) {
                    Report.problem("rename_failed", error.message ?: error::class.java.simpleName, error)
                    Snack.show(activity, tr("نام عوض نشد؛ دوباره امتحان کنید.", "The name wasn't changed; try again."))
                }
                onDone(if (error == null) updated ?: item else null)
            }
        }
    }

    /**
     * A recording made before the app was installed again belongs, for Android, to the old install: the app may
     * read it but not change it. On Android 11+ Android itself can ask the user once ("allow میرزا قلم to modify
     * this file?"); after a yes, [retry] runs. True when the question was asked. The page forwards the answer
     * to [onActivityResult].
     */
    private fun askWriteAccess(item: LibraryItem, error: Throwable, retry: () -> Unit): Boolean {
        if (error !is SecurityException || android.os.Build.VERSION.SDK_INT < 30) return false
        return runCatching {
            val request = android.provider.MediaStore.createWriteRequest(activity.contentResolver, listOf(item.uri))
            afterWriteAccess = retry
            Monitoring.event("write_access_asked")
            activity.startIntentSenderForResult(request.intentSender, REQ_WRITE_ACCESS, null, 0, 0, 0)
        }.isSuccess
    }

    private var afterWriteAccess: (() -> Unit)? = null

    /** True when the result was the answer to [askWriteAccess]. */
    fun onActivityResult(requestCode: Int, resultCode: Int): Boolean {
        if (requestCode != REQ_WRITE_ACCESS) return false
        val retry = afterWriteAccess
        afterWriteAccess = null
        Monitoring.event("write_access_answer", mapOf("allowed" to (resultCode == Activity.RESULT_OK)))
        if (resultCode == Activity.RESULT_OK) retry?.invoke()
        else Snack.show(activity, tr("بدون اجازهٔ اندروید، این فایل عوض نمی‌شود.", "Without Android's permission this file can't be changed."))
        return true
    }

    fun askMove(item: LibraryItem, onDone: () -> Unit = {}) {
        MirzaDialog.askText(
            activity, tr("انتقال به پوشهٔ دیگر", "Move to another folder"), item.folder, tr("انتقال", "Move"),
            message = library.roots.joinToString(tr("، ", ", ")).let { roots -> tr("پوشه باید زیر یکی از این‌ها باشد: $roots. پوشهٔ جدید خودکار ساخته می‌شود.", "The folder must be inside one of these: $roots. A new folder is created by itself.") },
            leftToRight = true,
        ) { text ->
            val folder = RecordingLibrary.normalize(text)
            if (folder.substringBefore('/') !in library.roots) library.roots.joinToString(tr(" یا ", " or ")).let { roots -> Snack.show(activity, tr("پوشه باید زیر $roots باشد", "The folder must be inside $roots")) }
            else move(item, folder, onDone)
        }
    }

    private fun move(item: LibraryItem, folder: String, onDone: () -> Unit) {
        io.execute {
            val error = runCatching { library.move(item, folder) }.exceptionOrNull()
            main.post {
                if (activity.isDestroyed) return@post
                if (error != null && askWriteAccess(item, error) { move(item, folder, onDone) }) return@post
                if (error != null) Report.problem("move_failed", error.message ?: error::class.java.simpleName, error)
                Snack.show(activity, if (error != null) tr("انتقال نشد؛ دوباره امتحان کنید.", "Not moved; try again.") else tr("منتقل شد", "Moved"))
                if (error == null) onDone()
            }
        }
    }

    /**
     * Share: the audio, the text, or both, from one small sheet. [text] is the spoken text when the caller has it;
     * otherwise it is read from the text file.
     */
    fun share(item: LibraryItem, text: String? = null) {
        if (text != null) { shareSheet(item, text); return }
        io.execute {
            val body = texts.job(item).mdUri?.let { TextFiles.read(activity, Uri.parse(it)) }?.let(TranscriptDoc::body).orEmpty()
            main.post { if (!activity.isDestroyed) shareSheet(item, body) }
        }
    }

    private fun shareSheet(item: LibraryItem, text: String) {
        if (text.isBlank()) { shareAudio(item); return }
        MirzaSheet.show(activity, tr("اشتراک", "Share"), listOf(
            SheetItem(Icon.TEXT, tr("متن", "Text")) { shareText(item, text) },
            SheetItem(Icon.AUDIO_FILE, tr("فایل صوتی", "Audio file")) { shareAudio(item) },
        ))
    }

    fun shareText(item: LibraryItem, text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .putExtra(Intent.EXTRA_SUBJECT, FileMeta.baseName(item.name))
        activity.startActivity(Intent.createChooser(send, tr("اشتراک متن", "Share text")))
    }

    fun shareAudio(item: LibraryItem) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = item.mime
            putExtra(Intent.EXTRA_STREAM, item.uri)
            // The receiving app shows this name instead of the file's number.
            putExtra(Intent.EXTRA_TITLE, item.name)
            putExtra(Intent.EXTRA_SUBJECT, FileMeta.baseName(item.name))
            clipData = ClipData(item.name, arrayOf(item.mime), ClipData.Item(item.uri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        activity.startActivity(Intent.createChooser(send, tr("اشتراک ضبط", "Share recording")))
    }

    /**
     * Asks first, then deletes the recording with its marks, notes and queued work. [beforeDelete] runs on the main
     * thread once the user said yes (the file page stops its player there); [onDeleted] after the files are gone.
     */
    fun confirmDelete(item: LibraryItem, beforeDelete: () -> Unit = {}, onDeleted: () -> Unit) {
        MirzaDialog.show(
            activity, tr("حذف ضبط؟", "Delete recording?"),
            tr("«${title(item)}» با نشانه‌ها و یادداشت‌هایش برای همیشه از گوشی پاک می‌شود.", "“${title(item)}” and its marks and notes will be removed from the phone for good."),
            listOf(
                DialogButton(tr("لغو", "Cancel")),
                DialogButton(tr("حذف", "Delete"), DialogButton.Style.DANGER) {
                    beforeDelete()
                    delete(item, onDeleted)
                },
            ),
        )
    }

    /**
     * Deletes the file, then its marks, notes and queued work. A recording from before a reinstall is not the app's:
     * Android asks the user once ([askWriteAccess]) and the delete runs again after a yes.
     */
    private fun delete(item: LibraryItem, onDeleted: () -> Unit) {
        io.execute {
            val error = runCatching {
                library.delete(item)
                texts.forget(item)
                FileOutputs.get(activity).forget(item.id)
                ReviewStore(File(activity.filesDir, "review")).forget(item.id)
            }.exceptionOrNull()
            Monitoring.event("file_delete", mapOf("ok" to (error == null), "not_owned" to (error is SecurityException)))
            main.post {
                if (activity.isDestroyed) return@post
                if (error != null && askWriteAccess(item, error) { delete(item, onDeleted) }) return@post
                if (error != null) {
                    Report.problem("recording_delete_failed", error.message ?: error::class.java.simpleName, error)
                    Snack.show(activity, tr("حذف نشد؛ دوباره امتحان کنید.", "Not deleted; try again."))
                } else onDeleted()
            }
        }
    }

    companion object {
        const val REQ_WRITE_ACCESS = 41
    }
}
