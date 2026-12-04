package app.getmirza.qalam

/**
 * The first-run funnel (owner, 2 Dec: "you must measure user behaviour"): how many reach the first dictation, how
 * long it takes, and where people stop. One event per step ([STEP_EVENT]: step, result) and one per dead end
 * ([DEAD_END_EVENT]: where; a screen that shows an error row or "go to settings"), each with the time since install;
 * the install's random id is every event's anonymous id. Never any text; each step result and each dead end once per install.
 */
class FirstRun(
    private val store: Store,
    private val now: () -> Long = System::currentTimeMillis,
    /** Sends one event; its last argument learns whether the server took it (alpha74). */
    private val send: (String, Map<String, Any?>, (Boolean) -> Unit) -> Unit = { name, props, done -> Monitoring.event(name, props, done) },
) {
    interface Store {
        val installId: String
        val installedAtMs: Long
        fun sent(key: String): Boolean
        fun markSent(key: String)
    }

    enum class Step(val wire: String) {
        ENABLE_KEYBOARD("enable_keyboard"), PICK_KEYBOARD("pick_keyboard"), SIGN_IN("sign_in"), TRY_IT("try_it"),
        /** The closing screen's «شروع کنید» (owner, 3 Dec): the first run is over. */
        CLOSING("closing"),
        FIRST_DICTATION_TEXT("first_dictation_text"), FIRST_TYPED_WORD("first_typed_word"),
    }

    enum class Result(val wire: String) { DONE("done"), SKIPPED("skipped"), FAILED("failed"), ABANDONED("abandoned") }

    fun step(step: Step, result: Result) = once("step:${step.wire}:${result.wire}", STEP_EVENT, mapOf("step" to step.wire, "result" to result.wire))

    /** A dead end shown to the person at [where]; sent once per place (key "dead_end_shown:"). */
    fun deadEnd(where: String) = once("dead_end_shown:$where", DEAD_END_EVENT, mapOf("where" to where))

    /**
     * Sent until the server took it (alpha74: it was marked sent first, so an event the usage gate or the network
     * dropped was lost for good), then never again.
     */
    private fun once(key: String, event: String, extra: Map<String, Any?>) {
        synchronized(inFlight) {
            if (store.sent(key) || key in inFlight) return
            inFlight += key
        }
        val since = store.installedAtMs.takeIf { it > 0 }?.let { (now() - it).coerceAtLeast(0) } ?: -1L
        // The install's id is already every event's anonymous id (AppStart): not sent again (review of alpha61).
        val done = { ok: Boolean ->
            synchronized(inFlight) {
                inFlight -= key
                if (ok && !store.sent(key)) store.markSent(key)
            }
        }
        // A send that throws before it answers frees the step for the next try (review of alpha74).
        try { send(event, mapOf("ms_since_install" to since) + extra, done) } catch (e: Exception) { done(false) }
    }

    companion object {
        /** Keys whose event is on its way, for every [FirstRun] of the process ([of] makes a new one each time). */
        private val inFlight = HashSet<String>()

        const val STEP_EVENT = "first_run_step"
        const val DEAD_END_EVENT = "first_run_dead_end"

        /** The app's own funnel, kept in [Prefs]. */
        fun of(prefs: Prefs) = FirstRun(object : Store {
            override val installId get() = prefs.installId
            override val installedAtMs get() = prefs.firstOpenAtMs
            override fun sent(key: String) = key in prefs.firstRunSent.split('\n')
            override fun markSent(key: String) { prefs.firstRunSent = (prefs.firstRunSent.split('\n').filter { it.isNotEmpty() } + key).joinToString("\n") }
        })
    }
}
