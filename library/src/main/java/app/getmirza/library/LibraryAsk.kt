package app.getmirza.library

import app.getmirza.qalam.ApiException
import app.getmirza.qalam.MirzaApi
import app.getmirza.qalam.tr
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Asking a question of one file («پرسش» on the file page) or of the whole library («بپرس»), stage C of the library
 * definition (rows 5 and 6). The server finds the pieces of text that answer it and a model writes a short answer
 * that cites them; every citation points to a file and, for a recording, a moment. This file holds what is not
 * drawing: what is asked, how the server's answer is read, and the conversation kept on the phone.
 */

/** A piece of a file the answer used: «[n]» in the answer points here. [sourceId] is null for a file only on the phone. */
data class AskCitation(val n: Int, val sourceId: String?, val title: String, val startMs: Long?, val quote: String)

/** A file the question could not use, and why («pending», «failed», «missing», «too_much»). */
data class AskSkipped(val title: String, val reason: String)

/** One line of the conversation: the user's question, or an answer with what it cites. */
data class AskMessage(
    val fromUser: Boolean,
    val text: String,
    val citations: List<AskCitation> = emptyList(),
    /** False when the files did not answer it (the answer says so; nothing was guessed). */
    val found: Boolean = true,
    /** A question that got no answer (no internet, no credit…): the text is the reason, shown in red. */
    val failed: Boolean = false,
    val skipped: List<AskSkipped> = emptyList(),
    val skippedCount: Int = 0,
    /** A question kept on the phone until it can be asked (no internet yet): it is sent on its own later. */
    val pending: Boolean = false,
)

/** What the question is about. [name] names its saved conversation. */
sealed interface AskScope {
    val name: String

    /**
     * One file. Its text on the phone ([sentences], the one the page shows) goes with the question; with none here,
     * the account reads it by [serverId].
     */
    data class OneFile(val key: String, val title: String, val serverId: String?, val sentences: List<TextSegment>?) : AskScope {
        override val name: String get() = "file-" + key.replace(Regex("[^A-Za-z0-9_-]"), "_")
        val askable: Boolean get() = !sentences.isNullOrEmpty() || serverId != null
    }

    /** Every file in the account ([libraryId] null) or one library. */
    data class Library(val libraryId: String? = null) : AskScope {
        override val name: String get() = "library" + (libraryId?.let { "-$it" } ?: "")
    }
}

/** How a question ended. */
sealed interface AskOutcome {
    data class Answered(val message: AskMessage) : AskOutcome
    /** It did not reach the server or came back as an error; [reason] is a sentence for the user. */
    data class Failed(val reason: String, val code: Int? = null, val offline: Boolean = false) : AskOutcome
}

object AskJson {
    /** At most this many earlier turns go with a question (the server keeps the last few). */
    const val HISTORY_TURNS = 6
    private const val TURN_CHARS = 1500
    private const val SENTENCE_CHARS = 6000

    /** [text] in pieces of at most [SENTENCE_CHARS], cut at a space when there is one. */
    internal fun chunks(text: String): List<String> {
        if (text.length <= SENTENCE_CHARS) return listOf(text)
        val out = ArrayList<String>()
        var from = 0
        while (from < text.length) {
            var to = minOf(from + SENTENCE_CHARS, text.length)
            if (to < text.length) {
                val sp = text.lastIndexOf(' ', to)
                if (sp > from + SENTENCE_CHARS / 2) to = sp + 1
            }
            out += text.substring(from, to)
            from = to
        }
        return out
    }

    /**
     * [thread]: the saved conversation the question belongs to, with the ids the phone made for the question and its
     * answer. The account then keeps both, and asking again with the same [answerRef] returns the kept answer
     * without asking (or charging) again.
     */
    data class ThreadRefs(val thread: String, val question: String, val answer: String)

    fun request(scope: AskScope, question: String, history: List<AskMessage>, refs: ThreadRefs? = null): JSONObject {
        val body = JSONObject().put("question", question.trim())
        refs?.let { body.put("thread_ref", it.thread).put("question_ref", it.question).put("answer_ref", it.answer) }
        when (scope) {
            is AskScope.OneFile -> {
                val sentences = scope.sentences
                if (!sentences.isNullOrEmpty()) {
                    body.put("title", scope.title)
                    body.put("sentences", JSONArray().apply {
                        sentences.forEach { s ->
                            // The account takes at most SENTENCE_CHARS per sentence; a long unbroken text goes in pieces.
                            chunks(s.text).forEachIndexed { i, part ->
                                put(JSONObject().put("text", part).apply { if (i == 0) s.startMs?.let { put("start_ms", it) } })
                            }
                        }
                    })
                } else if (scope.serverId != null) {
                    body.put("source_id", scope.serverId)
                }
            }
            is AskScope.Library -> scope.libraryId?.let { body.put("library_id", it) }
        }
        val turns = history.filter { !it.failed && it.text.isNotBlank() }.takeLast(HISTORY_TURNS)
        body.put("history", JSONArray().apply {
            turns.forEach { m -> put(JSONObject().put("role", if (m.fromUser) "user" else "assistant").put("text", m.text.take(TURN_CHARS))) }
        })
        return body
    }

    fun answer(raw: String): AskMessage {
        val o = JSONObject(raw)
        val cites = o.optJSONArray("citations") ?: JSONArray()
        val skipped = o.optJSONArray("skipped") ?: JSONArray()
        return AskMessage(
            fromUser = false,
            text = o.optString("answer"),
            found = o.optBoolean("found", true),
            citations = (0 until cites.length()).mapNotNull { i -> cites.optJSONObject(i)?.let(::citation) },
            skipped = (0 until skipped.length()).mapNotNull { i ->
                skipped.optJSONObject(i)?.let { s -> AskSkipped(s.optString("title"), s.optString("reason")) }
            },
            skippedCount = o.optInt("skipped_count", 0),
        )
    }

    /** A message the account kept (`GET /ask/threads/{ref}/messages`, or the body of a `PUT` of one). */
    fun storedMessage(o: JSONObject): AskMessage {
        val cites = o.optJSONArray("citations") ?: JSONArray()
        val skipped = o.optJSONArray("skipped") ?: JSONArray()
        return AskMessage(
            fromUser = o.optString("role") == "user",
            text = o.optString("text"),
            found = o.optBoolean("found", true),
            failed = o.optBoolean("failed"),
            citations = (0 until cites.length()).mapNotNull { i -> cites.optJSONObject(i)?.let(::citation) },
            skipped = (0 until skipped.length()).mapNotNull { i ->
                skipped.optJSONObject(i)?.let { s -> AskSkipped(s.optString("title"), s.optString("reason")) }
            },
            skippedCount = o.optInt("skipped_count", 0),
        )
    }

    /** The body of `PUT /ask/threads/{thread}/messages/{ref}`: a message made before the account kept them. */
    fun messageBody(m: AskMessage, atMs: Long): JSONObject = JSONObject()
        .put("role", if (m.fromUser) "user" else "assistant").put("text", m.text).put("found", m.found).put("failed", m.failed)
        .put("skipped_count", m.skippedCount)
        .put("skipped", JSONArray().apply { m.skipped.forEach { s -> put(JSONObject().put("source_id", "").put("title", s.title).put("reason", s.reason)) } })
        .put("citations", citationsJson(m.citations))
        .put("at", java.time.Instant.ofEpochMilli(atMs).toString())

    private fun citationsJson(list: List<AskCitation>) = JSONArray().apply {
        list.forEach { c ->
            put(JSONObject().put("n", c.n).put("source_id", c.sourceId ?: JSONObject.NULL).put("title", c.title)
                .put("start_ms", c.startMs ?: JSONObject.NULL).put("quote", c.quote))
        }
    }

    private fun citation(o: JSONObject) = AskCitation(
        n = o.optInt("n"),
        sourceId = o.optString("source_id").takeIf { it.isNotBlank() && it != "null" },
        title = o.optString("title"),
        startMs = if (o.isNull("start_ms") || !o.has("start_ms")) null else o.optLong("start_ms"),
        quote = o.optString("quote"),
    )

    // ---- the conversation kept on the phone

    fun toJson(messages: List<AskMessage>): String = JSONArray().apply {
        messages.forEach { m ->
            put(JSONObject().put("user", m.fromUser).put("text", m.text).put("found", m.found).put("failed", m.failed)
                .put("skipped_count", m.skippedCount)
                .put("skipped", JSONArray().apply { m.skipped.forEach { s -> put(JSONObject().put("title", s.title).put("reason", s.reason)) } })
                .put("pending", m.pending)
                .put("citations", citationsJson(m.citations)))
        }
    }.toString()

    fun fromJson(raw: String): List<AskMessage> {
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val cites = o.optJSONArray("citations") ?: JSONArray()
            val skipped = o.optJSONArray("skipped") ?: JSONArray()
            AskMessage(
                fromUser = o.optBoolean("user"),
                text = o.optString("text"),
                found = o.optBoolean("found", true),
                failed = o.optBoolean("failed"),
                citations = (0 until cites.length()).mapNotNull { j -> cites.optJSONObject(j)?.let(::citation) },
                skipped = (0 until skipped.length()).mapNotNull { j ->
                    skipped.optJSONObject(j)?.let { s -> AskSkipped(s.optString("title"), s.optString("reason")) }
                },
                skippedCount = o.optInt("skipped_count"),
                pending = o.optBoolean("pending"),
            )
        }
    }
}

/**
 * Each conversation in a small JSON file of its own ([AskScope.name]), so leaving the page or closing the app keeps
 * it; «گفت‌وگوی تازه» deletes it. At most [MAX_MESSAGES] are kept.
 */
class AskHistory(private val dir: File) {
    fun load(scope: AskScope): List<AskMessage> =
        runCatching { AskJson.fromJson(file(scope).readText()) }.getOrDefault(emptyList())

    fun save(scope: AskScope, messages: List<AskMessage>) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, scope.name + ".tmp")
            tmp.writeText(AskJson.toJson(messages.takeLast(MAX_MESSAGES)))
            if (!tmp.renameTo(file(scope))) { file(scope).delete(); tmp.renameTo(file(scope)) }
        }
    }

    fun clear(scope: AskScope) { file(scope).delete() }

    private fun file(scope: AskScope) = File(dir, scope.name + ".json")

    companion object {
        const val MAX_MESSAGES = 60
    }
}

/** Sends a question to the account. Blocking (network, up to a few minutes): call it off the main thread. */
class LibraryAsker(private val api: MirzaApi) {
    fun ask(scope: AskScope, question: String, history: List<AskMessage>, traceId: String, refs: AskJson.ThreadRefs? = null): AskOutcome {
        if (!api.auth.isSignedIn) return AskOutcome.Failed(tr("برای پرسیدن وارد حساب میرزا شوید.", "Sign in to Mirza to ask."), 401)
        return try {
            val raw = api.libraryCall("POST", "/ask", AskJson.request(scope, question, history, refs).toString(), traceId, slow = true)
            AskOutcome.Answered(AskJson.answer(raw))
        } catch (e: ApiException) {
            AskOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: tr("پاسخ ساخته نشد؛ دوباره بپرسید.", "No answer was made; ask again."), e.code)
        } catch (e: IOException) {
            AskOutcome.Failed(tr("پرسیدن به اینترنت نیاز دارد؛ اتصال را بررسی کنید و دوباره بپرسید.", "Asking needs the internet; check the connection and ask again."), offline = true)
        } catch (e: org.json.JSONException) {
            AskOutcome.Failed(tr("پاسخ سرور خوانده نشد؛ دوباره بپرسید.", "The server's answer could not be read; ask again."))
        }
    }
}
