package app.getmirza.qalam

/** What a voice command needs from the field the keyboard writes into. */
interface CommandField {
    /** The input session now: it changes with every input start or finish, also a restart on the same field. */
    val session: Int
    /** The selection as start to end (equal for a plain cursor), or null when the field does not answer. */
    fun selection(): Pair<Int, Int>?
    /** Up to [max] characters before the cursor, or null when the field does not answer. */
    fun before(max: Int): String?
    /** Up to [max] characters after the cursor, or null when the field does not answer. */
    fun after(max: Int): String?
    /** Writes [text] in place of exactly [start] to [end] (a range, never the selection); the cursor ends after it. */
    fun replace(start: Int, end: Int, text: String): Boolean
    /** Runs [block] as one edit of the field. */
    fun <T> batch(block: () -> T): T
}

/**
 * Runs a [VoiceCommand] on the field (spec ص۷). Every command only writes a mark at the cursor, so every command can be
 * taken back (plan V5). There is no send and no delete in this release (review 2; keyboard/VOICE_COMMANDS.md §4).
 *
 * One rule for every write, a command or its undo ([change], review 3): inside one batch the input session must be the
 * expected one and the cursor plain and where expected; then exactly one range, ending at the cursor, is replaced.
 * Anything else: nothing is written.
 */
class VoiceCommandRunner(
    private val field: () -> CommandField?,
    private val postDelayed: (Long, () -> Unit) -> Unit,
    /** The note or the button changed: the panel draws itself again. */
    private val changed: () -> Unit = {},
) {
    /**
     * One command's change: [removed] ended at the cursor and [inserted] took its place, in input [session], leaving
     * the cursor at [cursor] with [contextBefore] before [inserted] and [contextAfter] after it.
     */
    private class Edit(
        val removed: String,
        val inserted: String,
        val session: Int,
        val cursor: Int,
        val contextBefore: String,
        val contextAfter: String,
    ) {
        /** The editor reported the command's own edit back. */
        var reported = false
    }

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

    /**
     * The editor reported its selection (`onUpdateSelection`). The first report with the cursor where the command left
     * it is the command's own edit coming back. Every other report is a change the command did not make (the person, or
     * the app writing the draft again, even with the same text and cursor): the undo ends (review 3, finding 3).
     */
    fun selectionReported(start: Int, end: Int) {
        val edit = last ?: return
        if (!edit.reported && start == end && start == edit.cursor) { edit.reported = true; return }
        fieldChanged()
    }

    /**
     * Runs [command] of a dictation whose recording began in input session [session]: in another session nothing is
     * written (review 3, finding 2). False when the field could not be reached.
     */
    fun run(command: VoiceCommand, session: Int): Boolean {
        if (command == VoiceCommand.UNDO) return undo()
        val f = field() ?: return false
        var removed = ""
        var inserted = ""
        val written = change(f, session, cursor = null) { before ->
            val spaces = before.length - before.trimEnd(' ').length
            val word = before.dropLast(spaces)
            // The range always holds the last character before the cursor, written again as it was: a range edit needs
            // a range, and a mark with nothing before it has no place to go.
            if (word.isEmpty()) return@change null
            // A mark never starts a line (review 4, E); a new line after a line break is an empty line, as asked.
            if (command != VoiceCommand.NEW_LINE && (word.last() == '\n' || word.last() == '\r')) return@change null
            // A «.» or «،» right after a word may be the recogniser's own, put at the end of the last dictation by itself:
            // the mark asked for takes its place («میام.» + «علامت سوال» is «میام؟», not «میام.؟»; Trello «نقطه و ویرگول
            // زائد دیکته», 21 Dec 2026). Not after a Latin letter: there the dot may be a short form's («etc.»).
            val stale = if (command != VoiceCommand.NEW_LINE && word.length >= 2 && word.last() in ".،," &&
                word[word.length - 2].let { it.isLetterOrDigit() && it !in 'A'..'Z' && it !in 'a'..'z' }) 1 else 0
            val base = word.dropLast(stale)
            val kept = base.takeLast(if (base.length >= 2 && Character.isSurrogatePair(base[base.length - 2], base.last())) 2 else 1)
            val latin = word.lastOrNull { it.isLetter() }?.let { it in 'A'..'Z' || it in 'a'..'z' } == true
            removed = before.takeLast(kept.length + stale + spaces)
            inserted = kept + when (command) {
                VoiceCommand.PERIOD -> ". "
                VoiceCommand.COMMA -> if (latin) ", " else "، "
                VoiceCommand.QUESTION -> if (latin) "? " else "؟ "
                VoiceCommand.EXCLAIM -> "! "
                else -> NEW_LINE
            }
            removed to inserted
        }
        val cursor = written ?: return say(tr("فرمان اجرا نشد", "The command did nothing"))
        val done = when (command) {
            VoiceCommand.PERIOD -> tr("نقطه گذاشته شد", "Full stop added")
            VoiceCommand.COMMA -> tr("ویرگول گذاشته شد", "Comma added")
            VoiceCommand.QUESTION -> tr("علامت سؤال گذاشته شد", "Question mark added")
            VoiceCommand.EXCLAIM -> tr("علامت تعجب گذاشته شد", "Exclamation mark added")
            else -> tr("خط بعد", "New line")
        }
        val before = f.before(CONTEXT + inserted.length)
        val after = f.after(CONTEXT)
        // The undo is kept only when the field shows the edit where it was made (review 1, finding 3).
        last = if (before != null && after != null && before.endsWith(inserted) && f.selection() == (cursor to cursor)) {
            // An edit that leaves the cursor where it was (a new line in place of one space) gets no report from the
            // editor, so none is waited for: every report from now on is a change the command did not make (review 4, G).
            Edit(removed, inserted, session, cursor, before.dropLast(inserted.length), after).apply { reported = removed.length == inserted.length }
        } else {
            null
        }
        if (last == null) return say(done)
        open(done + tr("؛ برای برگرداندن، دکمه را بزنید", "; tap the button to undo"))
        return true
    }

    /** Takes back the last command's text change, if the field is as the command left it. */
    fun undo(): Boolean {
        val edit = last ?: return say(tr("فرمانی برای برگرداندن نیست", "Nothing to undo"))
        last = null
        val f = field() ?: return say(tr("متن عوض شده و برنمی‌گردد", "The text changed; nothing undone"))
        val written = change(f, edit.session, edit.cursor) {
            // The same windows as at the edit, so text that appeared where there was none is seen too.
            val same = f.before(CONTEXT + edit.inserted.length) == edit.contextBefore + edit.inserted && f.after(CONTEXT) == edit.contextAfter
            if (same) edit.inserted to edit.removed else null
        }
        return say(if (written != null) tr("برگشت", "Undone") else tr("متن عوض شده و برنمی‌گردد", "The text changed; nothing undone"))
    }

    /**
     * The one checked range edit (review 3, findings 1 and 2). Inside one batch: the input session is [session], the
     * selection is a plain cursor (at [cursor], when given), and [plan], given the text before the cursor, names the text
     * to take away right before the cursor and the text to write there. Returns the cursor after the edit, or null when
     * nothing was written. A selection is never replaced: with one, or with no answer about it, nothing is written.
     */
    private fun change(f: CommandField, session: Int, cursor: Int?, plan: (String) -> Pair<String, String>?): Int? = f.batch {
        if (f.session != session) return@batch null
        val sel = f.selection() ?: return@batch null
        if (sel.first != sel.second || (cursor != null && sel.first != cursor)) return@batch null
        val before = f.before(LOOKBACK) ?: return@batch null
        val (removed, inserted) = plan(before) ?: return@batch null
        if (removed.isEmpty() || !before.endsWith(removed)) return@batch null
        if (!f.replace(sel.first - removed.length, sel.first, inserted)) return@batch null
        sel.first - removed.length + inserted.length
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
        private const val NEW_LINE = "\n"
        /** Text checked on each side of a command's edit before it is taken back. */
        private const val CONTEXT = 32
    }
}
