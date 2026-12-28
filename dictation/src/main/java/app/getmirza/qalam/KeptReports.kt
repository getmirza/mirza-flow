package app.getmirza.qalam

/**
 * Reports of how a dictation travelled that the server has not taken yet (owner, 28 Dec 2026): the dictation that
 * failed because the line was down is the one whose report did not arrive. Each is written down before it is sent and
 * goes again with the next report and when the keyboard opens. One JSON line each, the last [KEEP]; numbers and the
 * app's own words, never text.
 */
class KeptReports(private val read: () -> String, private val write: (String) -> Unit) {
    fun add(line: String) = synchronized(STORE) { save(lines() + line) }

    fun clear() = synchronized(STORE) { write("") }

    /**
     * Blocking. Sends what waits, oldest first, until one does not arrive. [send] gives the server's answer code and
     * throws when there was none. With the usage switch off ([allowed]) they are dropped, not sent.
     */
    fun drain(allowed: () -> Boolean, send: (String) -> Int) = synchronized(DRAIN) {
        while (true) {
            val line = synchronized(STORE) { lines().firstOrNull() } ?: return
            if (!allowed()) return clear()
            val code = try { send(line) } catch (_: Exception) { return }
            // Refused for good is done too; a busy or failing server gets it later.
            if (code >= 500 || code in listOf(401, 408, 429)) return
            synchronized(STORE) { save(lines() - line) }
        }
    }

    private fun lines() = read().lines().filter { it.isNotBlank() }
    private fun save(lines: List<String>) = write(lines.takeLast(KEEP).joinToString("\n"))

    companion object {
        const val KEEP = 50
        // The keyboard and the app's pages each have a MirzaApi; what is kept is one list.
        private val STORE = Any()
        private val DRAIN = Any()

        /** The reports worth keeping: one dictation's link record, and a way that did badly. */
        fun keeps(event: String, data: Map<String, Any?>) = event == "dictation_route_poor" || (event == "dictation_timing" && "path" in data)

        fun of(prefs: Prefs) = KeptReports({ prefs.keptReports }, { prefs.keptReports = it })
    }
}
