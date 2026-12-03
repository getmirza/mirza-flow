package app.getmirza.keyboard.full

import android.content.Context
import androidx.core.os.UserManagerCompat
import app.getmirza.qalam.Monitoring

/**
 * One daily usage event, [EVENT] (owner, 2 Dec: "measure whether the next-word model raised suggestion quality"):
 * letters typed, keys saved by a pick or a swipe, picks by source (the next-word model or the word tables) and by
 * place in the strip, picks deleted or changed within the next 3 keys, and how often each source was shown. Counts
 * only, never any text. The service counts nothing in private mode or a sensitive field. Kept on the phone between
 * keyboard sessions, sent at most once a day when the keyboard closes.
 */
object MirzaTypingDaily {
    const val EVENT = "full_typing_daily"
    private const val PREFS = "mirza_typing_daily"
    private const val KEY = "counts"
    private const val DAY_MS = 24 * 60 * 60 * 1000L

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
        /** [position] in the strip, from 0. */
        fun picked(position: Int, fromModel: Boolean, savedKeys: Int) {
            add("picks_total")
            add(if (fromModel) "picks_from_model" else "picks_from_tables")
            when (position) { 0 -> add("pick_position_1"); 1 -> add("pick_position_2"); 2 -> add("pick_position_3") }
            add("keys_saved_suggestion", savedKeys.coerceAtLeast(0).toLong())
            watch = 3
        }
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
            p["lm_active"] = lm
            return p
        }

        /** Sends the day's counts once a day has passed since the first one, then starts again. */
        fun sendIfDue(now: Long, send: (Map<String, Any?>) -> Unit) {
            val today = now / DAY_MS
            if (empty) { dayStart = -1; return }
            if (dayStart < 0) dayStart = today
            if (today <= dayStart) return
            send(props())
            n.fill(0)
            lm = false
            watch = 0
            dayStart = today
        }

        fun encode(): String = (n.toList() + (if (lm) 1L else 0L) + dayStart).joinToString(",")

        companion object {
            val FIELDS = listOf(
                "chars_typed", "keys_saved_suggestion", "keys_saved_swipe", "picks_total", "picks_from_model",
                "picks_from_tables", "shown_from_model", "shown_from_tables", "picks_then_deleted",
                "pick_position_1", "pick_position_2", "pick_position_3",
            )

            fun decode(s: String): Counter = Counter().apply {
                val parts = s.split(',').mapNotNull { it.toLongOrNull() }
                if (parts.size != FIELDS.size + 2) return@apply
                for (i in FIELDS.indices) n[i] = parts[i]
                lm = parts[FIELDS.size] == 1L
                dayStart = parts[FIELDS.size + 1]
            }
        }
    }

    private var counter: Counter? = null

    /** The counter for this process, read from the phone once. */
    @Synchronized fun get(context: Context): Counter = counter ?: run {
        val saved = if (UserManagerCompat.isUserUnlocked(context)) context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) else null
        (saved?.let(Counter::decode) ?: Counter()).also { counter = it }
    }

    /** When the keyboard closes: saved, and the day's event sent if a day has passed. */
    @Synchronized fun flush(context: Context, now: Long = System.currentTimeMillis()) {
        val c = counter ?: return
        if (!UserManagerCompat.isUserUnlocked(context)) return
        c.sendIfDue(now) { Monitoring.event(EVENT, it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, c.encode()).apply()
    }

    @Synchronized fun resetForTests() { counter = null }
}
