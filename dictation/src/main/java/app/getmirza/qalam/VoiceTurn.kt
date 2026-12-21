package app.getmirza.qalam

/**
 * One dictation turn: its stages in order, then one voice summary when the turn ends (insert, cancel or end_unknown).
 * A turn that ends with no insert and no explicit cancel is end_unknown, never cancel. Out-of-order calls are ignored.
 */
class VoiceTurn(
    private val clock: QualityClock,
    private val keyboard: String,
    private val appVersion: String,
    private val newId: () -> String,
    private val onStage: (String) -> Unit = {},
    private val emit: (QualitySummary) -> Unit,
) {
    private val turn = newId()
    private val stages = ArrayList<String>()
    private var startMs = 0L
    private var resultMs: Long? = null
    private var changeBucket: String? = null
    private var done = false

    fun start() {
        if (done || stages.isNotEmpty()) return
        startMs = clock.nowMs()
        stages += "start"
        onStage("voice_start")
    }

    fun result() {
        if (done || "start" !in stages || "result" in stages) return
        resultMs = (clock.nowMs() - startMs).coerceAtLeast(0)
        stages += "result"
        onStage("voice_result")
    }

    /** Mirza's own editing surface only (full keyboard). */
    fun editEnter() {
        if (!done && "edit_enter" !in stages && stages.lastOrNull() in setOf("result", "back_to_typing")) {
            stages += "edit_enter"
        }
    }

    /** Each stage at most once per turn (the backend rejects repeats): a second edit keeps the first occurrence. */
    fun backToTyping() {
        if (!done && "back_to_typing" !in stages && stages.lastOrNull() == "edit_enter") stages += "back_to_typing"
    }

    /** [changePctBucket] (see [changeBucket]) is kept only when the text was edited first. */
    fun inserted(edited: Boolean, changePctBucket: String? = null) {
        if (done || "result" !in stages) return
        if (edited) {
            stages += "insert_edited"
            changeBucket = changePctBucket?.takeIf { it in QualityJson.CHANGE_BUCKETS }
        } else {
            stages += "insert"
        }
        onStage("voice_insert")
        finish()
    }

    fun failed() = end("failed")

    fun cancel() = end("cancel")

    fun endUnknown() = end("end_unknown")

    private fun end(stage: String) {
        if (done || "start" !in stages) return
        stages += stage
        if (stage == "cancel") onStage("voice_cancel")
        finish()
    }

    private fun finish() {
        done = true
        val ms = resultMs
        emit(
            QualitySummary(
                kind = "voice",
                id = newId(),
                keyboard = keyboard,
                appVersion = appVersion,
                windowMs = (clock.nowMs() - startMs).coerceAtLeast(0),
                counts = if (ms != null) mapOf("result_ms" to ms) else emptyMap(),
                turn = turn,
                stages = stages.toList(),
                changePctBucket = changeBucket,
            ),
        )
    }

    companion object {
        /**
         * Share of [dictated] that the person changed before inserting, as a bucket. Computed here in device memory
         * (Levenshtein on the two strings); the strings are not kept.
         */
        /** Longer texts give no bucket: the distance is O(n*m) and runs on the keyboard's thread (a cap, not a guess). */
        const val MAX_CHANGE_CHARS = 2_000

        fun changeBucket(dictated: String, inserted: String): String? {
            if (dictated.length > MAX_CHANGE_CHARS || inserted.length > MAX_CHANGE_CHARS) return null
            val d = editDistance(dictated, inserted)
            if (d == 0) return "0"
            val len = dictated.length
            if (len == 0) return "61-100"
            val pct = (d.toLong() * 100 + len - 1) / len // rounded up, in whole percent
            return when {
                pct <= 10 -> "1-10"
                pct <= 30 -> "11-30"
                pct <= 60 -> "31-60"
                else -> "61-100"
            }
        }

        private fun editDistance(a: String, b: String): Int {
            var prev = IntArray(b.length + 1) { it }
            var cur = IntArray(b.length + 1)
            for (i in 1..a.length) {
                cur[0] = i
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + cost)
                }
                val t = prev
                prev = cur
                cur = t
            }
            return prev[b.length]
        }
    }
}
