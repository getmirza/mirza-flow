package app.getmirza.qalam

/** What a voice command needs from the field the keyboard writes into. */
interface CommandField {
    /** Up to [max] characters before the cursor, or null when the field does not answer. */
    fun before(max: Int): String?
    /** Deletes [count] characters before the cursor and writes [text] there, as one edit. */
    fun replaceBefore(count: Int, text: String): Boolean
    /** True when the field's own action is «send». */
    fun canSend(): Boolean
    fun send(): Boolean
}

/**
 * Runs a [VoiceCommand] on the field (spec ص۷). Every command can be taken back (plan V5): for [UNDO_MS] the panel's
 * button undoes it, and «برگردون» undoes the last command while the text it wrote is still before the cursor.
 * «بفرست» waits [UNDO_MS] before it sends, because a sent message cannot come back.
 */
class VoiceCommandRunner(
    private val field: () -> CommandField?,
    private val postDelayed: (Long, () -> Unit) -> Unit,
    /** The note or the button changed: the panel draws itself again. */
    private val changed: () -> Unit = {},
) {
    /** One command's change at the cursor: [removed] was before the cursor and [inserted] took its place. */
    private data class Edit(val removed: String, val inserted: String)

    private var last: Edit? = null
    private var sendPending = false
    private var generation = 0

    /** The panel's status line, or null. */
    var note: String? = null
        private set

    /** True for [UNDO_MS] after a command: the panel's button takes it back. */
    var undoOpen = false
        private set

    /** Ordinary dictated text was written: the last command can no longer be taken back. */
    fun textWritten() {
        last = null
        close()
    }

    /** Runs [command]; false when the field could not be reached. */
    fun run(command: VoiceCommand): Boolean {
        if (command == VoiceCommand.UNDO) return undo()
        val f = field() ?: return false
        if (sendPending) cancelSend()
        when (command) {
            VoiceCommand.PERIOD, VoiceCommand.COMMA, VoiceCommand.QUESTION -> {
                val before = f.before(LOOKBACK) ?: return false
                val spaces = before.length - before.trimEnd(' ').length
                val latin = before.lastOrNull { it.isLetter() }?.let { it in 'A'..'Z' || it in 'a'..'z' } == true
                val mark = when (command) {
                    VoiceCommand.PERIOD -> "."
                    VoiceCommand.COMMA -> if (latin) "," else "،"
                    else -> if (latin) "?" else "؟"
                }
                return edit(f, Edit(before.takeLast(spaces), "$mark "), when (command) {
                    VoiceCommand.PERIOD -> tr("نقطه گذاشته شد", "Full stop added")
                    VoiceCommand.COMMA -> tr("ویرگول گذاشته شد", "Comma added")
                    else -> tr("علامت سؤال گذاشته شد", "Question mark added")
                })
            }
            VoiceCommand.NEW_LINE -> {
                val before = f.before(LOOKBACK) ?: return false
                val spaces = before.length - before.trimEnd(' ').length
                return edit(f, Edit(before.takeLast(spaces), "\n"), tr("خط بعد", "New line"))
            }
            VoiceCommand.DELETE_SENTENCE -> {
                val before = f.before(SENTENCE_LOOKBACK) ?: return false
                val start = lastSentenceStart(before)
                if (start == before.length) return say(tr("جمله‌ای برای پاک کردن نیست", "No sentence to delete"))
                return edit(f, Edit(before.substring(start), ""), tr("جملهٔ آخر پاک شد", "Last sentence deleted"))
            }
            VoiceCommand.SEND -> {
                if (!f.canSend()) return say(tr("این کادر دکمهٔ فرستادن ندارد", "This field has no send button"))
                last = null
                sendPending = true
                open(tr("فرستاده می‌شود؛ برای لغو، دکمه را بزنید", "Sending; tap the button to cancel"))
                val gen = generation
                postDelayed(UNDO_MS) {
                    if (!sendPending || gen != generation) return@postDelayed
                    sendPending = false
                    field()?.send()
                    close()
                    changed()
                }
                return true
            }
            VoiceCommand.UNDO -> return undo()
        }
    }

    /** Takes back the last command: a send that has not gone yet, or the text change if it is still there. */
    fun undo(): Boolean {
        if (sendPending) {
            cancelSend()
            return say(tr("فرستادن لغو شد", "Send cancelled"))
        }
        val edit = last ?: return say(tr("فرمانی برای برگرداندن نیست", "Nothing to undo"))
        val f = field() ?: return false
        last = null
        if (f.before(edit.inserted.length) != edit.inserted) return say(tr("متن عوض شده و برنمی‌گردد", "The text changed; nothing undone"))
        if (!f.replaceBefore(edit.inserted.length, edit.removed)) return say(tr("برنگشت", "Not undone"))
        return say(tr("برگشت", "Undone"))
    }

    private fun cancelSend() {
        sendPending = false
        generation++
    }

    private fun edit(f: CommandField, edit: Edit, done: String): Boolean {
        if (!f.replaceBefore(edit.removed.length, edit.inserted)) return say(tr("کادر نپذیرفت", "The field refused"))
        last = edit
        open(done + tr("؛ برای برگرداندن، دکمه را بزنید", "; tap the button to undo"))
        return true
    }

    /** A note with no undo. */
    private fun say(text: String): Boolean {
        close()
        note = text
        changed()
        val gen = generation
        postDelayed(UNDO_MS) { if (gen == generation && !undoOpen) { note = null; changed() } }
        return true
    }

    private fun open(text: String) {
        generation++
        note = text
        undoOpen = true
        changed()
        val gen = generation
        postDelayed(UNDO_MS) {
            if (gen != generation || sendPending) return@postDelayed
            close()
            changed()
        }
    }

    private fun close() {
        generation++
        undoOpen = false
        note = null
    }

    companion object {
        const val UNDO_MS = 3_000L
        private const val LOOKBACK = 64
        private const val SENTENCE_LOOKBACK = 2_000
        private const val ENDS = ".!?؟\n"

        /**
         * Where the last sentence before the cursor starts: after the end mark of the sentence before it, past the
         * spaces there. A sentence keeps its own end mark and the spaces after it. [before].length: nothing to delete.
         */
        fun lastSentenceStart(before: String): Int {
            var end = before.length
            while (end > 0 && before[end - 1].isWhitespace()) end--
            if (end == 0) return before.length
            var i = end - 1
            if (before[i] in ENDS) i--
            while (i >= 0 && before[i] !in ENDS) i--
            var start = i + 1
            while (start < end && before[start] == ' ') start++
            return start
        }
    }
}
