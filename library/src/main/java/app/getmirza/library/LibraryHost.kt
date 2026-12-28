package app.getmirza.library

import android.app.Activity
import android.net.Uri
import app.getmirza.qalam.Icon
import app.getmirza.qalam.MirzaApi

/**
 * What an app tells the library about one file, in the app's own words. The library page draws from this and never
 * reaches into the app's storage.
 */
data class FileInfo(
    /** The app's own key for the file; the page hands it back in every [LibraryHost] call. */
    val key: String,
    val title: String,
    val icon: Icon,
    /** When it was made (seconds since 1970). */
    val whenSec: Long,
    val durationMs: Long,
    val state: FileState,
    /** The account's id for the file, when the account has it; the text is read with it. */
    val serverId: String?,
    /** The fixed id the account knows the file by (used to move it); null for what the bot made before piece 5. */
    val clientRef: String?,
    val libraryId: String,
    /** The audio on this phone; null when there is none here (a file only in the account, a document). */
    val audio: Uri? = null,
    /** The text already on this phone (the user's own, possibly edited); null when there is none here. */
    val localText: SourceText? = null,
    /** One line under the title: when it was made, how long it is, where it came from. */
    val meta: String = "",
    /** The name of the app's own tool for this file's sound (waveform, marks, voice notes), or null when it has none. */
    val toolLabel: String? = null,
    /** True when the file's text on this phone can be edited ([LibraryHost.editText]). */
    val canEdit: Boolean = false,
    /** Lines the app has to say about the file, each with an answer: «عنوان از متن گذاشته شد»، «روی گوشی نوشته شد». */
    val notices: List<FileNotice> = emptyList(),
    /** Set while a recording on this phone has no text: what the page says and offers instead. */
    val textAsk: TextAsk? = null,
    /** The account says it has the text: until it answers, the text is never offered to be made (and paid for) again. */
    val textInAccount: Boolean = false,
    /** A summary already made and saved for the file, or null. The summary tab shows it; with none it says «به‌زودی». */
    val summary: String? = null,
    /** True when "remove from library" is offered: a file the app can leave out without deleting anything. */
    val canRemove: Boolean = false,
    /**
     * What the original file is and where it lives on the phone (the recording, the scan's PDF and photos, the document
     * brought in), shown under the title; tapping it calls [LibraryHost.showOriginal]. Null when there is none here.
     */
    val original: String? = null,
    /** True for a file that is only in the account: «دانلود روی گوشی» is offered ([LibraryHost.download]). */
    val canDownload: Boolean = false,
) {
    /** False for a file only in the account that it knows by no fixed id (brought in from before the library): the account can't be asked to rename or move it. */
    val changeable: Boolean get() = !canDownload || !clientRef.isNullOrBlank()
}

/** One line over the text ([FileInfo.notices]); [id] is the app's own. [closable]: ✕ puts it away. */
data class FileNotice(val id: String, val words: String, val action: String? = null, val closable: Boolean = false, val error: Boolean = false)

/** What «دانلود روی گوشی» came to. */
sealed interface DownloadResult {
    /**
     * The text and the title are a file of this phone now; [key] is the file's page key from here on. [fromCopy]: the
     * account could not be asked, so the text is the one last read on this phone.
     */
    class Done(val key: String, val fromCopy: Boolean = false) : DownloadResult
    /** The account has no finished text for it (yet): there is nothing to download. */
    object NoText : DownloadResult
    object SignedOut : DownloadResult
    /** The account did not answer. Nothing changed; trying again is safe. */
    object Unreachable : DownloadResult
    /** The account answered, but the file could not be written on this phone. Nothing changed; trying again is safe. */
    object Failed : DownloadResult
}

/**
 * The app's side of the library page. An app installs one with [LibraryHost.install] when it starts; a second app
 * (the agent app) gives its own. Calls with "blocking" run off the main thread.
 */
interface LibraryHost {
    /** Blocking. The file for [key], or null when it is gone. */
    fun info(key: String): FileInfo?

    /** The account's API (sign-in included). */
    fun api(): MirzaApi

    /** Opens the app's tool for the file's sound at [atMs] (only called when [FileInfo.toolLabel] is set). */
    fun openTool(activity: Activity, key: String, atMs: Long) {}

    /** Opens the editor of the file's text, or of its [summary]; leaving it comes back to the page. */
    fun editText(activity: Activity, key: String, summary: Boolean) {}

    /** The button of [notice] was pressed, or it was put away ([closed]). [changed] runs when the page should read the file again. */
    fun answerNotice(activity: Activity, key: String, notice: FileNotice, closed: Boolean, changed: () -> Unit) {}

    /** Blocking. The file now lives in [libraryId]; the app updates its own record. */
    fun moved(key: String, libraryId: String)

    /** Blocking. Takes the file out of the library list. It must not delete any file or text (definition §4, 1). */
    fun removeFromLibrary(key: String)

    /**
     * Blocking. Saves the text and the title of a file that is only in the account as a file of this phone
     * ([FileInfo.canDownload]). The account's entry is not changed, and a second call makes no second file.
     */
    fun download(key: String): DownloadResult = DownloadResult.Failed

    /** Shares [text] as a file the user can send or save (the «خروجی» button). */
    fun exportText(activity: Activity, title: String, text: String)

    /** The «خروجی» button: by default [exportText]; an app may offer more forms (PDF, picture, audio, the original). */
    fun export(activity: Activity, key: String, title: String, text: String) = exportText(activity, title, text)

    /** Opens or shares the original file ([FileInfo.original]). */
    fun showOriginal(activity: Activity, key: String) {}

    /**
     * A card that shows the original itself (a picture, a PDF's first page) at the top of the page, where a recording
     * has its player; the app draws it, keeps it hidden until there is something to see, and opens its own viewer on
     * a tap. Null when the file has no original that can be seen here.
     */
    fun originalCard(activity: Activity, key: String): android.view.View? = null

    /** Shows [markdown] in [view]. An app with a Markdown reader draws headings, lists and tables; else as written. */
    fun showMarkdown(view: android.widget.TextView, markdown: String) { view.text = markdown }

    /** A button of [FileInfo.textAsk] was pressed ([second]: the second one). [changed] runs when the page should read the file again. */
    fun getText(activity: Activity, key: String, second: Boolean, changed: () -> Unit) {}

    /** Whether dates are written in the Jalali calendar. */
    fun jalali(): Boolean

    /**
     * The app's row of what is made from the file's text (minutes, study notes, translations, «+ پردازش»), drawn
     * by the app above the text; null when the app makes none for this file. [changed] is called on the main
     * thread when an output arrives, so the page can read the file again (a new summary shows in its tab).
     */
    fun outputsRow(activity: Activity, key: String, changed: () -> Unit): OutputsRow? = null

    /**
     * Blocking. The page key of the file the account knows as [serverId] (an answer of «بپرس» cites it), or null
     * when the library no longer lists it.
     */
    fun keyForServerId(serverId: String): String? = null

    /** Opens [file] (made by the agent, kept in the app's folder of made files) in another app, or shares it. */
    fun openMade(activity: Activity, file: java.io.File, share: Boolean) {}

    companion object {
        @Volatile private var installed: LibraryHost? = null

        fun install(host: LibraryHost) {
            installed = host
        }

        fun get(): LibraryHost? = installed
    }
}

/**
 * A file that has no text yet: what to say, and the buttons that get it ([LibraryHost.getText]). [progress]: it is
 * being made, there is nothing to press.
 */
data class TextAsk(val words: String, val action: String? = null, val second: String? = null, val progress: Boolean = false, val error: Boolean = false)

/** Where a file's summary stands when there is none yet. */
data class SummaryAsk(val making: Boolean = false, val error: String? = null)

/** A row of outputs that the app draws on the library page (see [LibraryHost.outputsRow]). */
interface OutputsRow {
    val view: android.view.View

    /** Draws the row again from the file as it is now; the page calls it after every load. */
    fun refresh()

    /** The page has the file's text: a row for a file that is only in the account keeps it to work on. */
    fun text(title: String, text: String) {}

    /** Whether a summary is being made now, or why the last ask failed; for the «خلاصه» tab. */
    fun summaryAsk(): SummaryAsk = SummaryAsk()

    /** The «خلاصه» tab's button. */
    fun makeSummary() {}

    /** Asks for a new name and gives it to the file. */
    fun rename() {}

    /** The last rows of the page's «⋯» menu, for this kind of file (its link, delete); [gone] runs after a delete. */
    fun menuItems(gone: () -> Unit): List<app.getmirza.qalam.SheetItem> = emptyList()

    /** Android's answer to a question a menu row asked (may the app change this file?). True when it was this row's. */
    fun onActivityResult(requestCode: Int, resultCode: Int): Boolean = false

    /** The page is closing: stop listening for outputs. */
    fun release()
}
