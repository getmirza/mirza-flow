package app.getmirza.keyboard

import android.app.Activity

/**
 * An app built from these screens that runs its own update check (the full keyboard, fullkeyboard/mirza
 * MirzaUpdates) sets [manualCheck] at start; then the screens use it and make no [app.getmirza.qalam.AppUpdater].
 * Null in the voice keyboard: its update stays exactly as it was.
 */
object KeyboardUpdates {
    /** «بررسی به‌روزرسانی»: looks, answers on [Activity], then calls its second argument. */
    @Volatile var manualCheck: ((Activity, () -> Unit) -> Unit)? = null

    /** REFUSED: the downloaded file failed its check and this version will not install; the next one will come. */
    enum class Phase { NONE, DOWNLOADING, READY, FAILED, REFUSED }
    data class Progress(val phase: Phase, val percent: Int? = null)

    /** The found version's download, for Settings' footer ([UpdateFooter]); null when the app has no own updater. */
    @Volatile var progress: (() -> Progress)? = null
    /** Calls the given function on each change of [progress]; returns the way to stop. */
    @Volatile var watch: ((() -> Unit) -> (() -> Unit))? = null
    /** «نصب» once the download is done. */
    @Volatile var install: ((Activity) -> Unit)? = null
    /** «دوباره» after a failed download. */
    @Volatile var retry: ((Activity) -> Unit)? = null
}
