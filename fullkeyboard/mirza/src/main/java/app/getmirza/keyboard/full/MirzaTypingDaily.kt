package app.getmirza.keyboard.full

import android.content.Context
import androidx.core.os.UserManagerCompat
import app.getmirza.qalam.Monitoring

/**
 * One daily usage event, [EVENT] (owner, 2 Dec: "measure whether the next-word model raised suggestion quality"):
 * letters typed, keys saved by a pick or a swipe, picks by source (the next-word model or the word tables) and by
 * place in the strip, picks deleted or changed within the next 3 keys, and how often each source was shown. Counts
 * only, never any text. Card 31JOTgnz (10 Dec 2026): next-word picks also by pair source (the person's learned pairs
 * or the general table), and the share of swipe and completion questions the model answered past their deadline. The service counts nothing in private mode or a sensitive field. Kept on the phone between
 * keyboard sessions, sent at most once a day when the keyboard closes.
 */
object MirzaTypingDaily {
    const val EVENT = "full_typing_daily"
    private const val PREFS = "mirza_typing_daily"
    private const val KEY = "counts"
    /** Finished days not yet taken by the server (alpha74), as a JSON array of the events' properties. */
    private const val OUTBOX = "outbox"
    /** At most a week of finished days wait; older ones go. */
    private const val OUTBOX_MAX = 7
    private const val DAY_MS = 24 * 60 * 60 * 1000L

    /** Where a picked next word (after a finished word) came from, when not from the model. */
    enum class Pairs { LEARNED, TABLE }

    class Counter {
        private val n = LongArray(FIELDS.size)
        private var lm = false
        private var dayStart = -1L
        /** Keys still to watch after a pick (3 after it), and whether that pick was already counted as undone. */
        private var watch = 0

        private fun add(field: String, by: Long = 1) { n[FIELDS.indexOf(field)] += by }
        private fun get(field: String) = n[FIELDS.indexOf(field)]
        val empty: Boolean get() = n.all { it == 0L }

        fun typedLetter() = add("chars_typed")
        fun shown(model: Int, tables: Int) {
            add("shown_from_model", model.toLong())
            add("shown_from_tables", tables.toLong())
        }
        /**
         * [position] in the strip, from 0. [pairs]: a next word not from the model, by the pairs it came from.
         * [personal]: a model word that the personal layer brought onto the strip (card 133dcxZR).
         */
        fun picked(position: Int, fromModel: Boolean, savedKeys: Int, pairs: Pairs? = null, personal: Boolean = false) {
            add("picks_total")
            add(if (fromModel) "picks_from_model" else "picks_from_tables")
            if (fromModel && personal) add("picks_from_personal")
            if (!fromModel) when (pairs) { Pairs.LEARNED -> add("picks_from_learned_pairs"); Pairs.TABLE -> add("picks_from_pairs_table"); null -> {} }
            when (position) { 0 -> add("pick_position_1"); 1 -> add("pick_position_2"); 2 -> add("pick_position_3") }
            add("keys_saved_suggestion", savedKeys.coerceAtLeast(0).toLong())
            watch = 3
        }
        /** The model was asked to rank a swipe's words ([swipe]) or a typed word's completions; [late]: no answer by its deadline. */
        fun lmAsked(swipe: Boolean, late: Boolean) {
            val kind = if (swipe) "swipe" else "completion"
            add("${kind}_lm_asked")
            if (late) add("${kind}_lm_late")
        }
        /** Other words shown for the word the cursor moved onto, or one of them picked (counts only). */
        fun cursorWord(picked: Boolean) = add(if (picked) "cursor_word_picked" else "cursor_word_offered")
        fun swiped(savedKeys: Int) = add("keys_saved_swipe", savedKeys.coerceAtLeast(0).toLong())
        /** A key after a pick: a delete within 3 keys means the pick was wrong (counted once per pick). */
        fun keyAfterPick(delete: Boolean) {
            if (watch <= 0) return
            if (delete) {
                add("picks_then_deleted")
                watch = 0
            } else watch--
        }
        fun lmActive(on: Boolean) { if (on) lm = true }

        fun props(): Map<String, Any?> {
            val p = linkedMapOf<String, Any?>()
            FIELDS.forEach { p[it] = get(it) }
            val saved = get("keys_saved_suggestion") + get("keys_saved_swipe")
            val all = get("chars_typed") + saved
            p["keys_saved_ratio_x100"] = if (all > 0) 100 * saved / all else 0L
            for (kind in listOf("swipe", "completion")) {
                val asked = get("${kind}_lm_asked")
                p["${kind}_lm_late_x100"] = if (asked > 0) 100 * get("${kind}_lm_late") / asked else 0L
            }
            p["lm_active"] = lm
            return p
        }

        /** Finished days waiting to reach the server, oldest first (alpha74). */
        val outbox = ArrayList<Map<String, Any?>>()
        /** The day being sent now: not handed over a second time meanwhile. */
        private var sending: Map<String, Any?>? = null

        /** Once a day has passed since the first count, the day goes to the [outbox] and counting starts again. */
        fun closeDayIfDue(now: Long) {
            val today = now / DAY_MS
            if (empty) { dayStart = -1; return }
            if (dayStart < 0) dayStart = today
            if (today <= dayStart) return
            synchronized(this) {
                outbox += props()
                while (outbox.size > OUTBOX_MAX) outbox.removeAt(0)
            }
            n.fill(0)
            lm = false
            watch = 0
            dayStart = today
        }

        /**
         * Hands the oldest waiting day to [send]; it leaves the [outbox] only when [send]'s second argument says the server
         * took it (alpha74: a day handed over and dropped was lost for good). One at a time.
         */
        fun drain(send: (Map<String, Any?>, (Boolean) -> Unit) -> Unit) {
            val next = synchronized(this) {
                if (sending != null) return
                outbox.firstOrNull()?.also { sending = it } ?: return
            }
            val done = { ok: Boolean ->
                synchronized(this) {
                    sending = null
                    if (ok) outbox.remove(next)
                }
            }
            // A send that throws before it answers leaves the day waiting, not stuck (review of alpha74).
            try { send(next, done) } catch (e: Exception) { done(false) }
        }

        /** The old single step, for a sender that always succeeds (tests). */
        fun sendIfDue(now: Long, send: (Map<String, Any?>) -> Unit) {
            closeDayIfDue(now)
            while (outbox.isNotEmpty()) drain { props, done -> send(props); done(true) }
        }

        /** One day a line, «key=value» pairs joined by commas (counts and a flag only, never text). */
        fun encodeOutbox(): String = synchronized(this) { outbox.joinToString("\n") { day -> day.entries.joinToString(",") { "${it.key}=${it.value}" } } }

        fun encode(): String = (n.toList() + (if (lm) 1L else 0L) + dayStart).joinToString(",")

        companion object {
            val FIELDS = listOf(
                "chars_typed", "keys_saved_suggestion", "keys_saved_swipe", "picks_total", "picks_from_model",
                "picks_from_tables", "shown_from_model", "shown_from_tables", "picks_then_deleted",
                "pick_position_1", "pick_position_2", "pick_position_3",
                // Card 31JOTgnz: appended, so counts saved by an older version are read (missing ones are 0).
                "picks_from_learned_pairs", "picks_from_pairs_table",
                "swipe_lm_asked", "swipe_lm_late", "completion_lm_asked", "completion_lm_late",
                "picks_from_personal", // card 133dcxZR
                "cursor_word_offered", "cursor_word_picked",
            )
            /** The count of fields 1.0.41 saved; a saved line with fewer or more is not read. */
            private const val FIRST_FIELDS = 12
            /** The count of fields before picks_from_personal (card 133dcxZR). */
            private const val BEFORE_PERSONAL_FIELDS = 18

            fun decode(s: String, outbox: String? = null): Counter = decodeCounts(s).apply {
                outbox?.split('\n')?.filter { it.isNotBlank() }?.forEach { line ->
                    this.outbox += line.split(',').mapNotNull { pair ->
                        val k = pair.substringBefore('=', "").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                        val v = pair.substringAfter('=')
                        k to (when (v) { "true" -> true; "false" -> false; else -> v.toLongOrNull() ?: v } as Any?)
                    }.toMap()
                }
            }

            private fun decodeCounts(s: String): Counter = Counter().apply {
                val parts = s.split(',').mapNotNull { it.toLongOrNull() }
                val count = parts.size - 2
                if (count != FIELDS.size && count != FIRST_FIELDS && count != BEFORE_PERSONAL_FIELDS) return@apply
                for (i in 0 until count) n[i] = parts[i]
                lm = parts[count] == 1L
                dayStart = parts[count + 1]
            }
        }
    }

    private var counter: Counter? = null

    /** The counter for this process, read from the phone once. */
    @Synchronized fun get(context: Context): Counter = counter ?: run {
        val prefs = if (UserManagerCompat.isUserUnlocked(context)) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) else null
        val saved = prefs?.getString(KEY, null)
        (saved?.let { Counter.decode(it, prefs.getString(OUTBOX, null)) } ?: Counter()).also { counter = it }
    }

    /** When the keyboard closes: saved, and the day's event sent if a day has passed. */
    @Synchronized fun flush(context: Context, now: Long = System.currentTimeMillis()) {
        val c = counter ?: return
        if (!UserManagerCompat.isUserUnlocked(context)) return
        c.closeDayIfDue(now)
        // Written before sending, at once: the update may install as the keyboard closes (alpha74).
        save(context, c, sync = true)
        val app = context.applicationContext
        c.drain { props, done ->
            // With the serial and A/B group of the remote settings on this phone (keyboard/REMOTE_CONFIG.md).
            Monitoring.event(EVENT, props + MirzaPacks.remoteReport) { ok ->
                done(ok)
                if (ok) save(app, c, sync = false)
            }
        }
    }

    private fun save(context: Context, c: Counter, sync: Boolean) {
        val edit = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, c.encode()).putString(OUTBOX, c.encodeOutbox())
        if (sync) edit.commit() else edit.apply()
    }

    @Synchronized fun resetForTests() { counter = null }
}
