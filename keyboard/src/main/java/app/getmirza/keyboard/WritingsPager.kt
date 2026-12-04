package app.getmirza.keyboard

import app.getmirza.qalam.DictationItem
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * The whole history of the account's dictations, a page at a time. The server's history call has no page number, only
 * `limit`, so each «more» asks for a longer list and the newest [step] more items show up at the end.
 * The phone's own dictations ([local], never on the server; owner, 4 Dec) are merged in by time, newest first: one
 * older than the oldest server item loaded waits for the next page, or for the end of the list.
 */
class WritingsPager(
    private val fetch: (query: String, limit: Int) -> List<DictationItem>,
    private val step: Int = STEP,
    private val local: (query: String) -> List<DictationItem> = { emptyList() },
) {
    var items: List<DictationItem> = emptyList()
        private set
    var hasMore = false
        private set
    private var limit = 0
    private var signedIn = true
    private var serverCount = 0

    /** Starts again (a new search, or a refresh) with one page. Signed out, only the phone's items show. */
    fun first(query: String, signedIn: Boolean = true) {
        this.signedIn = signedIn
        limit = step
        load(query, previous = 0)
    }

    fun more(query: String) {
        limit += step
        load(query, previous = serverCount)
    }

    private fun load(query: String, previous: Int) {
        val got = if (signedIn) fetch(query, limit).distinctBy { it.uid } else emptyList()
        serverCount = got.size
        // A short answer means the end. Blank texts are dropped on the way, so a full answer is not proof of more:
        // a longer ask that brings nothing new ends it too.
        hasMore = signedIn && got.size >= limit && got.size > previous
        items = merge(got, local(query), all = !hasMore)
    }

    companion object {
        const val STEP = 30

        /** Seconds since 1970 of a server or phone time; null when it cannot be read. */
        fun timeOf(iso: String): Long? = runCatching { Instant.parse(iso).epochSecond }
            .recoverCatching { OffsetDateTime.parse(iso).toEpochSecond() }
            .recoverCatching { LocalDateTime.parse(iso).toEpochSecond(ZoneOffset.UTC) }
            .getOrNull()

        /**
         * [server] (newest first) with the [phone]'s items put in by time. Unless [all], a phone item older than the
         * oldest server item is held back: the next server page may hold dictations newer than it.
         */
        fun merge(server: List<DictationItem>, phone: List<DictationItem>, all: Boolean): List<DictationItem> {
            val oldest = server.mapNotNull { timeOf(it.createdAt) }.minOrNull()
            val shown = phone.filter { all || (oldest != null && (timeOf(it.createdAt) ?: Long.MIN_VALUE) >= oldest) }
                .sortedByDescending { timeOf(it.createdAt) ?: Long.MIN_VALUE }
            val out = ArrayList<DictationItem>(server.size + shown.size)
            var p = 0
            for (s in server) {
                val t = timeOf(s.createdAt)
                // A server item whose time cannot be read keeps its place; a phone item newer than it goes first.
                while (p < shown.size && t != null && (timeOf(shown[p].createdAt) ?: Long.MIN_VALUE) > t) out.add(shown[p++])
                out.add(s)
            }
            while (p < shown.size) out.add(shown[p++])
            return out
        }
    }
}
