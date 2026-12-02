package app.getmirza.qalam

/**
 * The first-run funnel (owner, 2 Dec: "you must measure user behaviour"): how many reach the first dictation, how
 * long it takes, and where people stop. One event per step ([STEP_EVENT]: step, result) and one per dead end
 * ([DEAD_END_EVENT]: where; a screen that shows an error row or "go to settings"), each with the install's random id
 * and the time since install. Never any text; each step result and each dead end once per install.
 */
class FirstRun(
    private val store: Store,
    private val now: () -> Long = System::currentTimeMillis,
    private val send: (String, Map<String, Any?>) -> Unit = { name, props -> Monitoring.event(name, props) },
) {
    interface Store {
        val installId: String
        val installedAtMs: Long
        fun sent(key: String): Boolean
        fun markSent(key: String)
    }

    enum class Step(val wire: String) {
        ENABLE_KEYBOARD("enable_keyboard"), PICK_KEYBOARD("pick_keyboard"), SIGN_IN("sign_in"), TRY_IT("try_it"),
        FIRST_DICTATION_TEXT("first_dictation_text"), FIRST_TYPED_WORD("first_typed_word"),
    }

    enum class Result(val wire: String) { DONE("done"), SKIPPED("skipped"), FAILED("failed"), ABANDONED("abandoned") }

    fun step(step: Step, result: Result) = once("step:${step.wire}:${result.wire}", STEP_EVENT, mapOf("step" to step.wire, "result" to result.wire))

    fun deadEnd(where: String) = once("dead:$where", DEAD_END_EVENT, mapOf("where" to where))

    private fun once(key: String, event: String, extra: Map<String, Any?>) {
        if (store.sent(key)) return
        store.markSent(key)
        val since = store.installedAtMs.takeIf { it > 0 }?.let { (now() - it).coerceAtLeast(0) } ?: -1L
        send(event, mapOf("install_id" to store.installId, "ms_since_install" to since) + extra)
    }

    companion object {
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
