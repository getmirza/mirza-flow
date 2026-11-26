package app.getmirza.keyboard.full

import android.view.inputmethod.InputConnection

/** A selection read in one call: its text and its range in the field. */
internal data class SelectionSnapshot(val text: String, val start: Int, val end: Int)

/** One read of the whole field: all its text from the start and the selection (V2 review 1). */
internal data class FieldSnapshot(val text: String, val selStart: Int, val selEnd: Int)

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

    enum class FieldResult { NOT_WRITTEN, UNSURE, VERIFIED }

    /**
     * Writes [text] in place of [start]–[end] of a field that must read exactly [field] (V2 review 1, findings 1 and 3),
     * in one batch closed in all cases: the field is read just before the write; on Android 14+ one range replacement,
     * else the selection must take the range (read back) and the commit succeed. The field is read once more:
     * [FieldResult.VERIFIED] only when it is then exactly [field] with that range replaced; [FieldResult.UNSURE] when it
     * is neither that nor [field] (or there is no answer).
     */
    fun replaceInField(
        ic: InputConnection,
        field: String,
        start: Int,
        end: Int,
        text: String,
        rangeReplace: Boolean,
        read: () -> FieldSnapshot?,
    ): FieldResult {
        if (start < 0 || end < start || end > field.length) return FieldResult.NOT_WRITTEN
        ic.beginBatchEdit()
        try {
            ic.finishComposingText()
            if (read()?.text != field) return FieldResult.NOT_WRITTEN
            if (rangeReplace) {
                ic.replaceText(start, end, text, 1, null)
            } else {
                if (!ic.setSelection(start, end) || read() != FieldSnapshot(field, start, end)) return FieldResult.NOT_WRITTEN
                ic.commitText(text, 1)
            }
            val now = read()?.text
            return when (now) {
                field.substring(0, start) + text + field.substring(end) -> FieldResult.VERIFIED
                field -> FieldResult.NOT_WRITTEN
                else -> FieldResult.UNSURE
            }
        } finally {
            ic.endBatchEdit()
        }
    }
}
