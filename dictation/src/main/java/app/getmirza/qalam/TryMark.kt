package app.getmirza.qalam

/**
 * The first-run try's own mark: dictated text was written into a field while the try screen is up. The keyboard and
 * the try screen share the app's process, so the keyboard sets it as it writes and the screen is told at once
 * (review, 3 Dec: the install-wide first-dictation mark was set even when nothing was written, stayed set for later
 * typing, and the screen had to guess when to look). Cleared when the try screen is left.
 */
object TryMark {
    @Volatile var dictated = false
        private set
    var onWritten: (() -> Unit)? = null
    /** False while the try screen is not in front: a dictation in another app is not the try (review, 3 Dec). */
    @Volatile var listening = true

    fun written(intoField: Boolean) {
        if (!intoField || !listening) return
        dictated = true
        onWritten?.invoke()
    }

    fun reset() { dictated = false }
}
