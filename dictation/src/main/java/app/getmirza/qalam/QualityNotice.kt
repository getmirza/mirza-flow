package app.getmirza.qalam

import android.app.Activity

/**
 * No question is shown any more (owner, 22 Dec 2026): the content-free quality counts are on by default and the person can
 * turn them off in the privacy page. Kept as a no-op so the callers need no change.
 */
object QualityNotice {
    /** Always false: there is nothing to show, so the caller carries on at once. */
    @Suppress("UNUSED_PARAMETER")
    fun showOnce(activity: Activity, onClose: () -> Unit): Boolean = false
}
