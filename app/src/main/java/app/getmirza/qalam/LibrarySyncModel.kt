package app.getmirza.qalam

import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Library sync, the parts that are plain rules (hub: docs/LIBRARY_PLAN_2026-11.md, piece 4). Nothing here touches
 * Android or the network, so the unit tests cover it: what a file's state is, what is sent to the server, how an
 * entry the server knows is matched with a file on the phone, and how the server's answers are read.
 */

/** Where a library entry stands. The words are the server's (`state` in `/library/sources`). */
enum class SyncState(val wire: String) {
    /** Only on this phone: not known to the account (yet). */
    LOCAL_ONLY("local_only"),
    /** The file is being sent for its text. */
    UPLOADING("uploading"),
    /** Known to the account; no text asked for. */
    SYNCED("synced"),
    /** The text is on its way. */
    TEXT_PENDING("text_pending"),
    TEXT_READY("text_ready"),
    FAILED("failed"),
    /** In the account, but the file is not on this phone (a new phone, a reinstall, or made in the bot). */
    SERVER_ONLY("server_only");

    companion object {
        fun parse(wire: String?): SyncState? = entries.firstOrNull { it.wire == wire }
    }
}

/** Something on this phone that belongs in the library: a recording, or a link, document or scan the user added. */
data class LocalItem(
    /** `media:<MediaStore id>` for a recording, `source:<id>` for a link or document: never changes for the file. */
    val key: String,
    /** The server's word for it: recording, document, link or text. */
    val kind: String,
    val title: String,
    val createdMs: Long,
    val durationMs: Long?,
    val text: FileStatus,
    /** The file is being sent right now. */
    val uploading: Boolean = false,
    /** The user asked for the text without an entry in the library list (nothing is deleted either way). */
    val processOnly: Boolean = false,
    /**
     * The phone's text copy of an entry of the account ([RemoteDownload]): never an entry of its own, and the entry's
     * real file (a recording found later, after a reinstall) takes the entry over from it.
     */
    val downloaded: Boolean = false,
) {
    val mediaId: Long? get() = key.removePrefix("media:").takeIf { key.startsWith("media:") }?.toLongOrNull()
}

/** One entry of the app's record of the library: a file here, a file in the account, or both. */
data class SyncRow(
    /** The row's own id on this phone. */
    val uid: String,
    /** The fixed id the server keeps one source for. Null only for an entry that was made in the bot. */
    val clientRef: String?,
    /** The file here (see [LocalItem.key]); null when the file is not on this phone. */
    val localKey: String?,
    val serverId: String? = null,
    val kind: String = "recording",
    val title: String = "",
    val createdMs: Long = 0,
    val durationMs: Long? = null,
    /** What the server last said about the entry. */
    val remoteState: SyncState? = null,
    /** Another device took it out of the library. The file here is not touched. */
    val remoteDeleted: Boolean = false,
    val mediaRef: String? = null,
    /** `transcribe:<uid>`, `ocr:<uid>`: where the server keeps the text. */
    val taskRefs: List<String> = emptyList(),
    /** What was last sent, to see what changed ([Payload.signature]). */
    val pushedSig: String? = null,
    /** The user took it out of the library: the account is told, then the row goes. */
    val tombstone: Boolean = false,
    /** A text task was started with this id: the account may already know it. */
    val usedOnServer: Boolean = false,
    val origin: String? = null,
    val error: String? = null,
    /** The account's library this entry is in (a library the user made, or the main one); null until the account said. */
    val libraryId: String? = null,
)

/** What `PUT /library/sources/by-ref/{client_ref}` carries. Fields left out are left as they are on the server. */
data class Payload(
    val kind: String,
    val title: String,
    val createdMs: Long,
    val durationMs: Long?,
    val state: SyncState?,
) {
    /** Two payloads with the same signature say the same thing: no new send. */
    val signature: String get() = listOf(kind, title, createdMs, durationMs ?: "", state?.wire ?: "").joinToString("|")

    fun toJson(): JSONObject = JSONObject().apply {
        put("kind", kind)
        if (title.isNotBlank()) put("title", title.take(MAX_TITLE))
        put("created_at", Instant.ofEpochMilli(createdMs).toString())
        durationMs?.let { put("duration_ms", it) }
        state?.let { put("state", it.wire) }
    }

    companion object {
        const val MAX_TITLE = 200

        /**
         * What to tell the server about [item]. The state is only sent when the phone knows more than the account:
         * a file with no text here, whose text the account already has (made in the bot, or on another device), keeps
         * the account's state instead of being set back to «synced».
         */
        fun of(item: LocalItem, remote: SyncState?): Payload {
            val own = when (item.text) {
                FileStatus.READY -> SyncState.TEXT_READY
                FileStatus.FAILED -> SyncState.FAILED
                FileStatus.WORKING -> if (item.uploading) SyncState.UPLOADING else SyncState.TEXT_PENDING
                FileStatus.NONE -> SyncState.SYNCED
            }
            val keepRemote = (item.text == FileStatus.NONE && remote in setOf(SyncState.TEXT_READY, SyncState.TEXT_PENDING, SyncState.FAILED, SyncState.UPLOADING)) ||
                (item.text == FileStatus.WORKING && remote == SyncState.TEXT_READY)
            return Payload(item.kind, item.title, item.createdMs, item.durationMs?.takeIf { it >= 0 }, if (keepRemote) null else own)
        }
    }
}

/** What the server says about one source (`SourceView`). */
data class Remote(
    val id: String,
    val clientRef: String?,
    val kind: String,
    val origin: String,
    val title: String,
    val state: SyncState?,
    val durationMs: Long?,
    val mediaRef: String?,
    val taskRefs: List<String>,
    val createdMs: Long,
    val deleted: Boolean,
    val libraryId: String? = null,
) {
    companion object {
        /** A string field, or null when it is missing, empty or JSON null (on Android `optString` turns null into the word "null"). */
        fun text(o: JSONObject, key: String): String? = if (o.isNull(key)) null else o.optString(key).ifEmpty { null }

        fun fromJson(o: JSONObject): Remote {
            val refs = o.optJSONArray("task_refs")?.let { a ->
                List(a.length()) { i -> a.getJSONObject(i).let { "${it.optString("kind")}:${it.optString("uid")}" } }
            }.orEmpty()
            return Remote(
                id = o.getString("id"),
                clientRef = text(o, "client_ref"),
                kind = text(o, "kind") ?: "recording",
                origin = text(o, "origin").orEmpty(),
                title = text(o, "title").orEmpty(),
                state = SyncState.parse(text(o, "state")),
                durationMs = if (o.isNull("duration_ms")) null else o.optLong("duration_ms"),
                mediaRef = text(o, "media_ref"),
                taskRefs = refs,
                createdMs = parseTime(text(o, "created_at").orEmpty()),
                deleted = o.optBoolean("deleted"),
                libraryId = text(o, "library_id"),
            )
        }

        /** The server writes times with or without the zone ("…Z", "+00:00", or none, meaning UTC); 0 when unreadable. */
        fun parseTime(text: String): Long {
            if (text.isBlank()) return 0
            return runCatching { Instant.parse(text).toEpochMilli() }
                .recoverCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }
                .recoverCatching { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli() }
                .getOrDefault(0)
        }
    }
}

/** A page of `GET /library/sources/changes`. */
data class ChangesPage(val items: List<Remote>, val nextCursor: String?, val hasMore: Boolean) {
    companion object {
        fun fromJson(o: JSONObject): ChangesPage {
            val items = o.optJSONArray("items")?.let { a -> List(a.length()) { Remote.fromJson(a.getJSONObject(it)) } }.orEmpty()
            return ChangesPage(items, Remote.text(o, "next_cursor"), o.optBoolean("has_more"))
        }
    }
}

object SyncRules {
    /** Arabic and Persian spellings, spaces and case do not make two names different. */
    private fun same(a: String, b: String) = FileEntries.normalize(a).replace(Regex("\\s+"), " ") == FileEntries.normalize(b).replace(Regex("\\s+"), " ")

    /**
     * Which entry the account already has for a file that is new to the app (after a reinstall or on a new phone
     * the app has the files but forgot their ids). Only a certain match counts: the same name, a length within two
     * seconds, and a time within five minutes, and exactly one such entry. Anything less certain returns null:
     * the file then gets its own entry, and a duplicate is harmless (nothing is lost or deleted).
     */
    fun match(item: LocalItem, candidates: List<SyncRow>): SyncRow? {
        val fits = candidates.filter { c ->
            // An entry made in the bot has no fixed id, so a file here cannot take it over (the account could not find it by id).
            c.serverId != null && c.clientRef != null && c.kind == item.kind && same(c.title, item.title) &&
                kotlin.math.abs(c.createdMs - item.createdMs) <= TIME_SLACK_MS && durationFits(c.durationMs, item.durationMs)
        }
        return fits.singleOrNull()
    }

    private fun durationFits(a: Long?, b: Long?) = a == null || b == null || kotlin.math.abs(a - b) <= DURATION_SLACK_MS

    /** What an entry shows. Failing and working texts come first: they say more than «synced». */
    fun display(row: SyncRow?, text: FileStatus, uploading: Boolean, fileHere: Boolean): SyncState = when {
        !fileHere -> SyncState.SERVER_ONLY
        text == FileStatus.FAILED -> SyncState.FAILED
        text == FileStatus.WORKING -> if (uploading) SyncState.UPLOADING else SyncState.TEXT_PENDING
        text == FileStatus.READY -> SyncState.TEXT_READY
        row?.serverId != null && row.pushedSig != null -> SyncState.SYNCED
        else -> SyncState.LOCAL_ONLY
    }

    /**
     * A link, document or text of this phone, as the sync sees it. A file downloaded from the account keeps the
     * account's own word for what it is ([SourceItem.accountKind]).
     */
    fun local(item: SourceItem, processOnly: Boolean = false) = LocalItem(
        key = "source:${item.id}",
        kind = item.accountKind ?: when (item.kind) { SourceKind.LINK -> "link"; SourceKind.DOCUMENT -> "document"; SourceKind.TEXT -> "text" },
        title = item.title, createdMs = item.createdSec * 1000, durationMs = null,
        text = FileStates.source(item),
        processOnly = processOnly,
        downloaded = item.accountKind != null,
    )

    /** The server's word for what a source is → the app's list kind. */
    fun listKind(serverKind: String): FileKind = when (serverKind) {
        "link" -> FileKind.LINK
        "document", "file", "text" -> FileKind.DOCUMENT
        else -> FileKind.RECORDING
    }

    private const val TIME_SLACK_MS = 5 * 60_000L
    private const val DURATION_SLACK_MS = 2_000L
}

/** The line under «آخرین فایل‌ها» on Home: what the library holds and how it stands with the account. */
object LibrarySummary {
    /** Null while the library is empty (the empty state speaks instead). */
    fun line(entries: List<FileEntry>, signedIn: Boolean, syncOn: Boolean): String? {
        val items = entries.filter { it.kind != FileKind.DICTATION }
        if (items.isEmpty()) return null
        val count = Dates.persianDigits(items.size.toString())
        val pending = items.count { it.sync == SyncState.LOCAL_ONLY }
        val state = when {
            !signedIn -> tr("فقط روی گوشی", "Only on this phone")
            !syncOn -> tr("همگام‌سازی خاموش", "Sync is off")
            pending > 0 -> tr("${Dates.persianDigits(pending.toString())} مورد منتظر ارسال", "$pending waiting to be sent")
            else -> tr("همگام‌شده", "Synced")
        }
        return listOf(Library.MAIN.name, tr("$count مورد", "${items.size} items"), state).joinToString(Dates.SEPARATOR)
    }
}
