package app.getmirza.keyboard.full

import android.view.inputmethod.InputConnection

/** A selection read in one call: its text and its range in the field. */
internal data class SelectionSnapshot(val text: String, val start: Int, val end: Int)

/**
 * Writes [text] in place of exactly the range of [snap] (wave 2b review D-1), or nothing. In one batch, closed in all
 * cases: the field must still read [snap] (one read just before the write); on Android 14+ one range replacement
 * (InputConnection.replaceText), else the selection must take the range, read back as [snap], and the commit must
 * succeed. Afterwards the written text is selected; that is checked by one more read (review R8).
 */
internal object MirzaRangeEdit {
    enum class Result { NOT_WRITTEN, WRITTEN, WRITTEN_SELECTED }

    fun replace(
        ic: InputConnection,
        snap: SelectionSnapshot,
        text: String,
        rangeReplace: Boolean,
        read: () -> SelectionSnapshot?,
    ): Result {
        ic.beginBatchEdit()
        try {
            ic.finishComposingText()
            if (read() != snap) return Result.NOT_WRITTEN
            val written = if (rangeReplace) {
                ic.replaceText(snap.start, snap.end, text, 1, null)
            } else {
                if (!ic.setSelection(snap.start, snap.end) || read() != snap) return Result.NOT_WRITTEN
                ic.commitText(text, 1)
            }
            if (!written) return Result.NOT_WRITTEN
            val selected = ic.setSelection(snap.start, snap.start + text.length) &&
                read() == SelectionSnapshot(text, snap.start, snap.start + text.length)
            return if (selected) Result.WRITTEN_SELECTED else Result.WRITTEN
        } finally {
            ic.endBatchEdit()
        }
    }
}
