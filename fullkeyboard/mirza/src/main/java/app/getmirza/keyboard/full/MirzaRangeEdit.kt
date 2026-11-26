package app.getmirza.keyboard.full

import android.view.inputmethod.InputConnection

/** A selection read in one call: its text and its range in the field. */
internal data class SelectionSnapshot(val text: String, val start: Int, val end: Int)

/** One read of the whole field: all its text from the start and the selection (V2 review 1). */
internal data class FieldSnapshot(val text: String, val selStart: Int, val selEnd: Int)

/**
 * Writes [text] in place of exactly the range of [snap] (wave 2b review D-1), or nothing. The field must still read
 * [snap] (one read inside the batch, before anything is sent); on Android 14+ one range replacement
 * (InputConnection.replaceText), else the selection takes the range in a batch of its own, read back as [snap] once
 * that batch closed, and the commit follows in a second checked batch. Batches are closed in all cases. Every check of
 * a result reads after the batch closed (V2 review 2 A): a Compose text field applies a batch's edits only then. The
 * written text is selected afterwards; that is checked by one more read (review R8).
 */
internal object MirzaRangeEdit {
    enum class Result { NOT_WRITTEN, WRITTEN, WRITTEN_SELECTED }

    /** Opens a batch, runs [block] and closes the batch whatever happens. */
    private inline fun <T> batch(ic: InputConnection, block: () -> T): T {
        ic.beginBatchEdit()
        try {
            return block()
        } finally {
            ic.endBatchEdit()
        }
    }

    /** Android 13 and older: the selection takes [start]–[end] in its own batch, checked once it closed. */
    private fun selectFirst(ic: InputConnection, start: Int, end: Int, before: () -> Boolean, after: () -> Boolean): Boolean {
        val sent = batch(ic) { ic.finishComposingText(); before() && ic.setSelection(start, end) }
        return sent && after()
    }

    fun replace(
        ic: InputConnection,
        snap: SelectionSnapshot,
        text: String,
        rangeReplace: Boolean,
        read: () -> SelectionSnapshot?,
    ): Result {
        if (!rangeReplace && !selectFirst(ic, snap.start, snap.end, { read() == snap }, { read() == snap })) return Result.NOT_WRITTEN
        val written = batch(ic) {
            ic.finishComposingText()
            if (read() != snap) return Result.NOT_WRITTEN
            val sent = if (rangeReplace) ic.replaceText(snap.start, snap.end, text, 1, null) else ic.commitText(text, 1)
            if (sent) ic.setSelection(snap.start, snap.start + text.length)
            sent
        }
        if (!written) return Result.NOT_WRITTEN
        val selected = read() == SelectionSnapshot(text, snap.start, snap.start + text.length)
        return if (selected) Result.WRITTEN_SELECTED else Result.WRITTEN
    }

    enum class FieldResult { NOT_WRITTEN, UNSURE, VERIFIED }

    /**
     * Writes [text] in place of [start]–[end] of a field that must read exactly [field] (V2 review 1, findings 1 and 3):
     * checked by one read inside the write's batch, before anything is sent; on Android 14+ one range replacement; without
     * it, or when the app refuses it, the selection takes the range first in a batch of its own (read back once closed) and the commit follows. The
     * field is read once more after the batch closed (V2 review 2 A): [FieldResult.VERIFIED] only when it is then
     * exactly [field] with that range replaced; [FieldResult.NOT_WRITTEN] when it is still [field];
     * [FieldResult.UNSURE] for anything else (the app changed what it was given, or no answer).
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
        val selected = FieldSnapshot(field, start, end)
        if (rangeReplace) {
            val checked = batch(ic) {
                ic.finishComposingText()
                (read()?.text == field).also { if (it) ic.replaceText(start, end, text, 1, null) }
            }
            if (!checked) return FieldResult.NOT_WRITTEN
        }
        // No range replacement, or the app refused or ignored it and left the text as it was (Chrome on Android 15
        // answers true and changes nothing, seen on the emulator): the checked selection first, then the commit. A
        // refusal that changed the text is judged by the read.
        if (!rangeReplace || read()?.text == field) {
            if (!selectFirst(ic, start, end, { read()?.text == field }, { read() == selected })) return FieldResult.NOT_WRITTEN
            if (!batch(ic) { ic.finishComposingText(); read() == selected && ic.commitText(text, 1) }) return FieldResult.NOT_WRITTEN
        }
        return when (read()?.text) {
            field.substring(0, start) + text + field.substring(end) -> FieldResult.VERIFIED
            field -> FieldResult.NOT_WRITTEN
            else -> FieldResult.UNSURE
        }
    }
}
