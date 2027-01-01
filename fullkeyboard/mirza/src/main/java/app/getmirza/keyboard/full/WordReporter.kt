package app.getmirza.keyboard.full

import java.util.concurrent.Executor

/**
 * Words for analysis and evaluation (spec ا۶; owner, 3 Azar; decision 14). The ONLY code in the keyboard that may send
 * words to a server (plan rule 12). It sends correction events only: the typed word, the keyboard's suggestion and
 * the person's choice. Never the field's text, never a sentence.
 *
 * Refused, before anything is kept: no server address (this build: [app.getmirza.keyboard.BuildConfig.WORD_REPORT_URL] is empty), no
 * «مخالفم» or the switch off ([consented]), private mode, every field that is not ordinary text (password,
 * one-time code, card and IBAN, phone, number, address, e-mail), and a word that did not come from the keys (a paste,
 * clipboard content, a word the cursor was put on: [notFromKeys]). A "word" with a digit, a space, a sign or more
 * than [MAX_WORD] letters is refused too, so a card number or an IBAN typed in a chat never goes.
 *
 * [report] runs on the typing thread: a few checks and one append to memory. Sending is on [io], in batches of
 * [batch]; offline, at most [cap] reports wait (the oldest go first). Contract with the server: keyboard/WORD_REPORTING.md.
 *
 * Consent (C2 review 1, finding 5): every change of [consented] starts a new generation. A report belongs to the
 * generation it was kept in; a batch is sent only while that generation is still the current one and on, it is
 * checked again just before the call, a call in flight is cancelled ([cancel]) when the person says no, and a failed
 * batch goes back only into its own generation. So nothing kept before «نه» is ever sent, even after a quick off/on.
 *
 * Deletion (finding 6): every requested report id waits in [deletions] and is saved ([saveDeletions]) until the server
 * took it; a failed request is tried again by itself ([retryLater]), not only when the person types. A delete request
 * goes with the word switch off too.
 *
 * Under concurrency (C2 review 2, findings 4 and 6): a batch is taken together with the report id of that moment, and
 * a delete request changes the id, drops what waits and starts a new generation in one step, so no batch goes under
 * an id it was not kept for. The uploader asks [eventsWanted] once its call can be cancelled, which closes the gap
 * between the last check here and the call. The waiting delete requests are saved in the order they change.
 * Plain Kotlin, so JVM tests cover it (WordReporterTest); the app's wiring is [MirzaWordReports].
 *
 * Misses (owner, 1 Jan 2027): a second reporter of this class, with [path] "misses", sends the places the keyboard did
 * not serve the person ([reportMiss], built by [MirzaMisses]) to its own address. Consent, generations, the cap and the
 * delete requests are the same code; it has its own notice and is on only in a test build ([MirzaWordReports.misses]).
 */
class WordReporter(
    private val endpoint: String,
    private val io: Executor,
    /** Sends [body] (JSON) to [url]; true when the server took it. Runs on [io] only. */
    private val upload: (url: String, body: String) -> Boolean,
    private val batch: Int = BATCH,
    private val cap: Int = CAP,
    private val now: () -> Long = System::currentTimeMillis,
    /** Cancels the events call in flight (never a delete request); runs when the person turns reports off. */
    private val cancel: () -> Unit = {},
    /** Delete requests not yet taken by the server, from the last run (saved by [saveDeletions]). */
    deletions: Collection<String> = emptyList(),
    /** Saves the delete requests that still wait; called on every change, in the order of the changes, from any thread. */
    private val saveDeletions: (Set<String>) -> Unit = {},
    /** Runs [send] again later after a failed delete request (the app waits some minutes); no-op in tests. */
    private val retryLater: (Runnable) -> Unit = {},
    /** The events go to [endpoint]/[path]: "events" (corrections) or "misses". */
    private val path: String = "events",
    /** Sent with every batch when not empty: the build that saw the misses. */
    private val appVersion: String = "",
) {
    private val lock = Any()

    enum class Kind(val wire: String) {
        /** Space or a sign wrote the keyboard's correction: suggested = chosen = the correction. */
        AUTO_CORRECT("auto_correct"),
        /** The person tapped a word in the bar: suggested = chosen = that word. */
        PICK("pick"),
        /** The person took the typed word back (backspace, or the typed word in the bar): chosen = typed. */
        RESTORE("restore"),
    }

    /** [raw]: a miss, its JSON object already built; the three words are empty then. */
    private class Event(val kind: Kind, val typed: String, val suggested: String, val chosen: String, val at: Long, val generation: Int, val raw: String? = null)

    /** The person said «موافقم» and the switch is on. Every change starts a new generation; off drops what waits. */
    @Volatile var consented = false
        set(value) {
            synchronized(lock) {
                if (field == value) return
                field = value
                generation++
                if (!value) queue.clear()
            }
            if (!value) runCatching { cancel() }
        }

    /** The consent generation (guarded by [lock]). */
    private var generation = 0

    /** The generation of the events call in flight, or -1 (guarded by [lock]). */
    private var flightGeneration = -1

    /**
     * The events call in flight is still wanted. The uploader asks this after its call is registered for [cancel]:
     * a «نه» that came before that found no call to cancel (C2 review 2, finding 4).
     */
    fun eventsWanted(): Boolean = synchronized(lock) { consented && flightGeneration == generation }

    /** A random id of this installation for word reports only: not the account, not the usage events' id. */
    @Volatile var reportId = ""

    /** True after the server took a delete request ([requestDeletion]). */
    @Volatile var deletionSent = false
        private set

    private val queue = ArrayDeque<Event>()
    private var sending = false
    private val deletes = LinkedHashSet<String>(deletions.filter { it.isNotBlank() })

    /** Delete requests waiting for the server. */
    val pendingDeletions: Set<String> get() = synchronized(lock) { deletes.toSet() }

    /** Touched on the typing thread only. */
    private var fromKeys = false

    private val active get() = endpoint.isNotBlank() && consented

    /** Reports waiting to be sent. */
    val pending: Int get() = synchronized(lock) { queue.size }

    /** A new word starts from a letter key. */
    fun wordFromKeys() { fromKeys = true }

    /** The word being typed came from the keys; a correction made now records it ([reportRestore]). Typing thread. */
    val typingFromKeys: Boolean get() = fromKeys

    /** Text the keys did not type: a paste, clipboard content, a word the cursor was put on, a new field. */
    fun notFromKeys() { fromKeys = false }

    /** One correction event; true when it was kept for sending. Constant time: safe on the typing thread. */
    fun report(kind: Kind, typed: String, suggested: String, chosen: String, field: FieldKind, privateMode: Boolean): Boolean =
        fromKeys && keep(kind, typed, suggested, chosen, field, privateMode)

    /**
     * The person took back a correction the keyboard itself recorded (backspace, or the typed word in the bar).
     * [typedFromKeys] is the record's own provenance, taken when the correction was made ([typingFromKeys]): the
     * cursor may have moved since, so only the record can say the keys typed the word. Every other exclusion holds.
     */
    fun reportRestore(typed: String, corrected: String, typedFromKeys: Boolean, field: FieldKind, privateMode: Boolean): Boolean =
        typedFromKeys && keep(Kind.RESTORE, typed, corrected, typed, field, privateMode)

    /**
     * The keyboard itself took its correction back (a letter right after the dot that made it): the correction's report,
     * if it still waits here, is dropped. Nothing is recorded in its place; a report already sent stays.
     */
    fun takeBack(typed: String, suggested: String) {
        synchronized(lock) {
            val at = queue.indexOfLast { it.kind == Kind.AUTO_CORRECT && it.typed == typed && it.suggested == suggested }
            if (at >= 0) queue.removeAt(at)
        }
    }

    /**
     * One miss ([MirzaMisses] built [json] and checked its words); true when it was kept for sending. The same
     * refusals as a correction; the caller answers for where the words came from. Constant time: the typing thread.
     */
    fun reportMiss(json: String, field: FieldKind, privateMode: Boolean): Boolean =
        keep(Kind.PICK, "", "", "", field, privateMode, json)

    private fun keep(kind: Kind, typed: String, suggested: String, chosen: String, field: FieldKind, privateMode: Boolean, raw: String? = null): Boolean {
        if (!active || privateMode || field != FieldKind.TEXT) return false
        if (raw == null && (!isWord(typed) || !isWord(suggested) || !isWord(chosen))) return false
        val start: Boolean
        synchronized(lock) {
            if (!consented) return false
            if (queue.size >= cap) queue.removeFirst()
            queue.addLast(Event(kind, typed, suggested, chosen, now(), generation, raw))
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
            val any = (queue.isNotEmpty() && consented) || deletes.isNotEmpty()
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
    fun requestDeletion(id: String, next: String = reportId) {
        // One step (C2 review 2, finding 4): what waits goes, [next] is the id from now on, and a batch already taken
        // belongs to a generation that is over, so it is neither sent nor put back.
        synchronized(lock) {
            queue.clear()
            generation++
            reportId = next
            if (endpoint.isNotBlank() && id.isNotBlank()) {
                deletes.add(id)
                saveDeletions(deletes.toSet())
                deletionSent = false
            }
        }
        runCatching { cancel() }
        flush()
    }

    /** Delete requests found on disk later than the start (the phone was locked then): they join the ones that wait. */
    fun addDeletions(ids: Collection<String>) {
        if (endpoint.isBlank()) return
        synchronized(lock) {
            if (!deletes.addAll(ids.filter { it.isNotBlank() })) return
            saveDeletions(deletes.toSet())
        }
        flush()
    }

    /**
     * On [io]: the delete requests first, then batches until the queue is empty or a send fails (offline). A delete
     * request that came while the batches went is sent before this ends.
     */
    private fun send() {
        var released = false
        try {
            while (true) {
                if (!sendDeletions()) return
                sendEvents()
                // A delete request that came during the events call (also one that stopped it) goes now.
                released = synchronized(lock) { deletes.isEmpty().also { if (it) sending = false } }
                if (released) return
            }
        } finally {
            if (!released) synchronized(lock) { sending = false }
        }
    }

    /** False when the server did not take one (offline): it is tried again later. */
    private fun sendDeletions(): Boolean {
        for (delete in synchronized(lock) { deletes.toList() }) {
            if (!safeUpload("$endpoint/delete", "{\"report_id\":\"${json(delete)}\"}")) {
                retryLater(Runnable { flush() })
                return false
            }
            // Saved under the lock: a newer request can never be overwritten by this older state (finding 6).
            synchronized(lock) {
                deletes.remove(delete)
                saveDeletions(deletes.toSet())
                if (deletes.isEmpty()) deletionSent = true
            }
        }
        return true
    }

    /** False when a batch did not go (offline or refused). */
    private fun sendEvents(): Boolean {
        while (true) {
            // The batch and the id it goes under are taken together.
            val (gen, id, events) = synchronized(lock) {
                if (!consented) queue.clear()
                // Only the current generation's reports: older ones were kept under a consent since taken back.
                while (queue.isNotEmpty() && queue.first().generation != generation) queue.removeFirst()
                Triple(generation, reportId, List(minOf(batch, queue.size)) { queue.removeFirst() }.filter { it.generation == generation })
            }
            if (events.isEmpty()) return true
            // Checked again just before the call: «نه» may have come after the batch was taken.
            val go = synchronized(lock) { (consented && generation == gen).also { if (it) flightGeneration = gen } }
            if (!go) return true
            val taken = safeUpload("$endpoint/$path", body(id, events))
            synchronized(lock) {
                flightGeneration = -1
                // Offline or refused: back in front, keeping only the newest [cap], and only into its own generation.
                if (!taken && consented && generation == gen) for (e in events.asReversed()) if (queue.size < cap) queue.addFirst(e)
            }
            if (!taken) return false
        }
    }

    private fun safeUpload(url: String, body: String) = runCatching { upload(url, body) }.getOrDefault(false)

    private fun body(id: String, events: List<Event>) = buildString {
        append("{\"report_id\":\"").append(json(id))
        if (appVersion.isNotEmpty()) append("\",\"app_version\":\"").append(json(appVersion))
        append("\",\"events\":[")
        events.forEachIndexed { i, e ->
            if (i > 0) append(',')
            if (e.raw != null) append(e.raw) else {
                append("{\"kind\":\"").append(e.kind.wire)
                append("\",\"typed\":\"").append(json(e.typed))
                append("\",\"suggested\":\"").append(json(e.suggested))
                append("\",\"chosen\":\"").append(json(e.chosen))
                append("\",\"at\":").append(e.at).append('}')
            }
        }
        append("]}")
    }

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
