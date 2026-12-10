package app.getmirza.keyboard.full

/**
 * How the keyboard wrote the last word, for the first backspace after it (spec پ۴, پ۴ب; owner, 25 Nov 2026).
 * Pure logic: the service reports what happened and asks what a backspace should do.
 *
 * - Swipe word or expanded saved-text shortcut ([Origin.SWIPE] / [Origin.PICKED] via `writeSavedText`): the first
 *   backspace deletes the whole text together with the space the keyboard added for it. Later backspaces delete letters.
 * - Picked word or next-word suggestion from the bar (owner, 7 Dec 2026): cleared so backspace deletes one character
 *   at a time («انضباطی» → «انضباط»); the person taps a suffix-carrying suggestion and trims the ending.
 * - Auto-corrected word: the first backspace brings back the user's own word (the engine's revert does the edit;
 *   [typed] tells which word was restored).
 * - A word typed letter by letter: nothing is tracked, so backspace deletes letters (owner's decision, 3 Azar).
 * - Any other key, a cursor move, any text the keyboard did not type as this word, or another field ends it.
 *
 * Safety (wave 2a review, B1/B2): a record is bound to the editor session, the exact range the keyboard wrote
 * ([end], the cursor right after it) and the exact text there ([text], with its space or separator). Before acting,
 * the service reads the field once ([Snapshot]); the record acts only when the cursor is unselected exactly at [end]
 * and the text before it is [text]. Anything else (no reply from the app, a selection, another cursor, other text)
 * means an ordinary one-character backspace and the record is dropped.
 */
class MirzaLastWord {
    enum class Origin { NONE, SWIPE, PICKED, CORRECTED }

    /** One coherent read of the field: up to n characters before the cursor, and the selection in field offsets. */
    data class Snapshot(val before: CharSequence, val selStart: Int, val selEnd: Int)

    var origin = Origin.NONE
        private set

    /** What the keyboard wrote, with its automatic space (SWIPE, PICKED) or separator (CORRECTED), ending at [end]. */
    var text = ""
        private set

    /** CORRECTED: the word the user typed, which the keyboard replaced. */
    var typed = ""
        private set

    /**
     * CORRECTED: the keys typed [typed] (no paste, no word the cursor was put on), as the word reporter knew when the
     * correction was made. A restore may be reported only with it (C2 review 1, finding 4).
     */
    var typedFromKeys = false
        private set

    /** CORRECTED: the word space wrote, before it is bound to the field ([bindCorrection]). */
    private var correction = ""

    /** The cursor offset right after [text]; -1 while not bound. */
    var end = -1
        private set

    private var session = -1

    /**
     * A swipe wrote [word] at the cursor. [charBefore]: the character before the cursor just before the swipe (null at
     * the field's start); [snap]: the field right after it. The swipe adds a space before the word when the character
     * before it is not a space.
     */
    fun swiped(word: String, charBefore: Char?, session: Int, snap: Snapshot?) {
        val spaced = " $word"
        val spaceAdded = charBefore != null && !charBefore.isWhitespace() && snap?.before?.endsWith(spaced) == true
        set(Origin.SWIPE, if (spaceAdded) spaced else word, session, snap)
    }

    /**
     * The person picked [word] from the bar (a suggestion, a next word, or another swipe candidate) and the keyboard
     * wrote it, maybe followed by a space; [snap]: the field right after it. A pick that replaces a swiped word keeps
     * the swipe's leading space with the word.
     */
    fun picked(word: String, session: Int, snap: Snapshot?) {
        val lead = if (origin == Origin.SWIPE && this.session == session && text.startsWith(" ")) " " else ""
        val before = snap?.before ?: ""
        val choice = listOf("$lead$word ", "$lead$word", "$word ", word).firstOrNull { before.endsWith(it) }
        set(Origin.PICKED, choice ?: "", session, snap)
    }

    /** Space or punctuation is writing [written] in place of the [typed] word; [bindCorrection] follows. */
    fun corrected(typed: String, written: String, fromKeys: Boolean = false) {
        clear()
        if (typed.isEmpty() || typed == written) return
        origin = Origin.CORRECTED
        this.typed = typed
        typedFromKeys = fromKeys
        correction = written
    }

    /**
     * The key that corrected finished: the engine can undo [length] characters before the cursor (the word and its
     * separator). Binds the correction to what is really in the field now, or drops it.
     */
    fun bindCorrection(length: Int, session: Int, snap: Snapshot?, marked: Boolean = false) {
        if (origin != Origin.CORRECTED || end >= 0) return
        val before = snap?.before
        // [marked]: a closing bracket with the keyboard's direction mark after it ends the word (two characters).
        if (before == null || length != correction.length + (if (marked) 2 else 1) || before.length < length) return clear()
        val written = before.subSequence(before.length - length, before.length).toString()
        if (!written.startsWith(correction)) return clear()
        val t = typed
        val keys = typedFromKeys
        set(Origin.CORRECTED, written, session, snap)
        if (origin != Origin.CORRECTED) return
        typed = t
        typedFromKeys = keys
    }

    /** True when [snap] shows the field exactly as the keyboard left it: no selection, cursor at [end], [text] before it. */
    fun matches(snap: Snapshot?, session: Int): Boolean =
        origin != Origin.NONE && end >= 0 && snap != null && session == this.session &&
            snap.selStart == snap.selEnd && snap.selEnd == end && snap.before.endsWith(text)

    /**
     * Backspace pressed; [snap] is the field now. Returns how many characters to delete at once (the whole word with
     * its space), or 0 for the normal backspace. A whole-word delete happens once; a CORRECTED word is left to the
     * engine's revert ([matches]).
     */
    fun backspace(snap: Snapshot?, session: Int): Int {
        if (origin != Origin.SWIPE && origin != Origin.PICKED) return 0
        val length = if (matches(snap, session)) text.length else 0
        clear()
        return length
    }

    /**
     * The app reported a cursor or selection. A report of the cursor at [end] is the keyboard's own edit. Any other
     * report may be late (from an earlier edit), so the field is read again ([now]): the record stays only when the
     * field is still exactly as the keyboard left it.
     */
    fun onSelection(selStart: Int, selEnd: Int, session: Int, now: () -> Snapshot?) {
        if (origin == Origin.NONE || end < 0) return
        if (selStart == selEnd && selEnd == end) return
        if (!matches(now(), session)) clear()
    }

    /** Characters of text before the cursor that [matches] needs to see. */
    val lookBehind: Int get() = text.length

    fun clear() {
        origin = Origin.NONE
        text = ""
        typed = ""
        typedFromKeys = false
        correction = ""
        end = -1
        session = -1
    }

    private fun set(origin: Origin, written: String, session: Int, snap: Snapshot?) {
        clear()
        if (snap == null || written.isEmpty() || snap.selStart != snap.selEnd || !snap.before.endsWith(written)) return
        this.origin = origin
        this.text = written
        this.end = snap.selEnd
        this.session = session
    }
}

/**
 * Words the person brought back after an auto-correction (spec پ۴): a word restored twice is never auto-corrected
 * again. A small list on the phone only; it is never sent anywhere. The service does not record in password fields or
 * private mode. Holds at most [MAX] words: when full, a word not yet blocked goes first (oldest first), and a blocked
 * word goes only when every word is blocked (wave 2a review, B4).
 */
class MirzaRestoredWords {
    private val counts = LinkedHashMap<String, Int>()
    /** Words forgotten in Settings: never read back from the saved list (review item 3). */
    private val forgotten = HashSet<String>()

    /** Forgets [word] (its count goes, and the saved list will not bring it back); true when it was in the list. */
    @Synchronized
    fun forget(word: String): Boolean {
        forgotten += word
        return counts.remove(word) != null
    }

    /** Adds the saved list ([serialize]); a count only goes up (the higher of saved and this run's count wins). */
    @Synchronized
    fun load(text: String) {
        val saved = LinkedHashMap<String, Int>()
        for (line in text.lineSequence()) {
            val parts = line.split('\t')
            val count = parts.getOrNull(1)?.toIntOrNull() ?: continue
            if (parts[0].isNotEmpty() && count > 0 && parts[0] !in forgotten) saved[parts[0]] = minOf(count, BLOCK_AT)
        }
        for ((word, count) in counts) saved[word] = maxOf(count, saved.remove(word) ?: 0)
        counts.clear()
        counts.putAll(saved)
        trim()
    }

    /** The person restored [word]; true when this changed the list (so it should be saved). */
    @Synchronized
    fun restored(word: String): Boolean {
        if (word.isEmpty() || word.contains('\t') || word.contains('\n')) return false
        val count = (counts.remove(word) ?: 0) + 1
        counts[word] = minOf(count, BLOCK_AT)
        trim()
        return true
    }

    /** False for a word restored [BLOCK_AT] times: space must write it as typed. */
    @Synchronized
    fun mayCorrect(word: CharSequence): Boolean = (counts[word.toString()] ?: 0) < BLOCK_AT

    @Synchronized
    fun serialize(): String = counts.entries.joinToString("\n") { "${it.key}\t${it.value}" }

    private fun trim() {
        // The newest entry (the one just restored) never makes room for itself.
        while (counts.size > MAX) {
            val newest = counts.keys.last()
            val victim = counts.entries.firstOrNull { it.value < BLOCK_AT && it.key != newest }?.key ?: counts.keys.first()
            counts.remove(victim)
        }
    }

    companion object {
        const val BLOCK_AT = 2
        const val MAX = 300
    }
}

/**
 * The restored-words list with its storage (B4): reading the saved list and every save run in order on one worker
 * ([io]), so a later count is never overwritten by an earlier one and a restore made before the list was read is kept.
 * [read] and [write] touch the phone's storage; the service gives them only after the first unlock (B3).
 */
class MirzaRestoredWordsStore(
    private val io: java.util.concurrent.Executor,
    private val read: () -> String,
    private val write: (String) -> Unit,
) {
    val words = MirzaRestoredWords()
    // Worker thread only: a save asked for before the saved list was read waits for it, so it cannot replace it.
    private var loaded = false
    private var dirty = false

    /** Reads the saved list (once the storage may be opened), then saves what this run added before. */
    fun load() = io.execute {
        if (loaded) return@execute
        runCatching { words.load(read()) }
        loaded = true
        if (dirty) save()
    }

    /** Counts a restore of [word] and saves the whole list after it. */
    fun restored(word: String) {
        if (!words.restored(word)) return
        io.execute { if (loaded) save() else dirty = true }
    }

    private fun save() {
        dirty = false
        runCatching { write(words.serialize()) }
    }

    /** Forgets [word] in the list and in the saved list (through the worker, like every save). */
    fun forget(word: String) {
        words.forget(word)
        io.execute { if (loaded) save() else dirty = true }
    }

    /** Waits until the worker has done every read and save asked for so far (tests). */
    fun flush() {
        (io as? java.util.concurrent.ExecutorService)?.submit {}?.get()
    }

    companion object {
        private const val FILE = "mirza_restored_words.txt"
        private var shared: MirzaRestoredWordsStore? = null

        /** The one store of the process: the keyboard service and the settings screen forget and restore in the same list. */
        @Synchronized
        fun shared(context: android.content.Context): MirzaRestoredWordsStore =
            shared ?: create(context).also { shared = it }

        /** A store on the phone's no-backup folder (the keyboard reads it once the phone is unlocked). */
        fun create(context: android.content.Context): MirzaRestoredWordsStore {
            val file = android.util.AtomicFile(java.io.File(context.noBackupFilesDir, FILE))
            return MirzaRestoredWordsStore(
                io = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "mirza-restored-words").apply { priority = Thread.MIN_PRIORITY } },
                read = { if (file.baseFile.exists()) String(file.readFully()) else "" },
                write = { text ->
                    val out = file.startWrite()
                    try { out.write(text.toByteArray()); file.finishWrite(out) } catch (e: java.io.IOException) { file.failWrite(out); throw e }
                },
            )
        }

        @Synchronized
        fun resetForTests() {
            shared = null
        }
    }
}
