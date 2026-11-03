package app.getmirza.qalam

/**
 * Problems the app handled itself (a failed dictation, a lost connection, a dead microphone).
 * Crashes and ANRs already reach GlitchTip on their own; these do not, so without this the team
 * learns about them only when a user complains.
 *
 * The sink is plain Kotlin so the state machines stay testable on the JVM; [MirzaApp] installs
 * the Sentry-backed sink. Never pass dictated text or file contents in [detail].
 */
object Report {
    fun interface Sink {
        fun send(kind: String, detail: String, error: Throwable?, tags: Map<String, String>)
    }

    @Volatile var sink: Sink? = null

    /** Identifies one dictation or recording across retries and the fallback path. */
    fun newOperationId(): String = Tracing.newTraceId()

    fun problem(kind: String, detail: String, error: Throwable? = null, tags: Map<String, String> = emptyMap()) {
        AppLog.e("problem", "$kind: $detail ${tags.entries.joinToString(" ") { "${it.key}=${it.value}" }}".trim(), error)
        runCatching { sink?.send(kind, CrashScrub.scrub(detail).orEmpty(), error, tags) }
    }
}
