package app.getmirza.qalam

import app.getmirza.library.FileState
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryStatesTest {
    private fun of(sync: SyncState?, status: FileStatus, uploading: Boolean = false, waiting: Boolean = false) = LibraryStates.of(sync, status, uploading, waiting)

    @Test fun `a ready text is ready wherever it is synced`() {
        assertEquals(FileState.READY, of(SyncState.SYNCED, FileStatus.READY))
        assertEquals(FileState.READY, of(SyncState.LOCAL_ONLY, FileStatus.READY))
    }

    @Test fun `failing and working come before synced`() {
        assertEquals(FileState.FAILED, of(SyncState.SYNCED, FileStatus.FAILED))
        assertEquals(FileState.SENDING, of(SyncState.SYNCED, FileStatus.WORKING, uploading = true))
        assertEquals(FileState.EXTRACTING, of(SyncState.SYNCED, FileStatus.WORKING))
    }

    @Test fun `a file only in the account is only on the server unless its text stops`() {
        assertEquals(FileState.ONLY_SERVER, of(SyncState.SERVER_ONLY, FileStatus.NONE))
        assertEquals(FileState.ONLY_SERVER, of(SyncState.SERVER_ONLY, FileStatus.READY))
        assertEquals(FileState.FAILED, of(SyncState.SERVER_ONLY, FileStatus.FAILED))
        assertEquals(FileState.EXTRACTING, of(SyncState.SERVER_ONLY, FileStatus.WORKING))
    }

    @Test fun `a file not yet sent waits when the phone will send it and is only on the phone otherwise`() {
        assertEquals(FileState.WAITING, of(SyncState.LOCAL_ONLY, FileStatus.NONE, waiting = true))
        assertEquals(FileState.ONLY_PHONE, of(SyncState.LOCAL_ONLY, FileStatus.NONE, waiting = false))
        assertEquals(FileState.SYNCED, of(SyncState.SYNCED, FileStatus.NONE, waiting = true))
    }
}
