package app.getmirza.qalam

/**
 * The first dictation that reached text on this install — the moment the app proves itself. Counted once, with the
 * seconds since the app was first opened, so "time to first dictation" can be followed per version.
 */
object FirstDictation {
    fun count(prefs: Prefs, from: String) {
        if (prefs.firstDictationCounted) return
        prefs.firstDictationCounted = true
        val since = prefs.firstOpenAtMs.takeIf { it > 0 }?.let { (System.currentTimeMillis() - it) / 1000 }
        Monitoring.event("first_dictation", mapOf("from" to from, "seconds_since_first_open" to (since ?: -1)))
        FirstRun.of(prefs).step(FirstRun.Step.FIRST_DICTATION_TEXT, FirstRun.Result.DONE)
    }
}
