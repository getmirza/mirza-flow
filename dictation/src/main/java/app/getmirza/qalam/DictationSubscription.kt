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
) {
    companion object {
        fun parse(raw: String): DictationSubscription {
            val json = JSONObject(raw)
            return DictationSubscription(
                active = json.optBoolean("active"),
                secondsLeft = json.optLong("seconds_left"),
                expiresAt = json.optString("expires_at").takeUnless { json.isNull("expires_at") || it.isEmpty() },
                activeSessions = json.optInt("active_sessions"),
                maxSessions = if (json.isNull("max_sessions") || !json.has("max_sessions")) null else json.optInt("max_sessions"),
            )
        }
    }
}
