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
    /** The size of the packages in their period, used up or not (server, 16 Dec 2026); null from an older server. */
    val totalSeconds: Long? = null,
    /** The end of that period, also when the seconds are used up; null when unknown or without an end. */
    val periodEndsAt: String? = null,
    /** The card the server words for the app, shown instead of its own; null: the app decides. */
    val card: ServerCard? = null,
) {
    /** The server's own field names, so [parse] reads it back (the keyboard app keeps the last status). */
    fun toJson(): String = JSONObject()
        .put("active", active).put("seconds_left", secondsLeft).put("expires_at", expiresAt ?: JSONObject.NULL)
        .put("active_sessions", activeSessions).put("max_sessions", maxSessions ?: JSONObject.NULL).put("trial", trial)
        .put("total_seconds", totalSeconds ?: JSONObject.NULL).put("period_ends_at", periodEndsAt ?: JSONObject.NULL)
        .put("card", card?.let { JSONObject(it.raw) } ?: JSONObject.NULL)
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
                totalSeconds = if (json.isNull("total_seconds") || !json.has("total_seconds")) null else json.optLong("total_seconds"),
                periodEndsAt = json.optString("period_ends_at").takeUnless { json.isNull("period_ends_at") || it.isEmpty() },
                card = json.optJSONObject("card")?.let(ServerCard::parse),
            )
        }
    }
}

/**
 * A status card the server words (owner, 16 Dec 2026: «تو اپدیت بعدی این چیزها را بشه از سمت سرور درست کرد»), so the
 * card can be fixed without an app update. [kind]: active, low, ended or none; [action]: buy, renew or details. Texts are
 * Persian and English; [raw] is kept to cache it. Null from [parse] when it has no title.
 */
data class ServerCard(val kind: String, val warn: Boolean, val title: String, val body: String?, val action: String, val button: String?, val raw: String) {
    companion object {
        fun parse(json: JSONObject): ServerCard? {
            fun text(key: String): String? = json.optJSONObject(key)?.let { t ->
                (if (AppLanguage.isFa) t.optString("fa") else t.optString("en")).ifBlank { t.optString("fa") }.ifBlank { null }
            }
            val title = text("title") ?: return null
            return ServerCard(json.optString("kind"), json.optBoolean("warn"), title, text("body"), json.optString("action"), text("button"), json.toString())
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
