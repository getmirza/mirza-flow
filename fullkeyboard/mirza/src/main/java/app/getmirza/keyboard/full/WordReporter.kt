package app.getmirza.keyboard.full

import java.util.concurrent.Executor

/**
 * Words for analysis and evaluation (spec ا۶; owner, 3 Azar; decision 14). The ONLY code in the keyboard that may send
 * words to a server (plan rule 12). It sends correction events only: the typed word, the keyboard's suggestion and
 * the person's choice. Never the field's text, never a sentence.
 *
 * Refused, before anything is kept: no server address (this build: [app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL] is empty), no
 * «موافقم» or the switch off ([consented]), private mode, every field that is not ordinary text (password,
 * one-time code, card and IBAN, phone, number, address, e-mail), and a word that did not come from the keys (a paste,
 * clipboard content, a word the cursor was put on: [notFromKeys]). A "word" with a digit, a space, a sign or more
 * than [MAX_WORD] letters is refused too, so a card number or an IBAN typed in a chat never goes.
 *
 * [report] runs on the typing thread: a few checks and one append to memory. Sending is on [io], in batches of
 * [batch]; offline, at most [cap] reports wait (the oldest go first). Contract with the server: keyboard/WORD_REPORTING.md.
 * Plain Kotlin, so JVM tests cover it (WordReporterTest); the app's wiring is [MirzaWordReports].
 */
class WordReporter(
    private val endpoint: String,
    private val io: Executor,
    /** Sends [body] (JSON) to [url]; true when the server took it. Runs on [io] only. */
    private val upload: (url: String, body: String) -> Boolean,
    private val batch: Int = BATCH,
    private val cap: Int = CAP,
    private val now: () -> Long = System::currentTimeMillis,
) {
    enum class Kind(val wire: String) {
        /** Space or a sign wrote the keyboard's correction: suggested = chosen = the correction. */
        AUTO_CORRECT("auto_correct"),
        /** The person tapped a word in the bar: suggested = chosen = that word. */
        PICK("pick"),
        /** The person took the typed word back (backspace, or the typed word in the bar): chosen = typed. */
        RESTORE("restore"),
    }

    private class Event(val kind: Kind, val typed: String, val suggested: String, val chosen: String, val at: Long)

    /** The person said «موافقم» and the switch is on. Off drops what waits. */
    @Volatile var consented = false
        set(value) {
            field = value
            if (!value) clear()
        }

    /** A random id of this installation for word reports only: not the account, not the usage events' id. */
    @Volatile var reportId = ""

    /** True after the server took a delete request ([requestDeletion]). */
    @Volatile var deletionSent = false
        private set

    private val lock = Any()
    private val queue = ArrayDeque<Event>()
    private var sending = false
    private var deletion: String? = null

    /** Touched on the typing thread only. */
    private var fromKeys = false

    private val active get() = endpoint.isNotBlank() && consented

    /** Reports waiting to be sent. */
    val pending: Int get() = synchronized(lock) { queue.size }

    /** A new word starts from a letter key. */
    fun wordFromKeys() { fromKeys = true }

    /** Text the keys did not type: a paste, clipboard content, a word the cursor was put on, a new field. */
    fun notFromKeys() { fromKeys = false }

    /** One correction event; true when it was kept for sending. Constant time: safe on the typing thread. */
    fun report(kind: Kind, typed: String, suggested: String, chosen: String, field: FieldKind, privateMode: Boolean): Boolean =
        fromKeys && keep(kind, typed, suggested, chosen, field, privateMode)

    /**
     * The person took back a correction the keyboard itself recorded (backspace, or the typed word in the bar): the
     * record proves the keys typed the word, wherever the cursor went since. Every other exclusion holds.
     */
    fun reportRestore(typed: String, corrected: String, field: FieldKind, privateMode: Boolean): Boolean =
        keep(Kind.RESTORE, typed, corrected, typed, field, privateMode)

    private fun keep(kind: Kind, typed: String, suggested: String, chosen: String, field: FieldKind, privateMode: Boolean): Boolean {
        if (!active || privateMode || field != FieldKind.TEXT) return false
        if (!isWord(typed) || !isWord(suggested) || !isWord(chosen)) return false
        val start: Boolean
        synchronized(lock) {
            if (queue.size >= cap) queue.removeFirst()
            queue.addLast(Event(kind, typed, suggested, chosen, now()))
            start = queue.size >= batch && !sending
            if (start) sending = true
        }
        if (start) io.execute(::send)
        return true
    }

    /** The field closed: send what waits, in the background. */
    fun flush() {
        if (endpoint.isBlank()) return
        val start = synchronized(lock) {
            val any = (queue.isNotEmpty() && consented) || deletion != null
            (any && !sending).also { if (it) sending = true }
        }
        if (start) io.execute(::send)
    }

    /** Drops every report not sent yet. */
    fun clear() = synchronized(lock) { queue.clear() }

    /**
     * «پاک کردن داده‌هایم»: drops what waits here and asks the server to delete what it has under [id]. With no
     * server address nothing was ever sent, so nothing is asked.
     */
    fun requestDeletion(id: String) {
        clear()
        if (endpoint.isBlank() || id.isBlank()) return
        synchronized(lock) { deletion = id }
        deletionSent = false
        flush()
    }

    /** On [io]: the delete request first, then batches until the queue is empty or a send fails (offline). */
    private fun send() {
        try {
            val delete = synchronized(lock) { deletion }
            if (delete != null) {
                if (!safeUpload("$endpoint/delete", "{\"report_id\":\"${json(delete)}\"}")) return
                synchronized(lock) { if (deletion == delete) deletion = null }
                deletionSent = true
            }
            while (true) {
                val events = synchronized(lock) {
                    if (!consented) queue.clear()
                    List(minOf(batch, queue.size)) { queue.removeFirst() }
                }
                if (events.isEmpty()) return
                if (!safeUpload("$endpoint/events", body(reportId, events))) {
                    // Offline or refused: put them back in front, keeping only the newest [cap].
                    synchronized(lock) {
                        if (consented) for (e in events.asReversed()) if (queue.size < cap) queue.addFirst(e)
                    }
                    return
                }
            }
        } finally {
            synchronized(lock) { sending = false }
        }
    }

    private fun safeUpload(url: String, body: String) = runCatching { upload(url, body) }.getOrDefault(false)

    companion object {
        const val BATCH = 20
        const val CAP = 200
        const val MAX_WORD = 32

        /** Letters, combining marks, the half-space, an apostrophe or a hyphen; nothing else. */
        fun isWord(s: String): Boolean {
            if (s.isEmpty() || s.length > MAX_WORD) return false
            for (c in s) {
                if (Character.isLetter(c) || c == '‌' || c == '\'' || c == '-') continue
                if (Character.getType(c) == Character.NON_SPACING_MARK.toInt()) continue
                return false
            }
            return true
        }

        private fun body(id: String, events: List<Event>) = buildString {
            append("{\"report_id\":\"").append(json(id)).append("\",\"events\":[")
            events.forEachIndexed { i, e ->
                if (i > 0) append(',')
                append("{\"kind\":\"").append(e.kind.wire)
                append("\",\"typed\":\"").append(json(e.typed))
                append("\",\"suggested\":\"").append(json(e.suggested))
                append("\",\"chosen\":\"").append(json(e.chosen))
                append("\",\"at\":").append(e.at).append('}')
            }
            append("]}")
        }

        /** A JSON string's inside: quotes, backslashes and control characters escaped. */
        fun json(s: String) = buildString {
            for (c in s) when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c < ' ' -> append("\\u").append(String.format("%04x", c.code))
                else -> append(c)
            }
        }
    }
}
