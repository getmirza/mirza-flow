package app.getmirza.qalam

import app.getmirza.library.FileState

/** The app's bookkeeping (text status, sync state) → the one plain word the library shows ([FileState]). Pure. */
object LibraryStates {
    /**
     * [waiting]: the phone will send this file (the user is signed in and sync is on), so «فقط روی گوشی» would be
     * wrong: it is «منتظر ارسال». Failing and working come first: they say more than «synced».
     */
    fun of(sync: SyncState?, status: FileStatus, uploading: Boolean, waiting: Boolean, downloaded: Boolean = false): FileState = when {
        sync == SyncState.SERVER_ONLY && status == FileStatus.FAILED -> FileState.FAILED
        sync == SyncState.SERVER_ONLY && status == FileStatus.WORKING -> FileState.EXTRACTING
        sync == SyncState.SERVER_ONLY -> FileState.ONLY_SERVER
        status == FileStatus.FAILED -> FileState.FAILED
        status == FileStatus.WORKING -> if (uploading) FileState.SENDING else FileState.EXTRACTING
        // [downloaded]: it was «فقط روی سرور» and its text was brought here: the word now says where it is.
        status == FileStatus.READY && downloaded -> FileState.ON_PHONE
        status == FileStatus.READY -> FileState.READY
        sync == SyncState.SYNCED -> FileState.SYNCED
        sync == SyncState.UPLOADING -> FileState.SENDING
        sync == SyncState.TEXT_PENDING -> FileState.EXTRACTING
        sync == SyncState.TEXT_READY -> FileState.READY
        sync == SyncState.FAILED -> FileState.FAILED
        waiting -> FileState.WAITING
        else -> FileState.ONLY_PHONE
    }

    /** The state of a list entry. */
    fun of(entry: FileEntry, waiting: Boolean): FileState = of(entry.sync, entry.status, entry.percent != null, waiting, downloaded = entry.source?.accountKind != null)
}
