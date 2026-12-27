package app.getmirza.library

import app.getmirza.qalam.ApiException
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.Tracing
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * The conversation with Mirza's agent (hub: docs/QALAM_AGENT_UX_PLAN_2026-12.md, stage 2). It is one conversation, the
 * same one the user has with the Telegram bot: what is said in one place is known in the other, and what is asked
 * here is answered here. The account keeps everything, so an answer or a file made after the app was closed is there
 * when it opens again; the phone keeps a copy, so the page opens at once, and a question asked without internet waits.
 *
 * This file holds the rules and nothing that is drawn; [AgentRunner] runs them, [AgentPanel] draws them.
 */
data class AgentMessage(
    val ref: String,
    val fromUser: Boolean,
    val kind: Kind,
    /** Markdown; for a [Kind.FILE] its caption, for a [Kind.CONFIRM] the question or what came of it. */
    val text: String,
    val atMs: Long,
    val state: State = State.DONE,
    /** The name of a result or a file. */
    val title: String = "",
    val fileKind: String = "",
    val fileBytes: Long = 0,
    /** Why a question failed («no_credit», «interrupted», …). */
    val reason: String? = null,
    /** A question that failed there and is to be asked again; a plain repeat is never asked twice. */
    val retry: Boolean = false,
    /** What Mirza did for this question, in order. */
    val steps: List<AgentStep> = emptyList(),
    /** Not typed by the user: a standing order of theirs started it. */
    val order: String = "",
) {
    enum class Kind { TEXT, RESULT, FILE, CONFIRM }
    enum class State {
        /** A question the account does not have yet. */
        LOCAL,
        /** A question being answered. */
        WORKING,
        DONE,
        FAILED,
        /** A yes/no question waiting for the user. */
        OPEN,
    }
}

/** Something being made for the user now: «پی‌دی‌اف» of «جلسه‌ی بودجه». */
data class AgentJob(val label: String, val title: String)

/** What the user told Mirza to do from now on. It is made by saying so and a «بله»; here it is only switched. */
data class AgentOrder(
    val id: String,
    /** «هر ضبط تازه، از ۵ دقیقه به بالا», in the account's words. */
    val whenText: String,
    val task: String,
    val on: Boolean,
    /** Its results come to the messenger, not here. */
    val inBot: Boolean = false,
    /** Mirza switched it off itself: «no_credit». */
    val why: String? = null,
    val last: Run? = null,
) {
    data class Run(val at: String, val title: String, val state: String, val reason: String?)
}

data class AgentFeed(
    val items: List<AgentMessage>, val cursor: Long, val more: Boolean, val jobs: List<AgentJob>,
    /** What is being done now for a question asked here, so far. */
    val now: List<AgentStep> = emptyList(),
    /** Null: not known just now. */
    val orders: List<AgentOrder>? = null,
    val ordersLeft: Int? = null,
)

/** The account's side. Blocking; throws [IOException] when it cannot be reached and [ApiException] when it refuses. */
interface AgentServer {
    fun feed(since: Long): AgentFeed
    fun say(message: AgentMessage): AgentMessage
    fun answer(ref: String, yes: Boolean): AgentMessage
    fun file(ref: String, to: File)
    /** Switches a standing order; returns them all. */
    fun switch(order: String, on: Boolean): List<AgentOrder>
}

/** What happened, for the usage statistics: counts and kinds, never what was written. */
typealias AgentEvent = Pair<String, Map<String, Any>>

/** Not thread-safe by itself except [ask] and [messages]: [AgentRunner] calls the rest from one background thread. */
class AgentChat(private val file: File, private val server: AgentServer, private val now: () -> Long = System::currentTimeMillis) {
    @Volatile var messages: List<AgentMessage> = emptyList()
        private set
    @Volatile var jobs: List<AgentJob> = emptyList()
        private set
    @Volatile var steps: List<AgentStep> = emptyList()
        private set
    /** Null until the account told them once. */
    @Volatile var orders: List<AgentOrder>? = null
        private set
    /** How many times all orders together may still run today. */
    @Volatile var ordersLeft: Int? = null
        private set
    private var switched = 0
    /** The last try found no internet: waiting questions say so. */
    @Volatile var offline = false
        private set
    /** The last try reached the account, which could not serve it now. */
    @Volatile var down = false
        private set
    /** The question that was not taken when the account said it has no agent: the old page asks it. Taken ones never are. */
    @Volatile var untaken = ""
        private set
    private var cursor = 0L
    private var refusedAt = 0L
    private var saved: Triple<List<AgentMessage>, Long, Long>? = null

    /** False for a day after the account said it has no agent: the old «بپرس» is shown. */
    val offered: Boolean get() = now() - refusedAt > DAY_MS

    /** Something is still coming, so it is worth looking again soon. */
    val working: Boolean get() = jobs.isNotEmpty() || messages.any { it.state == AgentMessage.State.WORKING || it.state == AgentMessage.State.LOCAL }

    init {
        runCatching {
            val o = JSONObject(file.readText())
            cursor = o.optLong("cursor")
            refusedAt = o.optLong("refused_at")
            messages = AgentJson.list(o.optJSONArray("messages")) { AgentJson.message(it) }
        }
    }

    /** Kept at once, so it survives no internet and closing the page. Returns the question's id, also its trace. */
    @Synchronized
    fun ask(text: String): List<AgentEvent> {
        val q = text.trim().take(MAX_CHARS)
        val before = messages.lastOrNull { it.fromUser && it.order.isEmpty() }
        val m = AgentMessage("app" + Tracing.newTraceId().replace("-", ""), true, AgentMessage.Kind.TEXT, q, now(), AgentMessage.State.LOCAL)
        put(listOf(m))
        // The same words again soon after: the answer was not what the user wanted.
        val again = before != null && before.text == q && m.atMs - before.atMs < REPEAT_MS
        return listOf("agent_sent" to mapOf("chars" to q.length, "again" to again, "trace" to trace(m.ref)))
    }

    @Synchronized
    fun retry(ref: String): List<AgentEvent> {
        val m = messages.firstOrNull { it.ref == ref && it.state == AgentMessage.State.FAILED } ?: return emptyList()
        put(listOf(m.copy(state = AgentMessage.State.LOCAL, retry = true)))
        return listOf("agent_retry" to mapOf("reason" to m.reason.orEmpty(), "trace" to trace(ref)))
    }

    /** Sends what waits here, then brings what is new. */
    fun sync(): List<AgentEvent> {
        val events = ArrayList<AgentEvent>()
        try {
            for (m in messages.filter { it.state == AgentMessage.State.LOCAL }) {
                try {
                    put(listOf(server.say(m)))
                } catch (e: ApiException) {
                    if (e.code == 404 || AskSync.passing(e.code)) throw e
                    put(listOf(m.copy(state = AgentMessage.State.FAILED, reason = "refused_${e.code}")))
                    events += "agent_answered" to mapOf("ok" to false, "reason" to "refused_${e.code}", "trace" to trace(m.ref))
                }
            }
            do {
                val from = cursor
                val taps = switched
                val page = server.feed(from)
                if (cursor > 0) events += news(page.items)
                synchronized(this) {
                    jobs = page.jobs
                    steps = page.now
                    // A switch tapped while this page was on its way is newer than what it says.
                    if (taps == switched) page.orders?.let { orders = it; ordersLeft = page.ordersLeft }
                    cursor = page.cursor
                    refusedAt = 0
                    // «Send again» tapped while this page was on its way: the older failure in it must not undo the tap.
                    val waits = messages.filter { it.state == AgentMessage.State.LOCAL }.mapTo(HashSet()) { it.ref }
                    put(page.items.filter { it.ref !in waits })
                }
            } while (page.more && page.cursor > from)
            offline = false; down = false
        } catch (e: ApiException) {
            offline = false; down = e.code != 404
            if (e.code == 404) synchronized(this) {
                val left = messages.lastOrNull { it.state == AgentMessage.State.LOCAL }?.text.orEmpty()
                forget()
                untaken = left; refusedAt = now(); save()
            }
        } catch (e: IOException) {
            offline = true; down = false
        }
        return events
    }

    /** The user's «بله» or «نه». False when it did not reach the account: the question stays open. */
    fun answer(ref: String, yes: Boolean): Boolean = try {
        put(listOf(server.answer(ref, yes)))
        true
    } catch (e: Exception) { // no internet, a refusal, or a reply that cannot be read
        false
    }

    /** The user's switch of a standing order. False when it did not reach the account: nothing changed. */
    fun switch(order: String, on: Boolean): Boolean = try {
        val all = server.switch(order, on)
        synchronized(this) { orders = all; switched++ }
        true
    } catch (e: Exception) {
        false
    }

    /** The made file on this phone, brought from the account the first time. Throws [IOException]. */
    fun open(m: AgentMessage, dir: File): File {
        val name = m.title.replace(Regex("[\\\\/:*?\"<>|\\n]"), " ").trim().trimStart('.').ifEmpty { "file" }
        val to = File(File(dir, m.ref), name)
        if (to.length() > 0) return to
        to.parentFile?.mkdirs()
        val part = File(to.path + ".part")
        try {
            server.file(m.ref, part)
            if (!part.renameTo(to)) throw IOException("not saved")
        } finally {
            part.delete()
        }
        return to
    }

    /** Another account signed in. */
    @Synchronized
    fun forget() {
        messages = emptyList(); jobs = emptyList(); steps = emptyList(); orders = null; ordersLeft = null; cursor = 0; refusedAt = 0; untaken = ""
        save()
    }

    /** What the user got since the last look. */
    private fun news(items: List<AgentMessage>): List<AgentEvent> {
        val have = messages.associateBy { it.ref }
        return items.mapNotNull { m ->
            val old = have[m.ref]
            val over = m.state == AgentMessage.State.DONE || m.state == AgentMessage.State.FAILED
            when {
                m.order.isNotEmpty() -> if (!over || old?.state == m.state) null else
                    "agent_order_run" to mapOf("ok" to (m.state == AgentMessage.State.DONE), "reason" to m.reason.orEmpty(), "steps" to m.steps.size, "trace" to trace(m.ref))
                m.fromUser && old?.state == AgentMessage.State.WORKING && m.state != AgentMessage.State.WORKING ->
                    "agent_answered" to mapOf("ok" to (m.state == AgentMessage.State.DONE), "reason" to m.reason.orEmpty(), "ms" to now() - old.atMs, "steps" to m.steps.size, "steps_failed" to m.steps.count { it.state == AgentStep.State.FAILED }, "trace" to trace(m.ref))
                old == null && !m.fromUser && m.kind != AgentMessage.Kind.TEXT -> "agent_got" to mapOf("kind" to m.kind.name.lowercase(), "file" to m.fileKind)
                else -> null
            }
        }
    }

    @Synchronized
    private fun put(items: List<AgentMessage>) {
        if (items.isEmpty()) return save()
        val all = messages.associateByTo(LinkedHashMap()) { it.ref }
        items.forEach { all[it.ref] = it }
        // By time; what the account does not have yet is always last.
        messages = all.values.sortedWith(compareBy({ it.state == AgentMessage.State.LOCAL && !it.retry }, { it.atMs })).takeLast(KEEP)
        save()
    }

    /** Every look at the account ends here, most with nothing new. */
    private fun save() {
        val now = Triple(messages, cursor, refusedAt)
        if (now == saved) return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(JSONObject().put("cursor", cursor).put("refused_at", refusedAt)
                .put("messages", JSONArray().apply { messages.forEach { put(AgentJson.toJson(it)) } }).toString())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
            saved = now
        }
    }

    companion object {
        const val KEEP = 300
        /** The account takes no longer question. */
        const val MAX_CHARS = 20_000
        const val DAY_MS = 24 * 60 * 60_000L
        private const val REPEAT_MS = 10 * 60_000L

        /** One id for the question on the phone, in the bot and in the agent: the message's own. */
        fun trace(ref: String): String = runCatching {
            val h = ref.removePrefix("app")
            UUID(h.take(16).toULong(16).toLong(), h.drop(16).toULong(16).toLong()).toString()
        }.getOrDefault("")

        private val LINK = Regex("file:([A-Za-z0-9-]+)(?:@(\\d+))?")

        private val NAMED = Regex("\\[([^\\]\\n]+)]\\(file:[^)\\s]+\\)")

        /** A file the user handed over in their words, on the web too, is shown by its name. */
        fun plainLinks(text: String): String = NAMED.replace(text) { "«${it.groupValues[1]}»" }

        /** «file:ID» or «file:ID@SECOND» in an answer: the library file, and the moment in milliseconds. */
        fun fileLink(url: String): Pair<String, Long?>? =
            LINK.matchEntire(url)?.let { it.groupValues[1] to it.groupValues[2].toLongOrNull()?.times(1000) }
    }
}

object AgentJson {
    fun <T> list(a: JSONArray?, read: (JSONObject) -> T): List<T> =
        (0 until (a?.length() ?: 0)).mapNotNull { i -> a?.optJSONObject(i)?.let(read) }

    /** A message as the account or this phone's own copy gives it. */
    fun message(o: JSONObject): AgentMessage {
        val file = o.optJSONObject("file")
        return AgentMessage(
            ref = o.optString("ref"),
            fromUser = o.optString("role") == "user",
            kind = AgentMessage.Kind.entries.firstOrNull { it.name.equals(o.optString("kind"), true) } ?: AgentMessage.Kind.TEXT,
            text = o.optString("text"),
            atMs = o.optLong("at"),
            state = when (o.optString("state")) {
                "waiting", "answering", "working" -> AgentMessage.State.WORKING
                "failed" -> AgentMessage.State.FAILED
                "open" -> AgentMessage.State.OPEN
                "local" -> AgentMessage.State.LOCAL
                else -> AgentMessage.State.DONE
            },
            title = if (o.isNull("title")) "" else o.optString("title"),
            fileKind = file?.optString("kind").orEmpty(),
            fileBytes = file?.optLong("bytes") ?: 0,
            reason = if (o.isNull("reason")) null else o.optString("reason"),
            retry = o.optBoolean("retry"),
            steps = steps(o),
            order = if (o.isNull("order")) "" else o.optString("order"),
        )
    }

    private fun steps(o: JSONObject?): List<AgentStep> = list(o?.optJSONArray("steps")) {
        AgentStep(it.optString("tool"), it.optString("about"),
            AgentStep.State.entries.firstOrNull { s -> s.name.equals(it.optString("state"), true) } ?: AgentStep.State.DONE)
    }

    fun orders(a: JSONArray?): List<AgentOrder> = list(a) { o ->
        AgentOrder(o.optString("id"), o.optString("when"), o.optString("task"), on = o.optString("state") == "on", inBot = o.optString("place") == "chat",
            why = if (o.isNull("why")) null else o.optString("why"),
            last = o.optJSONObject("last")?.let {
                AgentOrder.Run(it.optString("at"), if (it.isNull("title")) "" else it.optString("title"), it.optString("state"), if (it.isNull("reason")) null else it.optString("reason"))
            })
    }

    fun toJson(m: AgentMessage): JSONObject = JSONObject().put("ref", m.ref).put("role", if (m.fromUser) "user" else "assistant")
        .put("kind", m.kind.name.lowercase()).put("text", m.text).put("at", m.atMs).put("state", m.state.name.lowercase())
        .put("title", m.title).put("reason", m.reason ?: JSONObject.NULL).put("retry", m.retry)
        .put("order", m.order).put("steps", JSONArray().apply { m.steps.forEach { put(JSONObject().put("tool", it.tool).put("about", it.about).put("state", it.state.name.lowercase())) } })
        .apply { if (m.kind == AgentMessage.Kind.FILE) put("file", JSONObject().put("kind", m.fileKind).put("bytes", m.fileBytes)) }

    fun feed(raw: String): AgentFeed {
        val o = JSONObject(raw)
        return AgentFeed(list(o.optJSONArray("items"), ::message), o.optLong("cursor"), o.optBoolean("more"),
            list(o.optJSONArray("jobs")) { AgentJob(it.optString("label"), it.optString("title")) },
            steps(o.optJSONObject("now")), o.optJSONArray("orders")?.let(::orders), if (o.isNull("orders_left_today")) null else o.optInt("orders_left_today"))
    }
}

/** [AgentServer] over the agent's routes for the app. */
class AccountAgentServer(private val api: MirzaApi) : AgentServer {
    override fun feed(since: Long) = AgentJson.feed(api.agentCall("GET", "/feed?since=$since"))

    override fun say(message: AgentMessage) = AgentJson.message(JSONObject(api.agentCall("PUT", "/messages/${message.ref}",
        JSONObject().put("text", message.text).put("retry", message.retry).toString(), AgentChat.trace(message.ref))))

    override fun answer(ref: String, yes: Boolean) =
        AgentJson.message(JSONObject(api.agentCall("POST", "/messages/$ref/answer", JSONObject().put("yes", yes).toString())))

    override fun switch(order: String, on: Boolean) =
        AgentJson.orders(JSONObject(api.agentCall("POST", "/orders/$order", JSONObject().put("on", on).toString(), quick = true)).optJSONArray("orders"))

    override fun file(ref: String, to: File) = api.agentFile("/files/$ref", to)
}
