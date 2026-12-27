package app.getmirza.qalam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileStatesTest {
    private val found = RecordingTexts.Result.Found("# متن")

    @Test
    fun `a readable text wins over everything else`() {
        assertEquals(FileStatus.READY, FileStates.recording(found, running = true, error = "x"))
    }

    @Test
    fun `a text made once but lost on the phone shows as failed, yet stays ready for the account`() {
        assertEquals(FileStatus.FAILED, FileStates.recording(RecordingTexts.Result.Lost, running = false, error = null))
        assertEquals(FileStatus.READY, FileStates.recordingForAccount(done = true, running = false, error = null))
    }

    @Test
    fun `a text the phone wrote is not ready for the account until the server's text takes its place`() {
        assertEquals(FileStatus.NONE, FileStates.recordingForAccount(done = true, running = false, error = null, onPhone = true))
        assertEquals(FileStatus.WORKING, FileStates.recordingForAccount(done = true, running = true, error = null, onPhone = true))
        // A failed try for the online text is not a failed file: the phone's text is still there.
        assertEquals(FileStatus.NONE, FileStates.recordingForAccount(done = true, running = false, error = "x", onPhone = true))
        assertEquals(FileStatus.READY, FileStates.recordingForAccount(done = true, running = false, error = null, onPhone = false))
    }

    @Test
    fun `a moving job is working even after an earlier error, then failed, then none`() {
        val none = RecordingTexts.Result.None
        assertEquals(FileStatus.WORKING, FileStates.recording(none, running = true, error = "old"))
        assertEquals(FileStatus.FAILED, FileStates.recording(none, running = false, error = "old"))
        assertEquals(FileStatus.NONE, FileStates.recording(none, running = false, error = null))
        assertEquals("waiting for an account is not a failure", FileStatus.NONE, FileStates.recording(none, running = false, error = FileStates.SIGN_IN_TEXTS[0]))
        assertEquals(FileStatus.WORKING, FileStates.recordingForAccount(done = false, running = true, error = "old"))
        assertEquals(FileStatus.NONE, FileStates.recordingForAccount(done = false, running = false, error = null))
    }

    @Test
    fun `a document is working until it is ready or failed`() {
        val base = SourceItem(id = 1, kind = SourceKind.DOCUMENT, title = "t", createdSec = 0)
        assertEquals(FileStatus.WORKING, FileStates.source(base))
        assertEquals(FileStatus.FAILED, FileStates.source(base.copy(error = "e")))
        assertEquals(FileStatus.READY, FileStates.source(base.copy(error = "e", mdUri = "content://x")))
    }

    @Test
    fun `the sign-in stop is known in both languages, other errors are not`() {
        assertTrue(FileStates.isSignInError("برای گرفتن متن وارد حساب میرزا شوید."))
        assertTrue(FileStates.isSignInError("Sign in to Mirza to get the text."))
        assertTrue(FileStates.isSignInError(LibraryTranscriber.SIGN_IN_ERROR))
        assertFalse(FileStates.isSignInError("Not enough credit"))
        assertFalse(FileStates.isSignInError(null))
    }

    @Test
    fun `account data is reset only when a different account signs in`() {
        assertEquals(AccountData.Action.NONE, AccountData.decide(userId = "", owner = "a"))
        assertEquals(AccountData.Action.NONE, AccountData.decide(userId = "a", owner = "a"))
        assertEquals(AccountData.Action.ADOPT, AccountData.decide(userId = "a", owner = ""))
        assertEquals(AccountData.Action.RESET, AccountData.decide(userId = "b", owner = "a"))
    }

    @Test
    fun `a recording's text phase follows one order - made, sending, writing, waiting, then the saved stop`() {
        val none = TextJob()
        assertEquals(TextPhase.NONE, FileStates.textPhase(none, working = false, uploadPercent = null))
        assertEquals(TextPhase.WAITING, FileStates.textPhase(none.copy(queued = true), working = false, uploadPercent = null))
        assertEquals(TextPhase.UPLOADING, FileStates.textPhase(none.copy(queued = true), working = true, uploadPercent = 40))
        assertEquals(TextPhase.WRITING, FileStates.textPhase(none.copy(queued = true, mediaUrl = "u"), working = true, uploadPercent = null))
        assertEquals(TextPhase.NEEDS_SIGN_IN, FileStates.textPhase(none.copy(error = "Sign in to Mirza to get the text."), working = false, uploadPercent = null))
        assertEquals(TextPhase.FAILED, FileStates.textPhase(none.copy(error = "Not enough credit."), working = false, uploadPercent = null))
        // A retry in progress is shown as moving, not as the old error.
        assertEquals(TextPhase.WRITING, FileStates.textPhase(none.copy(error = "Not enough credit."), working = true, uploadPercent = null))
        // A made text wins, even while its title and summary are still being fetched.
        assertEquals(TextPhase.READY, FileStates.textPhase(none.copy(mdUri = "content://t", extrasPending = true), working = true, uploadPercent = null))
    }
}
