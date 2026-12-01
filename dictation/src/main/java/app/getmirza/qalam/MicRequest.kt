package app.getmirza.qalam

/**
 * The keyboard app's try screen asks for the microphone at the first tap of the keyboard's microphone (owner, 1 Dec:
 * no page of its own). The keyboard and the app run in one process: while the try screen shows it puts its question
 * here, and the keyboard calls it instead of saying that the microphone is not allowed. Main thread only.
 */
object MicRequest {
    var onTry: (() -> Unit)? = null
}
