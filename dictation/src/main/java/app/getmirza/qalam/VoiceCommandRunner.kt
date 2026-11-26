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
    /** True when the field's own action is «send». */
    fun canSend(): Boolean
    /** Presses the field's «send»; false when the editor refused it. */
    fun send(): Boolean
}

/**
 * Runs a [VoiceCommand] on the field (spec ص۷). Every command can be taken back (plan V5): for [UNDO_MS] the panel's
 * button undoes it, and «برگردون» undoes the last command while the field, the cursor and the text around it are as
 * the command left them. «بفرست» only offers a «send» chip: a sent message cannot come back, so only the person's tap
 * sends, in the same field with the same draft (review 1, decision 1).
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

    /** The draft a «send» chip was offered for. */
    private data class SendOffer(val session: Int, val draft: String)

    private var last: Edit? = null
    private var offer: SendOffer? = null
    private var generation = 0

    /** The panel's status line, or null. */
    var note: String? = null
        private set

    /** True for [UNDO_MS] after a command: the panel's button takes it back. */
    var undoOpen = false
        private set

    /** True while the «send» chip is shown; only its tap ([confirmSend]) sends. */
    val sendOffered: Boolean get() = offer != null

    /** Ordinary dictated text was written: the last command can no longer be taken back, and the draft changed. */
    fun textWritten() {
        last = null
        offer = null
        close()
    }

    /** Another field, the keyboard hidden or the service gone: no undo and no send is left over (review 1). */
    fun fieldChanged() {
        val had = offer != null || last != null || note != null
        last = null
        offer = null
        close()
        if (had) changed()
    }

    /** Runs [command]; false when the field could not be reached. */
    fun run(command: VoiceCommand): Boolean {
        if (command == VoiceCommand.UNDO) return undo()
        val f = field() ?: return false
        offer = null
        if (command == VoiceCommand.SEND) {
            if (!f.canSend()) return say(tr("این کادر دکمهٔ فرستادن ندارد", "This field has no send button"))
            val draft = draft(f) ?: return say(tr("کادر جواب نداد", "The field did not answer"))
            last = null
            close()
            offer = SendOffer(f.session, draft)
            note = tr("برای فرستادن، «فرستادن» را بزنید", "Tap «Send» to send")
            changed()
            return true
        }
        val sel = f.selection() ?: return say(tr("کادر جواب نداد", "The field did not answer"))
        // A command never replaces selected text: the selection stays as it was (review 1, decision 5).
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
            VoiceCommand.DELETE_SENTENCE -> {
                val before = f.before(SENTENCE_LOOKBACK) ?: return false
                val start = lastSentenceStart(before)
                if (start == before.length) return say(tr("جمله‌ای برای پاک کردن نیست", "No sentence to delete"))
                return edit(f, sel.first, before.substring(start), "", tr("جملهٔ آخر پاک شد", "Last sentence deleted"))
            }
            VoiceCommand.SEND, VoiceCommand.UNDO -> return false
        }
    }

    /** The «send» chip was tapped: sends only in the same field with the same draft. */
    fun confirmSend(): Boolean {
        val o = offer ?: return false
        offer = null
        val f = field()
        if (f == null || f.session != o.session || draft(f) != o.draft) {
            return say(tr("متن عوض شده؛ فرستاده نشد", "The text changed; nothing was sent"))
        }
        if (!f.send()) return say(tr("پیام فرستاده نشد", "The message was not sent"))
        return say(tr("فرستاده شد", "Sent"))
    }

    /** The field reported a change: the «send» chip goes when the field or its draft is no longer the one offered. */
    fun checkSendOffer() {
        val o = offer ?: return
        val f = field()
        if (f != null && f.session == o.session && draft(f) == o.draft) return
        offer = null
        note = null
        changed()
    }

    /** Takes back the last command: a send not confirmed yet, or the text change if the field is as it left it. */
    fun undo(): Boolean {
        if (offer != null) {
            offer = null
            return say(tr("فرستادن لغو شد", "Send cancelled"))
        }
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

    private fun draft(f: CommandField): String? {
        val sel = f.selection() ?: return null
        val before = f.before(DRAFT_LOOKBACK) ?: return null
        val after = f.after(DRAFT_LOOKBACK) ?: return null
        return "${sel.first}:${sel.second}:$before\u0000$after"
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
        private const val SENTENCE_LOOKBACK = 2_000
        /** Text checked on each side of a command's edit before it is taken back. */
        private const val CONTEXT = 32
        /** Text compared on each side of the cursor before a confirmed «send». */
        private const val DRAFT_LOOKBACK = 1_000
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
