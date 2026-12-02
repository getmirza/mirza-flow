package app.getmirza.qalam

import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * The two kinds of watching, in one place (APP_PLAN §3):
 * - errors go to GlitchTip (Sentry protocol) through [Report] and the crash handler; here they get the
 *   account id, the current screen and a trail of what the user did before (breadcrumbs);
 * - usage goes to Rybbit as named events ([event]), so we can see which steps people take and where they stop.
 *
 * Nothing the user said or wrote is ever sent: only event names, screen names, counts, durations and choices.
 * The senders are plugged in by [MirzaApp]; in unit tests they are empty and every call does nothing.
 */
object Monitoring {
    /** Where errors-side calls go (Sentry in the app). */
    interface ErrorSink {
        fun setUser(id: String?)
        fun setTag(key: String, value: String)
        fun breadcrumb(category: String, message: String)
    }

    @Volatile var errors: ErrorSink? = null
    @Volatile var usage: UsageSender? = null

    /**
     * Asked before every usage event: false sends nothing (the full keyboard: the person's switch and private mode,
     * spec ا۱, ا۳). Error reports are not usage events and do not ask.
     */
    @Volatile var usageAllowed: () -> Boolean = { true }

    /** The screen the user is on, for error reports and as the "page" of usage events. */
    @Volatile var screen: String = "start"
        private set

    fun setUser(id: String?) {
        runCatching { errors?.setUser(id) }
        usage?.userId = id
    }

    /** The user opened [name] ("home", "files", "record", "file", "keyboard", "account", "sign_in"). */
    fun screen(name: String) {
        if (name == screen) return
        screen = name
        runCatching {
            errors?.setTag("screen", name)
            errors?.breadcrumb("screen", name)
        }
        if (usageAllowed()) usage?.send(UsageEvent.pageview(name))
    }

    /** Something the user did. [props] are short values only: kinds, counts, seconds; never text. */
    fun event(name: String, props: Map<String, Any?> = emptyMap()) {
        // The usage switch off: nothing of the event is kept, not even the error reports' breadcrumb (review of alpha61).
        if (!usageAllowed()) return
        runCatching { errors?.breadcrumb("action", if (props.isEmpty()) name else "$name ${props.entries.joinToString(" ") { "${it.key}=${it.value}" }}") }
        usage?.send(UsageEvent.custom(name, screen, props))
    }

    /** Online or offline, as a tag on error reports. */
    fun network(online: Boolean) = runCatching { errors?.setTag("network", if (online) "online" else "offline") }
}

/** One Rybbit event, already in the shape of its `/api/track` body. Pure, so the shape is unit-tested. */
class UsageEvent private constructor(val type: String, val path: String, val name: String?, val props: Map<String, Any?>) {
    fun body(siteId: String, userId: String?, anonymousId: String, appVersion: String, language: String): JSONObject = JSONObject().apply {
        put("type", type)
        put("site_id", siteId)
        put("hostname", HOST)
        put("pathname", "/$path")
        put("page_title", path)
        put("language", language)
        put("anonymous_id", anonymousId)
        if (!userId.isNullOrBlank()) put("user_id", userId)
        if (name != null) put("event_name", name)
        val all = props.filterValues { it != null } + ("app_version" to appVersion)
        put("properties", JSONObject(all).toString())
    }

    companion object {
        /** The app's events are filed under this host name in Rybbit, apart from any web site. */
        const val HOST = "qalam.app"

        fun pageview(screen: String) = UsageEvent("pageview", screen, null, emptyMap())

        fun custom(name: String, screen: String, props: Map<String, Any?>) =
            UsageEvent("custom_event", screen, name, props.mapValues { (_, v) -> if (v is Number || v is Boolean) v else v?.toString()?.take(64) })
    }
}

/**
 * Sends usage events to Rybbit, one small HTTP request each, on a background thread. A failed send is
 * dropped: usage numbers are allowed to miss an event, the app is never allowed to wait for them.
 */
class UsageSender(
    private val url: String,
    private val siteId: String,
    private val anonymousId: String,
    private val appVersion: String,
    private val language: String,
    private val userAgent: String,
    private val post: (url: String, body: String, userAgent: String) -> Unit,
) {
    @Volatile var userId: String? = null
    private val queue = Executors.newSingleThreadExecutor { Thread(it, "mirza-usage").apply { isDaemon = true } }

    fun send(event: UsageEvent) {
        if (url.isBlank() || siteId.isBlank()) return
        val body = event.body(siteId, userId, anonymousId, appVersion, language).toString()
        runCatching { queue.execute { runCatching { post(url, body, userAgent) } } }
    }
}
