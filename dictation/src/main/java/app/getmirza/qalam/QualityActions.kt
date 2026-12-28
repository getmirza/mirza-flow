package app.getmirza.qalam

/** Only enumerated edit decisions and transitions. Never record ordinary key events. */
data class QualityAction(val kind: String, val source: String, val target: String, val atMs: Long)

class QualityActions(private val clock: QualityClock) {
    private var start = 0L
    private var previous = -1L
    private var mode: String? = null
    private var source = "other"
    private var sourceAt = -1L
    private var erased: String? = null
    private var erasedAt = -1L
    private val events = ArrayList<QualityAction>()
    var work = 0L
        private set

    fun startField() {
        start = clock.nowMs()
        previous = -1L
        mode = null
        erased = null
        source = "other"
        clearWindow()
    }

    fun clearWindow() {
        work = 0
        events.clear()
    }

    fun ready() = events.size >= 126
    fun snapshot() = events.toList()

    private fun event(kind: String, from: String, to: String) {
        val elapsed = (clock.nowMs() - start).coerceIn(0, 86_400_000)
        events += QualityAction(kind, from, to, (elapsed + 50) / 100 * 100)
    }

    private fun touch() {
        val now = clock.nowMs()
        if (previous >= 0 && now - previous in 0..QualityConfig.PAUSE_MS) work += now - previous
        previous = now
    }

    private fun recentSource() =
        if (clock.nowMs() - sourceAt in 0..QualityAccumulator.ORIGIN_MS) source else "other"

    fun committed(next: String) {
        source = next
        sourceAt = clock.nowMs()
        erased = null
    }

    fun use(next: String, inserted: Boolean = true) {
        touch()
        mode?.let { if (next != it) event("switch", it, next) }
        mode = next
        if (inserted) committed(next)
    }

    // A real screen change can occur before a microphone turn or a keystroke.
    fun returnToKeys() {
        touch()
        event("switch", "voice", "manual")
        mode = "manual"
    }

    fun edit(kind: String, target: String) {
        touch()
        val from = when {
            kind == "auto_undo" -> "auto"
            kind == "rewrite" && clock.nowMs() - erasedAt in 0..QualityConfig.REWRITE_MS -> erased ?: "other"
            else -> recentSource()
        }
        event(kind, from, target)
        committed(target)
    }

    fun delete(word: Boolean) {
        touch()
        val from = recentSource()
        event(if (word) "delete_word" else "delete", from, "manual")
        if (erased == null || previous - erasedAt > QualityConfig.REWRITE_MS) erased = from
        erasedAt = previous
        source = "other"
    }

    fun moved() { touch(); committed("other") }
    fun key() = touch()
}
