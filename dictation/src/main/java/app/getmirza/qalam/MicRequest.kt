package app.getmirza.qalam

/**
 * The keyboard app's try screen asks for the microphone at the first tap of the keyboard's microphone (owner, 1 Dec:
 * no page of its own). The keyboard and the app run in one process: while the try screen shows it puts its question
 * here, and the keyboard calls it instead of saying that the microphone is not allowed. Main thread only.
 */
object MicRequest {
    /**
     * Returns true when the try screen asked Android. False when that screen is not in front (the person went to
     * another app, review 1 Dec, finding 4): then the keyboard says what to do as everywhere else.
     */
    var onTry: (() -> Boolean)? = null
}
