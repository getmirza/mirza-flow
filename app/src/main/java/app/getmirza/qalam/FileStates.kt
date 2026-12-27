package app.getmirza.qalam

/**
 * The one place that decides what a file's text state is, from what is stored about it. Every list, page and sync
 * snapshot asks here instead of reading the raw fields itself, so two screens never show the same file differently
 * (owner, 9 Azar 1405: make the implicit state machines explicit).
 *
 * Recording text: none → working (queued, uploading, reading on the server) → ready, or failed (an error, or a text
 * made once that cannot be read on this phone any more). A document or link: working → ready or failed.
 */
/** The steps of a recording's text, as the user sees them ([FileStates.textPhase]). */
enum class TextPhase { NONE, WAITING, UPLOADING, WRITING, READY, NEEDS_SIGN_IN, FAILED }

object FileStates {
    /** On this phone: [read] is the recording's text as the phone can read it now, [running] its job is moving. */
    fun recording(read: RecordingTexts.Result, running: Boolean, error: String?): FileStatus = when {
        read is RecordingTexts.Result.Found -> FileStatus.READY
        // Made once, unreadable now: «دوباره» brings it back, like a text that failed.
        read == RecordingTexts.Result.Lost -> FileStatus.FAILED
        running -> FileStatus.WORKING
        // Nothing went wrong: it waits for an account, or for the model on the phone.
        error != null && !isSignInError(error) -> FileStatus.FAILED
        else -> FileStatus.NONE
    }

    /**
     * For the account: the server made the text, so it is ready there even when this phone lost its copy ([done] is
     * the job's own record, not whether the phone can read the file).
     *
     * A text the phone wrote itself ([onPhone]) is not in the account: the account is told «no text», never «ready»,
     * so no other phone is promised a text it cannot bring back. While the server writes it again it is «working»;
     * a try at that which failed changes nothing for the account.
     */
    fun recordingForAccount(done: Boolean, running: Boolean, error: String?, onPhone: Boolean = false): FileStatus = when {
        done && !onPhone -> FileStatus.READY
        running -> FileStatus.WORKING
        onPhone -> FileStatus.NONE
        error != null -> FileStatus.FAILED
        else -> FileStatus.NONE
    }

    /**
     * Where a recording's text job stands, for the words on its page. [working] is the job running in this process
     * right now; [uploadPercent] is set while its audio is being sent. A made text wins; then what is happening now;
     * then what the saved job says.
     */
    fun textPhase(job: TextJob, working: Boolean, uploadPercent: Int?): TextPhase = when {
        job.done -> TextPhase.READY
        uploadPercent != null -> TextPhase.UPLOADING
        working -> TextPhase.WRITING
        job.queued -> TextPhase.WAITING
        isSignInError(job.error) -> TextPhase.NEEDS_SIGN_IN
        job.error != null -> TextPhase.FAILED
        else -> TextPhase.NONE
    }

    /** A link, document or text the user brought in: it is read as soon as it is added. */
    fun source(item: SourceItem): FileStatus = when {
        item.done -> FileStatus.READY
        item.error != null -> FileStatus.FAILED
        else -> FileStatus.WORKING
    }

    /**
     * The stored error says the text stopped only for want of a signed-in account. The error is saved in the app's
     * language of that moment, so both languages count: a user who switches language still gets the text after
     * signing in.
     */
    fun isSignInError(error: String?): Boolean = error != null && error in SIGN_IN_TEXTS

    /** The message in both languages; [LibraryTranscriber.SIGN_IN_ERROR] shows the one for the app's language. */
    val SIGN_IN_TEXTS = listOf("برای گرفتن متن وارد حساب میرزا شوید.", "Sign in to Mirza to get the text.")
}
