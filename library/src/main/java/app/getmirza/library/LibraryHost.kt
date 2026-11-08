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
    /** The name of the app's own page for this file (audio cutting, notes, processing), or null when it has none. */
    val editLabel: String? = null,
    /** A summary already made and saved for the file, or null. The summary tab shows it; with none it says «به‌زودی». */
    val summary: String? = null,
    /** True when "remove from library" is offered: a file the app can leave out without deleting anything. */
    val canRemove: Boolean = false,
)

/**
 * The app's side of the library page. An app installs one with [LibraryHost.install] when it starts; a second app
 * (the agent app) gives its own. Calls with "blocking" run off the main thread.
 */
interface LibraryHost {
    /** Blocking. The file for [key], or null when it is gone. */
    fun info(key: String): FileInfo?

    /** The account's API (sign-in included). */
    fun api(): MirzaApi

    /** Opens the app's own editing page for the file (only called when [FileInfo.editLabel] is set). */
    fun openEditor(activity: Activity, key: String)

    /** Blocking. The file now lives in [libraryId]; the app updates its own record. */
    fun moved(key: String, libraryId: String)

    /** Blocking. Takes the file out of the library list. It must not delete any file or text (definition §4, 1). */
    fun removeFromLibrary(key: String)

    /** Shares [text] as a file the user can send or save (the «خروجی» button). */
    fun exportText(activity: Activity, title: String, text: String)

    /** Whether dates are written in the Jalali calendar. */
    fun jalali(): Boolean

    companion object {
        @Volatile private var installed: LibraryHost? = null

        fun install(host: LibraryHost) {
            installed = host
        }

        fun get(): LibraryHost? = installed
    }
}
