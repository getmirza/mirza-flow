package app.getmirza.qalam

/** What a voice command needs from the field the keyboard writes into. */
interface CommandField {
    /** The editor session: it changes when the keyboard moves to another field or closes. */
    val session: Int
    /** The selection as start to end (equal for a plain cursor), or null when the field does not answer. */
    fun selection(): Pair<Int, Int>?
    /** Up to [max] characters before the cursor, or null when the field does not answer. */
    fun before(max: Int): String?
    /** Up to [max] characters after the cursor, or null when the field does not answer. */
    fun after(max: Int): String?
    /** Deletes [count] characters before the cursor and writes [text] there, as one edit. */
    fun replaceBefore(count: Int, text: String): Boolean
}

/**
 * Runs a [VoiceCommand] on the field (spec ص۷). Every command only writes a mark at the cursor, so every command can be
 * taken back (plan V5): for [UNDO_MS] the panel's button undoes it, and «برگردون» undoes the last command while the
 * editor session, the cursor and the text around it are as the command left them. There is no send and no delete in
 * this release (review 2; keyboard/VOICE_COMMANDS.md §4).
 */
class VoiceCommandRunner(
    private val field: () -> CommandField?,
    private val postDelayed: (Long, () -> Unit) -> Unit,
    /** The note or the button changed: the panel draws itself again. */
    private val changed: () -> Unit = {},
) {
    /**
     * One command's change at the cursor: [removed] was before the cursor and [inserted] took its place, in editor
     * [session], leaving the cursor at [cursor] with [contextBefore] before [inserted] and [contextAfter] after it.
     */
    private data class Edit(
        val removed: String,
        val inserted: String,
        val session: Int,
        val cursor: Int,
        val contextBefore: String,
        val contextAfter: String,
    )

    private var last: Edit? = null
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

    /**
     * The input started again or finished (another field, the same field restarted, the keyboard hidden or gone): the
     * undo record ends here, even when the editor and its text look the same (review 2, finding 2: a chat app may
     * reuse one text box for another chat).
     */
    fun fieldChanged() {
        val had = last != null || note != null
        last = null
        close()
        if (had) changed()
    }

    /** Runs [command]; false when the field could not be reached. */
    fun run(command: VoiceCommand): Boolean {
        if (command == VoiceCommand.UNDO) return undo()
        val f = field() ?: return false
        // A command never replaces selected text, and a field that does not say where the selection is may have some:
        // the command does nothing then (review 2, finding 3).
        val sel = f.selection() ?: return say(tr("کادر جواب نداد؛ فرمان اجرا نشد", "The field did not answer; the command did nothing"))
        if (sel.first != sel.second) return say(tr("متنی انتخاب شده؛ فرمان اجرا نشد", "Text is selected; the command did nothing"))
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
                return edit(f, sel.first, before.takeLast(spaces), "$mark ", when (command) {
                    VoiceCommand.PERIOD -> tr("نقطه گذاشته شد", "Full stop added")
                    VoiceCommand.COMMA -> tr("ویرگول گذاشته شد", "Comma added")
                    else -> tr("علامت سؤال گذاشته شد", "Question mark added")
                })
            }
            VoiceCommand.NEW_LINE -> {
                val before = f.before(LOOKBACK) ?: return false
                val spaces = before.length - before.trimEnd(' ').length
                return edit(f, sel.first, before.takeLast(spaces), "\n", tr("خط بعد", "New line"))
            }
            VoiceCommand.UNDO -> return false
        }
    }

    /** Takes back the last command's text change, if the field is as the command left it. */
    fun undo(): Boolean {
        val edit = last ?: return say(tr("فرمانی برای برگرداندن نیست", "Nothing to undo"))
        last = null
        val f = field() ?: return say(tr("متن عوض شده و برنمی‌گردد", "The text changed; nothing undone"))
        if (!unchangedSince(f, edit)) return say(tr("متن عوض شده و برنمی‌گردد", "The text changed; nothing undone"))
        if (!f.replaceBefore(edit.inserted.length, edit.removed)) return say(tr("برنگشت", "Not undone"))
        return say(tr("برگشت", "Undone"))
    }

    /** Same editor, the cursor where the command left it, and the same text on both sides. */
    private fun unchangedSince(f: CommandField, e: Edit): Boolean {
        if (f.session != e.session) return false
        if (f.selection() != (e.cursor to e.cursor)) return false
        // The same windows as at the edit, so text that appeared where there was none is seen too.
        if (f.before(CONTEXT + e.inserted.length) != e.contextBefore + e.inserted) return false
        return f.after(CONTEXT) == e.contextAfter
    }

    private fun edit(f: CommandField, at: Int, removed: String, inserted: String, done: String): Boolean {
        val sessionAtStart = f.session
        if (!f.replaceBefore(removed.length, inserted)) return say(tr("کادر نپذیرفت", "The field refused"))
        val cursor = at - removed.length + inserted.length
        val before = f.before(CONTEXT + inserted.length)
        val after = f.after(CONTEXT)
        // The undo is kept only when the field shows the edit where it was made (review 1, finding 3).
        last = if (before != null && after != null && before.endsWith(inserted) && f.selection() == (cursor to cursor)) {
            Edit(removed, inserted, sessionAtStart, cursor, before.dropLast(inserted.length), after)
        } else {
            null
        }
        if (last == null) return say(done)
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
            if (gen != generation) return@postDelayed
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
        /** Text checked on each side of a command's edit before it is taken back. */
        private const val CONTEXT = 32
    }
}
