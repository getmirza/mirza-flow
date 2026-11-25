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
}
