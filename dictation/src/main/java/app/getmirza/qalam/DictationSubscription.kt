package app.getmirza.qalam

import org.json.JSONObject

/**
 * The keyboard subscription of the signed-in user (`GET /dictation/subscription`): the online dictation seconds
 * left, when they end (ISO time, or null), and how many subscription dictations run now of the most allowed.
 */
data class DictationSubscription(
    val active: Boolean,
    val secondsLeft: Long,
    val expiresAt: String?,
    val activeSessions: Int,
    val maxSessions: Int?,
    /** True while the active subscription is the free week of the first sign-in. The shop sends it (until then, false). */
    val trial: Boolean = false,
) {
    /** The server's own field names, so [parse] reads it back (the keyboard app keeps the last status). */
    fun toJson(): String = JSONObject()
        .put("active", active).put("seconds_left", secondsLeft).put("expires_at", expiresAt ?: JSONObject.NULL)
        .put("active_sessions", activeSessions).put("max_sessions", maxSessions ?: JSONObject.NULL).put("trial", trial)
        .toString()

    companion object {
        fun parse(raw: String): DictationSubscription {
            val json = JSONObject(raw)
            return DictationSubscription(
                active = json.optBoolean("active"),
                secondsLeft = json.optLong("seconds_left"),
                expiresAt = json.optString("expires_at").takeUnless { json.isNull("expires_at") || it.isEmpty() },
                activeSessions = json.optInt("active_sessions"),
                maxSessions = if (json.isNull("max_sessions") || !json.has("max_sessions")) null else json.optInt("max_sessions"),
                trial = json.optBoolean("trial"),
            )
        }
    }
}

/** «۴ ساعت و ۱۲ دقیقه» from seconds. */
fun hoursLeftText(seconds: Long): String {
    val minutes = (seconds.coerceAtLeast(0) / 60)
    val h = minutes / 60
    val m = minutes % 60
    val text = when {
        h > 0 && m > 0 -> tr("$h ساعت و $m دقیقه", "$h h $m min")
        h > 0 -> tr("$h ساعت", "$h h")
        else -> tr("$m دقیقه", "$m min")
    }
    return Dates.persianDigits(text)
}
