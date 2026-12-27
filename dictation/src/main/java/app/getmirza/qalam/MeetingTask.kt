package app.getmirza.qalam

import org.json.JSONObject

/**
 * Where a summary, minutes, booklet or translation stands on the server. [error] is the server's reason code when it
 * [State.FAILED]; [result] is the Markdown when it is [State.DONE].
 */
data class MeetingTask(val uid: String, val state: State, val result: String?, val error: String?) {
    enum class State { RUNNING, DONE, FAILED }

    /** It was cut off on the server (a restart), not refused: asking for it again is right. */
    val lost: Boolean get() = state == State.FAILED && (error == "interrupted_by_restart" || error == "lost")

    companion object {
        /** An answer without a status is an older server's: it holds the result itself. */
        fun parse(o: JSONObject): MeetingTask {
            val uid = o.getString("uid")
            return when (o.optString("task_status").ifEmpty { "completed" }) {
                "completed" -> MeetingTask(uid, State.DONE, o.getString("result"), null)
                "error" -> MeetingTask(uid, State.FAILED, null, if (o.isNull("error")) "processing_failed" else o.getString("error"))
                else -> MeetingTask(uid, State.RUNNING, null, null)
            }
        }
    }
}

/** Waits for a [MeetingTask] by asking where it stands. Plain, so the rule is tested without Android or a server. */
object MeetingWait {
    private const val EVERY_MS = 3_000L
    /** One turn of the job scheduler is ten minutes at most; a longer task is asked about in the next turn. */
    private const val MAX_MS = 8 * 60_000L

    /** Asks [ask] until the task ends. Returns it still running when [stopped] or after [MAX_MS]. */
    fun forEnd(
        first: MeetingTask,
        stopped: () -> Boolean = { false },
        sleep: (Long) -> Unit = Thread::sleep,
        ask: (String) -> MeetingTask,
    ): MeetingTask {
        var task = first
        var waited = 0L
        while (task.state == MeetingTask.State.RUNNING && waited < MAX_MS && !stopped()) {
            sleep(EVERY_MS)
            waited += EVERY_MS
            task = ask(task.uid)
        }
        return task
    }
}
