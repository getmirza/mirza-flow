package app.getmirza.keyboard.full

import android.view.inputmethod.InputConnection

/** A selection read in one call: its text and its range in the field. */
internal data class SelectionSnapshot(val text: String, val start: Int, val end: Int)

/**
 * Writes [text] in place of exactly the range of [snap] (wave 2b review D-1), or nothing. In one batch, closed in all
 * cases: the field must still read [snap] (one read just before the write); on Android 14+ one range replacement
 * (InputConnection.replaceText), else the selection must take the range, read back as [snap], and the commit must
 * succeed. Afterwards the written text is selected. False when anything did not hold.
 */
internal object MirzaRangeEdit {
    fun replace(
        ic: InputConnection,
        snap: SelectionSnapshot,
        text: String,
        rangeReplace: Boolean,
        read: () -> SelectionSnapshot?,
    ): Boolean {
        ic.beginBatchEdit()
        try {
            ic.finishComposingText()
            if (read() != snap) return false
            val written = if (rangeReplace) {
                ic.replaceText(snap.start, snap.end, text, 1, null)
            } else {
                if (!ic.setSelection(snap.start, snap.end) || read() != snap) return false
                ic.commitText(text, 1)
            }
            if (!written) return false
            ic.setSelection(snap.start, snap.start + text.length)
            return true
        } finally {
            ic.endBatchEdit()
        }
    }
}
