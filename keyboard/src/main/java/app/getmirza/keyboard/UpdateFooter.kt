package app.getmirza.keyboard

import app.getmirza.qalam.Dates
import app.getmirza.qalam.tr

/**
 * What Settings shows under its version line while a found version downloads (owner, 3 Dec): an open ring with the
 * percent, then «نصب», or a failure line with «دوباره». Only draws; the app's updater says the phase.
 */
object UpdateFooter {
    /** The ring turns: the download's size is not known yet. */
    const val TURNING = -1

    /** [ring]: 0..100, [TURNING], or null for no ring. */
    data class Look(val ring: Int?, val percent: String?, val line: String, val button: String?, val failed: Boolean = false)

    fun look(p: KeyboardUpdates.Progress): Look? = when (p.phase) {
        KeyboardUpdates.Phase.NONE -> null
        KeyboardUpdates.Phase.DOWNLOADING -> {
            val pc = p.percent?.coerceIn(0, 100)
            Look(pc ?: TURNING, pc?.let { Dates.persianDigits(tr("$it٪", "$it%")) }, tr("در حال دریافت نسخه‌ی تازه…", "Downloading the new version…"), null)
        }
        KeyboardUpdates.Phase.READY -> Look(null, null, tr("نسخه‌ی تازه دریافت شد.", "The new version is downloaded."), tr("نصب", "Install"))
        KeyboardUpdates.Phase.FAILED -> Look(null, null,
            tr("دریافت نسخه‌ی تازه کامل نشد. اتصال اینترنت را بررسی کنید و دوباره امتحان کنید.", "The new version didn't finish downloading. Check your internet connection and try again."),
            tr("دوباره", "Try again"), failed = true)
        KeyboardUpdates.Phase.REFUSED -> Look(null, null,
            tr("فایل نسخه‌ی تازه سالم نبود و نصب نمی‌شود. نسخه‌ی بعدی خودش می‌آید.", "The new version's file was not sound and won't be installed. The next version will come by itself."),
            null, failed = true)
    }
}
